package io.github.vivibibi30.hyperpguard;

import android.os.Bundle;

import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

import io.github.libxposed.api.XposedModule;

/** XSOF 四层：Provider / AIDL / 写库 / 评分，以及 MRM 服务屏蔽。 */
final class XsofHooks {

    private static final AtomicBoolean XSOF_HIT = new AtomicBoolean(false);

    private final XposedModule m;

    XsofHooks(XposedModule m) {
        this.m = m;
    }

    void install(ClassLoader cl) {
        installProvider(cl);
        installAidl(cl);
        installDbWrites(cl);
        installScore(cl);
    }

    private void installProvider(ClassLoader cl) {
        try {
            Class<?> prov = Class.forName("com.xiaomi.security.xsof.XSOFProvider", false, cl);
            Hooks.allByName(m, prov, "query", chain -> {
                if (XSOF_HIT.compareAndSet(false, true)) Logs.i("xsof query blocked (first)");
                return new android.database.MatrixCursor(new String[]{"_id"});
            });
            Hooks.allByName(m, prov, "call", chain -> new Bundle());
            Hooks.allByName(m, prov, "insert", chain -> null);
            Logs.i("xsof provider hooked");
        } catch (Throwable t) {
            Logs.i("xsof provider miss: " + t);
        }
    }

    private void installAidl(ClassLoader cl) {
        int n = hookAidl(cl, "com.xiaomi.security.xsof.MiSafetyDetectService$MiSafetyDetectImpl");
        if (n == 0) {
            java.util.List<String> cands = Hooks.classNames(cl, s -> s.contains("MiSafetyDetect"), 50);
            for (String c : cands) n += hookAidl(cl, c);
            Logs.i("xsof aidl fallback cands=" + cands.size());
        }
        Logs.i("xsof aidl hooked=" + n);
    }

    private int hookAidl(ClassLoader cl, String className) {
        int n = 0;
        try {
            Class<?> impl = Class.forName(className, false, cl);
            for (Method method : impl.getDeclaredMethods()) {
                Class<?>[] pts = method.getParameterTypes();
                if (pts.length < 2) continue;
                if (!pts[pts.length - 1].getName().contains("IMiSafetyDetectCallback")) continue;
                m.hook(method).intercept(chain -> {
                    Object cb = chain.getArg(chain.getArgs().size() - 1);
                    if (cb != null) {
                        try {
                            Method g2 = cb.getClass().getMethod("G2", String.class, int.class);
                            g2.invoke(cb, null, Integer.valueOf(1017));
                        } catch (Throwable ignored) {
                        }
                    }
                    return null;
                });
                n++;
            }
        } catch (Throwable ignored) {
        }
        return n;
    }

    private void installDbWrites(ClassLoader cl) {
        int n = hookBehaviorHelper(cl);
        if (n == 0) {
            // 结构化识别失败时才退回写死的旧混淆名
            n = hookDbWritesIn(cl, "Ra.k");
            if (n > 0) Logs.i("xsof db write legacy=Ra.k x" + n);
        }
        Logs.i("xsof db write hooked=" + n);
    }

    /**
     * 行为库 helper 的结构特征：SQLiteOpenHelper 子类、实现同包接口、
     * 且有一组 void 的 bean 参数写方法（≥4 个）。
     *
     * 类名与 bean 包每版都换：12.8.6 是 Ra.k + Qa.*，13.6.6-261013 是 jo.k + io.*，
     * 13.6.6-261028 是 ko.k + jo.*。原来要求「首参 bean 包 == helper 所在包」，在
     * 261028 上只命中 16 个 public 包装方法，真正把 Runnable post 到 Handler 的 27 个
     * private final 方法全漏（例如 ko.k#A1(Ljo/g;)V → ko.g → 异步写库）。
     *
     * 现在的判据：
     * 1) 类本身过结构门槛（SQLiteOpenHelper + 同包接口），缩小到行为库这一族；
     * 2) 方法 void、参数 1~2 个、首参落在「混淆后的单段短包」里（jo / ko / io / Qa 这种），
     *    不限定 public——261028 起的真实写方法就是 private final；
     * 3) 命中数 ≥4 才 hook，避免把零散方法误当写入口。
     */
    private int hookBehaviorHelper(ClassLoader cl) {
        int n = 0;
        for (String name : Hooks.classNames(cl, XsofHooks::obfuscatedLikely, 8000)) {
            Class<?> c;
            Method[] ms;
            try {
                c = Class.forName(name, false, cl);
                ms = c.getDeclaredMethods();
            } catch (Throwable t) {
                continue;
            }
            String pkg = name.lastIndexOf('.') < 0 ? "" : name.substring(0, name.lastIndexOf('.'));
            if (!isBehaviorHelper(c, pkg)) continue;
            java.util.List<Method> writes = new java.util.ArrayList<>();
            java.util.Set<String> beanPkgs = new java.util.TreeSet<>();
            for (Method method : ms) {
                String bp;
                try {
                    bp = beanPackage(method);
                } catch (Throwable t) {
                    continue;
                }
                if (bp == null) continue;
                writes.add(method);
                beanPkgs.add(bp);
            }
            if (writes.size() < 4) continue;
            int ok = 0;
            for (Method method : writes) {
                try {
                    m.hook(method).intercept(chain -> null);
                    ok++;
                } catch (Throwable ignored) {
                }
            }
            Logs.i("xsof db helper " + name + " beans=" + beanPkgs
                    + " writes=" + writes.size() + " hooked=" + ok);
            n += ok;
        }
        return n;
    }

    private static boolean isBehaviorHelper(Class<?> c, String pkg) {
        try {
            Class<?> sup = c.getSuperclass();
            if (sup == null || !"android.database.sqlite.SQLiteOpenHelper".equals(sup.getName())) {
                return false;
            }
            for (Class<?> itf : c.getInterfaces()) {
                String in = itf.getName();
                String ip = in.lastIndexOf('.') < 0 ? "" : in.substring(0, in.lastIndexOf('.'));
                if (ip.equals(pkg)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * 判定方法是不是行为库的写入口，命中时返回首参 bean 所在的包（只用于诊断日志）。
     *
     * 条件：返回 void、参数 1~2 个、首参类型的包是「混淆后的单段短包」（jo / ko / io / Qa）。
     * 不限定修饰符——13.6.6-261028 的真实写方法是 private final。
     * java.* / android.* / kotlin.* 这类正常包名带点，会被排除。
     */
    private static String beanPackage(Method method) {
        if (method.getReturnType() != void.class) return null;
        int pc = method.getParameterCount();
        if (pc < 1 || pc > 2) return null;
        String p0 = method.getParameterTypes()[0].getName();
        int i = p0.lastIndexOf('.');
        if (i <= 0) return null;
        String pp = p0.substring(0, i);
        if (pp.indexOf('.') >= 0 || pp.length() > 6) return null;
        return pp;
    }

    private int hookDbWritesIn(ClassLoader cl, String className) {
        int n = 0;
        Method[] ms;
        try {
            ms = Class.forName(className, false, cl).getDeclaredMethods();
        } catch (Throwable t) {
            return 0;
        }
        for (Method method : ms) {
            boolean hit;
            try {
                hit = isDbWrite(method);   // getParameterTypes 也会解析签名
            } catch (Throwable t) {
                continue;
            }
            if (!hit) continue;
            try {
                m.hook(method).intercept(chain -> null);
                n++;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    /** 版本变化后混淆类名会变，靠"短名或 XSOF 包内"缩小扫描范围 */
    private static boolean obfuscatedLikely(String name) {
        return name.startsWith("com.xiaomi.security.xsof") || name.indexOf('.') < 0 || name.length() <= 5;
    }

    /** 写行为库的出口：void + public + 首参是 Qa.* 或 ContentValues */
    private static boolean isDbWrite(Method method) {
        if (method.getReturnType() != void.class) return false;
        if (!java.lang.reflect.Modifier.isPublic(method.getModifiers())) return false;
        Class<?>[] pts = method.getParameterTypes();
        if (pts.length == 0) return false;
        String p0 = pts[0].getName();
        return p0.startsWith("Qa.") || p0.equals("android.content.ContentValues");
    }

    /**
     * 评分出口按签名找：返回 float，三个参数是 XSOF 的评分 bean
     * （ScoreConfigBean / PastFraudData / DurationFraudData）。
     * 12.8.6 是 Pa.b#j，13.6.6 是 ho.b#j，类名换了但签名没换。
     */
    private void installScore(ClassLoader cl) {
        int n = 0;
        for (String name : Hooks.classNames(cl, XsofHooks::obfuscatedLikely, 8000)) {
            Class<?> c;
            Method[] ms;
            try {
                c = Class.forName(name, false, cl);
                ms = c.getDeclaredMethods();
            } catch (Throwable t) {
                continue;
            }
            for (Method method : ms) {
                boolean hit;
                try {
                    hit = isScoreMethod(method);
                } catch (Throwable t) {
                    continue;
                }
                if (!hit) continue;
                try {
                    m.hook(method).intercept(chain -> Float.valueOf(0f));
                    n++;
                    Logs.i("xsof score " + name + "#" + method.getName());
                } catch (Throwable ignored) {
                }
            }
        }
        Logs.i("xsof score hooked=" + n);
    }

    private static boolean isScoreMethod(Method method) {
        if (method.getReturnType() != float.class) return false;
        if (method.getParameterCount() != 3) return false;
        int beans = 0;
        for (Class<?> p : method.getParameterTypes()) {
            String sn = p.getSimpleName();
            if (sn.endsWith("FraudData") || sn.equals("ScoreConfigBean")) beans++;
        }
        return beans >= 2;
    }

    void mrm(ClassLoader cl) {
        try {
            Class<?> sm = Class.forName("android.os.ServiceManager", false,
                    ClassLoader.getSystemClassLoader());
            for (Method method : sm.getDeclaredMethods()) {
                if (!method.getName().equals("getService")
                        && !method.getName().equals("waitForService")) continue;
                if (method.getParameterCount() != 1) continue;
                m.hook(method).intercept(chain -> {
                    Object a0 = chain.getArg(0);
                    if (a0 instanceof String && ((String) a0).toLowerCase().contains("mrm")) {
                        return null;
                    }
                    return chain.proceed();
                });
            }
            Logs.i("mrm hooked");
        } catch (Throwable t) {
            Logs.i("mrm hook miss: " + t);
        }
    }
}
