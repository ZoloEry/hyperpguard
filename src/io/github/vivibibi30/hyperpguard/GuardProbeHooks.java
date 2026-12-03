package io.github.vivibibi30.hyperpguard;

import android.content.ComponentName;
import android.content.Intent;

import java.lang.reflect.Method;

import io.github.libxposed.api.XposedModule;

/**
 * guardprovider 3.1.11（code 371）新增的「运行环境体检 + 提权探测」链路。
 *
 * 3.1.10 之前本组件只有域名上报链路，本模块按域名拦即可；3.1.11 多出两块新逻辑，
 * 都不走网络，域名规则管不到：
 *
 * 1) 隔离进程体检：{@code GuardApplication} 用 {@code Context#bindIsolatedService} 绑定
 *    {@code com.miui.guardprovider.zygoteprobe.internal.ZygoteProbeService}
 *    （bind-instance 名 {@code zygoteprobe}，清单里是 {@code useAppZygote + isolatedProcess}），
 *    在 app zygote 预加载里核对 SELinux 状态、UID 与进程域，结果回灌给消费方后打包上报。
 *    隔离进程与 app zygote 都不在注入范围内，所以拦「绑定」本身：绑定返回 false，
 *    探针、结果消费与后续上报一并停用。
 * 2) SELinux 策略探测：查询 {@code targetContext=u:r:ksu:s0} 的 binder call 规则来判定设备
 *    是否装了 KernelSU，命中就把 {@code KernelSU} 写进结果集。这里把带 ksu 目标的策略查询
 *    统一答成「不允许」，其余策略查询原样放行。
 *
 * 判据只用系统侧稳定标识（组件类名后缀、SELinux 上下文串），不写死本组件的混淆类名——
 * 3.1.10 → 3.1.11 之间它们已经整体漂过一轮。两个 hook 点都要求候选唯一，命中 0 个或多个
 * 一律跳过并记 {@code gp ... skip cands=N}，宁可漏拦也不误伤。
 */
final class GuardProbeHooks {

    /** 体检服务的组件类名后缀：清单里声明，跨版本稳定 */
    private static final String PROBE_SERVICE = "ZygoteProbeService";

    private GuardProbeHooks() {
    }

    static void install(XposedModule m, ClassLoader cl) {
        if (Config.on(Config.K_GP_PROBE)) probe(m, cl);
        if (Config.on(Config.K_GP_SEPOLICY)) sepolicy(m, cl);
    }

    /**
     * 拦隔离进程体检服务的绑定。
     *
     * 调用点在 {@code GuardApplication} 里，接收者是 {@code Application}（继承
     * {@code ContextWrapper}）或直接被 {@code ContextImpl} 执行，两个入口都挂上更稳；
     * 谁先命中就返回 false，另一层不会再被调用。
     */
    private static void probe(XposedModule m, ClassLoader cl) {
        int hooked = 0;
        hooked += hookBind(m, "android.content.ContextWrapper", cl);
        hooked += hookBind(m, "android.app.ContextImpl", cl);
        Logs.i("gp probe hooked=" + hooked);
    }

    private static int hookBind(XposedModule m, String owner, ClassLoader cl) {
        Class<?> c;
        try {
            c = Class.forName(owner, false, cl);
        } catch (Throwable t) {
            Logs.i("gp probe skip " + owner + " -> " + t.getClass().getSimpleName());
            return 0;
        }
        int n = 0;
        for (Method method : c.getDeclaredMethods()) {
            if (!"bindIsolatedService".equals(method.getName())) continue;
            Class<?>[] p;
            try {
                p = method.getParameterTypes();
            } catch (Throwable t) {
                continue;
            }
            if (p.length != 5 || p[0] != Intent.class || p[1] != int.class
                    || p[3] != java.util.concurrent.Executor.class
                    || method.getReturnType() != boolean.class) {
                continue;
            }
            try {
                m.hook(method).intercept(chain -> {
                    Object arg = chain.getArg(0);
                    if (arg instanceof Intent) {
                        ComponentName cn = ((Intent) arg).getComponent();
                        if (cn != null && isProbeService(cn.getClassName())) {
                            Logs.i("block gp probe bind");
                            return Boolean.FALSE;
                        }
                    }
                    return chain.proceed();
                });
                n++;
                Logs.i("gp probe hooked " + owner + "#bindIsolatedService");
            } catch (Throwable t) {
                Logs.i("gp probe hook miss " + owner + "#bindIsolatedService -> " + t);
            }
        }
        if (n == 0) Logs.i("gp probe skip " + owner + " cands=0");
        return n;
    }

    private static boolean isProbeService(String name) {
        return name != null && name.endsWith(PROBE_SERVICE);
    }

    /**
     * 让带 ksu 目标的 SELinux 策略查询一律答「不允许」。
     *
     * 目标方法形如 {@code android.os.SELinux#checkSELinuxAccess(String scon, String tcon,
     * String tclass, String perm) -> boolean}；探测方拿 {@code u:r:ksu:s0} 当 tcon 查询 binder
     * call 规则，返回 true 即判为 KernelSU。这里只看参数里是否出现 ksu 目标，命中直接返回
     * false，其余查询走 {@code chain.proceed()} 保持原语义。
     */
    private static void sepolicy(XposedModule m, ClassLoader cl) {
        Method target = null;
        int cands = 0;
        try {
            Class<?> c = Class.forName("android.os.SELinux", false, cl);
            for (Method method : c.getDeclaredMethods()) {
                if (!"checkSELinuxAccess".equals(method.getName())) continue;
                Class<?>[] p;
                try {
                    p = method.getParameterTypes();
                } catch (Throwable t) {
                    continue;
                }
                if (p.length != 4 || method.getReturnType() != boolean.class) continue;
                boolean allString = true;
                for (Class<?> t : p) {
                    if (t != String.class) {
                        allString = false;
                        break;
                    }
                }
                if (!allString) continue;
                cands++;
                target = method;
            }
        } catch (Throwable t) {
            Logs.i("gp sepolicy skip -> " + t.getClass().getSimpleName());
            return;
        }
        if (cands != 1) {
            Logs.i("gp sepolicy skip cands=" + cands);
            return;
        }
        try {
            m.hook(target).intercept(chain -> {
                for (int i = 0; i < 4; i++) {
                    Object arg = chain.getArg(i);
                    if (arg instanceof String && looksLikeKsu((String) arg)) {
                        Logs.i("block gp sepolicy ksu");
                        return Boolean.FALSE;
                    }
                }
                return chain.proceed();
            });
            Logs.i("gp sepolicy hooked");
        } catch (Throwable t) {
            Logs.i("gp sepolicy hook miss -> " + t);
        }
    }

    private static boolean looksLikeKsu(String s) {
        return s.contains(":ksu:") || s.endsWith(":ksu");
    }

}
