package io.github.vivibibi30.hyperpguard;

import java.util.ArrayList;
import java.util.List;

import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * 模块入口（libxposed 新 API）。
 *
 * 负责：按包名把注入分发给各拦截层（handlers 表：包名 → 处理函数），每层单独兜异常。
 * 不负责：具体规则与 hook 细节（NetGuard / PrivacyApis / 各 XxxHooks）。
 *
 * 拦截分四层，各自独立成文件：
 *   NetGuard      网络出口（URL / InetAddress / Socket）
 *   PrivacyApis   数据来源（应用列表 / 使用记录 / 设备标识 / 短信 / XMSF 广播）
 *   CaptureHooks  行为库写入与静默录屏
 *   AnalyticsHooks / XsofHooks / MsaHooks / TrackHooks / ImHooks   方法层
 */
public class HookEntry extends XposedModule {

    private final NetGuard net = new NetGuard(this);
    private final PrivacyApis privacy = new PrivacyApis(this);
    private final AnalyticsHooks analytics = new AnalyticsHooks(this);
    private final XsofHooks xsof = new XsofHooks(this);

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        Logs.i("module loaded: " + param.getProcessName());
    }

    private final java.util.concurrent.atomic.AtomicBoolean dispatched =
            new java.util.concurrent.atomic.AtomicBoolean();

    /** 兜底线程，热重载前需要让它退出 */
    private volatile Thread fallbackThread;

    /**
     * 热重载请求。libxposed 默认返回 false，不覆写的话框架会判定本模块拒绝热重载，
     * 模块更新后所有已注入进程都会被记成「热重载失败」。
     */
    @Override
    public boolean onHotReloading(XposedModuleInterface.HotReloadingParam param) {
        Thread t = fallbackThread;
        if (t != null) t.interrupt();
        Logs.i("hot reloading" + reason(param == null ? null : param.getExtras()));
        return true;
    }

    /**
     * 热重载来源：界面改开关后主动发起的那次带 reason=config，
     * 模块更新时框架发起的不带，日志里分开便于排查。
     */
    private static String reason(android.os.Bundle extras) {
        if (extras == null) return "";
        try {
            String r = extras.getString(HotReload.EXTRA_REASON);
            return r == null || r.isEmpty() ? "" : " (" + r + ")";
        } catch (Throwable t) {
            return "";
        }
    }

    /**
     * 热重载完成，此时已经跑在新的模块类加载器里。
     * 框架不会重放 onModuleLoaded / onPackageReady，旧 hook 也要自己卸载，
     * 所以这里手动清掉旧 hook 再按当前包重新安装一遍。
     */
    @Override
    public void onHotReloaded(XposedModuleInterface.HotReloadedParam param) {
        for (Object handle : param.getOldHookHandles()) {
            if (!(handle instanceof io.github.libxposed.api.XposedInterface.HookHandle)) continue;
            try {
                ((io.github.libxposed.api.XposedInterface.HookHandle) handle).unhook();
            } catch (Throwable t) {
                Logs.i("hot reload unhook fail: " + t);
            }
        }
        android.app.Application app = currentApplication();
        if (app == null) {
            Logs.i("hot reload: no Application in " + param.getProcessName());
            return;
        }
        String pkg = app.getPackageName();
        // 界面改开关后走的就是这条：清缓存重读，再按新开关重装 hook
        Config.reload(app.getApplicationContext());
        dispatched.set(false);
        dispatchOnce(pkg, app.getClassLoader());
        Logs.i("hot reloaded: " + pkg + reason(param.getExtras()));
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        final String pkg = param.getPackageName();
        final ClassLoader cl = param.getClassLoader();
        if (pkg == null || cl == null) return;

        android.app.Application app = currentApplication();
        if (app != null) {
            // Application 已存在：拿到本进程 Context，配置和 hook 都按真实开关走
            Config.load(app.getApplicationContext());
            dispatchOnce(pkg, cl);
            return;
        }
        // 子进程常见情况：onPackageReady 时 Application 还没创建
        if (hookApplicationOnCreate(pkg, cl)) {
            return;
        }
        Config.load(activityThreadContext(), pkg);
        dispatchOnce(pkg, cl);
    }

    /** 等 Application.onCreate 再读配置并装 hook，返回是否挂上 */
    private boolean hookApplicationOnCreate(final String pkg, final ClassLoader cl) {
        try {
            java.lang.reflect.Method m = android.app.Application.class.getDeclaredMethod("onCreate");
            hook(m).intercept(chain -> {
                Object self = chain.getThisObject();
                if (self instanceof android.app.Application) {
                    Config.load(((android.app.Application) self).getApplicationContext());
                }
                dispatchOnce(pkg, cl);
                return chain.proceed();
            });
            // 兜底：Application 迟迟不创建时，用默认值先把拦截装上
            Thread fallback = new Thread(() -> {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException ignored) {
                    return;
                }
                if (!dispatched.get()) {
                    Logs.i("onCreate timeout, use defaults: " + pkg);
                    Config.load(activityThreadContext(), pkg);
                    dispatchOnce(pkg, cl);
                }
            }, "hyperpguard-fallback");
            fallbackThread = fallback;
            fallback.start();
            Logs.i("waiting Application.onCreate: " + pkg);
            return true;
        } catch (Throwable t) {
            Logs.i("onCreate hook fail: " + t);
            return false;
        }
    }

    private void dispatchOnce(String pkg, ClassLoader cl) {
        if (!dispatched.compareAndSet(false, true)) return;
        if (!Config.masterOn()) {
            Logs.i("master off, skip: " + pkg);
            return;
        }
        try {
            dispatch(pkg, cl);
            final java.util.List<String> methodRules = Config.customMethodRules();
            if (!methodRules.isEmpty()) {
                stage("customMethods", () -> Hooks.customMethods(this, cl, methodRules));
            }
        } catch (Throwable t) {
            Logs.i("dispatch fail " + pkg + ": " + t);
            for (String line : android.util.Log.getStackTraceString(t).split("\n")) {
                if (!line.isEmpty()) Logs.i("dispatch stack " + pkg + ": " + line.trim());
            }
        }
    }

    /**
     * SystemHelper 4.x 起混淆类名变化：按签名在 c.d.a.* 里找数据出口。
     * 找不到时把候选类名（或整体类名样本）打进日志，便于补硬编码。
     */
    private boolean systemHelperUpload(ClassLoader cl) {
        final java.util.List<String> cands = Hooks.classNames(cl, s -> s.startsWith("c.d.a."), 600);
        int n = Hooks.hookBySignature(this, cands, cl,
                m -> {
                    Class<?>[] p = m.getParameterTypes();
                    return p.length == 3 && p[0] == String.class
                            && p[1] == byte[].class && p[2] == byte[].class
                            && m.getReturnType() == boolean.class;
                },
                chain -> Boolean.FALSE);
        Logs.i("systemhelper upload fallback=" + n + " scan=" + cands.size()
                + (n > 0 ? "" : " probe=" + probe(cl, cands)));
        return n > 0;
    }

    /** 写库入口：(String) 返回 void，方法名沿用 a */
    private boolean systemHelperWrite(ClassLoader cl) {
        final java.util.List<String> cands = Hooks.classNames(cl, s -> s.startsWith("c.d.a."), 600);
        int n = Hooks.hookBySignature(this, cands, cl,
                m -> m.getName().equals("a") && m.getParameterCount() == 1
                        && m.getParameterTypes()[0] == String.class
                        && m.getReturnType() == void.class,
                chain -> null);
        Logs.i("systemhelper write fallback=" + n + " scan=" + cands.size()
                + (n > 0 ? "" : " probe=" + probe(cl, cands)));
        return n > 0;
    }

    /** 候选为空说明包名前缀也变了，这时给一段整体类名样本 */
    private static String probe(ClassLoader cl, java.util.List<String> cands) {
        java.util.List<String> list = cands;
        if (list.isEmpty()) {
            list = Hooks.classNames(cl, s -> !s.startsWith("android.")
                    && !s.startsWith("java.") && !s.startsWith("kotlin."), 24);
        }
        StringBuilder sb = new StringBuilder("[");
        int max = Math.min(12, list.size());
        for (int i = 0; i < max; i++) {
            if (i > 0) sb.append(", ");
            sb.append(list.get(i));
        }
        return sb.append(']').toString();
    }

    /** 单步安装失败不影响同进程其余规则 */
    private void stage(String name, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            Logs.i("stage " + name + " fail: " + t);
        }
    }

    private void netSafe(ClassLoader cl, String tag, List<NetGuard.Rule> rules, boolean strictAll) {
        try {
            List<NetGuard.Rule> all = new ArrayList<>(rules);
            all.addAll(Config.customRules());
            net.install(cl, tag, all, strictAll);
        } catch (Throwable t) {
            Logs.i("net install fail " + tag + ": " + t);
        }
    }

    private void privacySafe(ClassLoader cl, String pkg, boolean appList, boolean usage,
                             boolean ids, boolean sms, boolean xmsf) {
        try {
            privacy.install(cl, pkg, appList, usage, ids, sms, xmsf);
        } catch (Throwable t) {
            Logs.i("privacy install fail " + pkg + ": " + t);
        }
    }

    /** 进程已创建 Application 时直接取；早期返回 null */
    private android.app.Application currentApplication() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            if (thread == null) return null;
            java.lang.reflect.Field f = at.getDeclaredField("mInitialApplication");
            f.setAccessible(true);
            Object app = f.get(thread);
            return app instanceof android.app.Application ? (android.app.Application) app : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * 系统 Context 的包名是 android，普通应用拿它查 provider 会被 AMS 拒。
     * LoadedApk#makeApplication 返回时 Application 已 attach，可用它自己的 Context 再读一次。
     */
    private void hookMakeApplication(final String pkg, final ClassLoader cl) {
        try {
            Class<?> loadedApk = Class.forName("android.app.LoadedApk", false, cl);
            for (java.lang.reflect.Method m : loadedApk.getDeclaredMethods()) {
                if (!m.getName().equals("makeApplication")) continue;
                if (m.getReturnType() != android.app.Application.class) continue;
                hook(m).intercept(chain -> {
                    Object r = chain.proceed();
                    try {
                        android.app.Application app = (android.app.Application) r;
                        Config.load(app.getApplicationContext());
                        Logs.i("app ctx config: " + Config.size());
                    } catch (Throwable t) {
                        Logs.i("app ctx config fail: " + t);
                    }
                    return r;
                });
                Logs.i("makeApplication hooked: " + pkg);
                return;
            }
            Logs.i("makeApplication not found: " + pkg);
        } catch (Throwable t) {
            Logs.i("makeApplication hook fail: " + t);
        }
    }

    /** 目标进程早期的系统 Context，只用来查询开关；拿不到就按默认值走 */
    private android.content.Context activityThreadContext() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Object thread = at.getMethod("currentActivityThread").invoke(null);
            if (thread == null) return null;
            Object ctx = at.getMethod("getSystemContext").invoke(thread);
            return ctx instanceof android.content.Context ? (android.content.Context) ctx : null;
        } catch (Throwable t) {
            return null;
        }
    }

    /** 包名 → 处理函数。加组件只在这张表里加一行，不再依赖 if 分支顺序。 */
    private final java.util.Map<String, Handler> handlers = buildHandlers();

    private interface Handler {
        void handle(String pkg, ClassLoader cl);
    }

    private java.util.Map<String, Handler> buildHandlers() {
        java.util.Map<String, Handler> m = new java.util.LinkedHashMap<>();
        m.put("com.mobiletools.systemhelper", this::h_com_mobiletools_systemhelper);
        m.put("com.miui.guardprovider", this::h_com_miui_guardprovider);
        m.put("com.miui.dmregservice", this::h_com_miui_dmregservice);
        m.put("com.miui.misightservice", this::h_com_miui_misightservice);
        m.put("com.xiaomi.trustservice", this::h_com_xiaomi_trustservice);
        m.put("com.miui.analytics", this::h_com_miui_analytics);
        m.put("com.xiaomi.aiasst.vision", this::h_com_xiaomi_aiasst_vision);
        m.put("com.miui.securitycenter", this::h_com_miui_securitycenter);
        m.put("com.miui.systemAdSolution", this::h_com_miui_systemAdSolution);
        m.put("com.sohu.inputmethod.sogou.xiaomi", this::h_com_sohu_inputmethod_sogou_xiaomi);
        m.put("com.xiaomi.type", this::h_com_xiaomi_type);
        m.put("com.baidu.input_mi", this::h_com_baidu_input_mi);
        m.put("com.iflytek.inputmethod.miui", this::h_com_iflytek_inputmethod_miui);
        m.put("com.tencent.wetype", this::h_com_tencent_wetype);
        m.put("com.bytedance.android.doubaoime", this::h_com_bytedance_android_doubaoime);
        m.put("com.xiaomi.registration", this::h_com_xiaomi_registration);
        m.put("com.miui.packageinstaller", this::h_com_miui_packageinstaller);
        m.put("com.xiaomi.market", this::h_com_xiaomi_market);
        m.put("com.xiaomi.xmsf", this::h_com_xiaomi_xmsf);
        m.put("com.miui.wmsvc", this::h_com_miui_wmsvc);
        m.put("com.xiaomi.aicr", this::h_com_xiaomi_aicr);
        m.put("com.lenovo.ue.device", this::h_com_lenovo_ue_device);
        m.put("com.zui.xlog", this::h_com_zui_xlog);
        m.put("com.zui.deviceidservice", this::h_com_zui_deviceidservice);
        return m;
    }

    private void dispatch(String pkg, ClassLoader cl) {
        Handler h = handlers.get(pkg);
        if (h != null) h.handle(pkg, cl);
    }

    private void h_com_mobiletools_systemhelper(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_SYSHELPER)) return;
            Logs.i("attach systemhelper");
            privacySafe(cl, pkg, false, false, true, false, false);
            boolean upload = Hooks.ret(this, cl, "c.d.a.b.f", "a",
                    new Class<?>[]{String.class, byte[].class, byte[].class}, Boolean.FALSE);
            boolean write = Hooks.ret(this, cl, "c.d.a.b.e", "a", new Class<?>[]{String.class}, null);
            if (!upload) upload = systemHelperUpload(cl);
            if (!write) write = systemHelperWrite(cl);
            Logs.i("systemhelper direct upload=" + upload + " write=" + write);
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_SYSHELPER)) r.add(new NetGuard.Rule("dm.wo.com.cn"));
            netSafe(cl, "systemhelper", r, Config.on(Config.K_SYSHELPER_ALLNET));
            return;
    }

    private void h_com_miui_guardprovider(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_GUARD)) return;
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_GUARD_APPLIST)) r.add(new NetGuard.Rule("flash.sec.miui.com"));
            if (Config.on(Config.K_GUARD_AIGC)) r.add(new NetGuard.Rule("detection-aigc.engine.miui.com"));
            if (Config.on(Config.K_GUARD_FRAUD)) r.add(new NetGuard.Rule("fraud-detection.engine.miui.com"));
            if (Config.on(Config.K_GP_CLOUDSCAN)) r.add(new NetGuard.Rule("virus-engine.sec.miui.com"));
            if (Config.on(Config.K_GP_ENGINELOG)) {
                r.add(new NetGuard.Rule("logupdate.avlyun.sec.miui.com"));
            }
            Logs.i("attach guardprovider, rules=" + r.size());
            privacySafe(cl, pkg, true, false, true, false, false);
            if (Config.on(Config.K_GP_SCREENGUARD)) {
                stage("screenCapture", () -> CaptureHooks.screenCapture(this, cl));
            }
            if (Config.on(Config.K_GP_PROBE) || Config.on(Config.K_GP_SEPOLICY)) {
                stage("guardProbe", () -> GuardProbeHooks.install(this, cl));
            }
            netSafe(cl, "guardprovider", r, false);
            return;
    }

    private void h_com_miui_dmregservice(String pkg, ClassLoader cl) {
            // 移动 DM 组件：App 清单、SIM 标识、基站、Wi-Fi/蓝牙扫描、BSSID
            if (!Config.on(Config.K_G_DMREG)) return;
            Logs.i("attach dmregservice");
            privacySafe(cl, pkg, true, false, true, false, false);
            if (Config.on(Config.K_DMREG)) {
                List<NetGuard.Rule> r = new ArrayList<>();
                r.add(new NetGuard.Rule("fxltsbl.com"));
                netSafe(cl, "dmregservice", r, false);
            }
            return;
    }

    private void h_com_miui_misightservice(String pkg, ClassLoader cl) {
            // 系统诊断：日志上传只在用户主动反馈或售后远程诊断时触发
            if (!Config.on(Config.K_G_MISIGHT)) return;
            Logs.i("attach misightservice");
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_MISIGHT_UPLOAD)) {
                r.add(new NetGuard.Rule("feedback.miui.com", "/misight/upload/"));
            }
            if (Config.on(Config.K_MISIGHT_MQSAS)) {
                r.add(new NetGuard.Rule("port.sec.miui.com", "/mqsas/kdxFileUpload"));
            }
            if (Config.on(Config.K_MISIGHT_KEFU)) {
                r.add(new NetGuard.Rule("chat.kefu.mi.com", "/openapi/misight/diagnostic/"));
            }
            if (Config.on(Config.K_MISIGHT_EVENTLOG)) {
                r.add(new NetGuard.Rule("event-log.cnbj1.mi-fds.com"));
            }
            netSafe(cl, "misightservice", r, false);
            return;
    }

    private void h_com_xiaomi_trustservice(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_TRUST)) return;
            Logs.i("attach trustservice");
            if (Config.on(Config.K_TRUST)) stage("mrm", () -> xsof.mrm(cl));
            List<NetGuard.Rule> r = new ArrayList<>();
            r.add(new NetGuard.Rule("deviceapi.micloud.xiaomi.net"));
            if (Config.on(Config.K_TRUST_FIND)) {
                r.add(new NetGuard.Rule("find.api.micloud.xiaomi.net"));
            }
            netSafe(cl, "trustservice", r, false);
            return;
    }

    private void h_com_miui_analytics(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_ANALYTICS)) return;
            if (!Config.on(Config.K_ANALYTICS)) return;
            Logs.i("attach analytics");
            stage("analytics", () -> analytics.install(cl));
            privacySafe(cl, pkg, true, true, true, false, true);
            List<NetGuard.Rule> r = new ArrayList<>();
            r.add(new NetGuard.Rule("miui.com"));
            r.add(new NetGuard.Rule("xiaomi.com"));
            r.add(new NetGuard.Rule("xiaomi.net"));
            r.add(new NetGuard.Rule("onetrack.mi.com"));
            r.add(new NetGuard.Rule("pubsub.googleapis.com"));
            if (Config.on(Config.K_ANALYTICS_DOH)) {
                r.add(new NetGuard.Rule("dns.google"));
                r.add(new NetGuard.Rule("8.8.8.8"));
                r.add(new NetGuard.Rule("8.8.4.4"));
            }
            netSafe(cl, "analytics", r, Config.on(Config.K_ANALYTICS_ALLNET));
            return;
    }

    private void h_com_xiaomi_aiasst_vision(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_AIASST)) return;
            if (!Config.on(Config.K_AIASST)) return;
            Logs.i("attach aiasst.vision");
            List<NetGuard.Rule> r = new ArrayList<>();
            r.add(new NetGuard.Rule("xiaomixiaoai.com", "/speech/"));
            netSafe(cl, "aiasst", r, false);
            return;
    }

    private void h_com_miui_securitycenter(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_SECCENTER)) return;
            Logs.i("attach securitycenter");
            // 设备标识默认放行：安全中心要靠 IMSI / ICCID / 手机号查套餐与流量
            privacySafe(cl, pkg, false, false,
                    Config.on(Config.K_SC_IDS), false, false);
            if (Config.on(Config.K_XSOF)) stage("xsof", () -> xsof.install(cl));
            if (Config.on(Config.K_SC_DBGUARD)) {
                stage("dbWrites", () -> CaptureHooks.dbWrites(this, cl));
            }
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_SECCENTER)) {
                r.add(new NetGuard.Rule("fraud-detection.engine.miui.com"));
            }
            r.add(new NetGuard.Rule("flash.sec.miui.com", "/detect/"));
            if (Config.on(Config.K_SC_VIRUS)) r.add(new NetGuard.Rule("virus-engine.sec.miui.com"));
            if (Config.on(Config.K_SC_FRAMEWORK)) r.add(new NetGuard.Rule("framework.sec.miui.com"));
            if (Config.on(Config.K_SC_DATA)) r.add(new NetGuard.Rule("data.sec.miui.com"));
            if (Config.on(Config.K_SC_APPCLASS)) r.add(new NetGuard.Rule("flash.sec.miui.com", "/user/cat"));
            if (Config.on(Config.K_SC_VOLUNTEER)) {
                r.add(new NetGuard.Rule("api.sec.miui.com", "/earthquake/volunteer/sensor/upload"));
            }
            if (Config.on(Config.K_SC_LOCATION)) {
                r.add(new NetGuard.Rule("api.sec.miui.com", "/LBS/"));
                r.add(new NetGuard.Rule("api.sec.miui.com", "/earthquake/volunteer/"));
                r.add(new NetGuard.Rule("srv.sec.miui.com", "/earthquake/"));
                r.add(new NetGuard.Rule("gateway-papa.cloud.weizhi.com"));
                r.add(new NetGuard.Rule("eps.caict.ac.cn"));
            }
            if (Config.on(Config.K_SC_ADB)) r.add(new NetGuard.Rule("srv.sec.miui.com", "/data/adb"));
            if (Config.on(Config.K_SC_MISC)) {
                r.add(new NetGuard.Rule("adv.sec.miui.com", "/info/layout"));
                r.add(new NetGuard.Rule("net-assistant.10046.xiaomimobile.com"));
                r.add(new NetGuard.Rule("flash.sec.miui.com", "/satisfaction/"));
            }
            if (Config.on(Config.K_SC_TRACKING)) {
                // OneTrack 统计埋点；host 是裸域名，按区域各自一条
                r.add(new NetGuard.Rule("tracking.miui.com"));
                r.add(new NetGuard.Rule("tracking.rus.miui.com"));
                r.add(new NetGuard.Rule("tracking.intl.miui.com"));
                r.add(new NetGuard.Rule("tracking.india.miui.com"));
                r.add(new NetGuard.Rule("tracking.eu.miui.com"));
                r.add(new NetGuard.Rule("sdkconfig.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.rus.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.intl.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.india.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.eu.xiaomi.com"));
            }
            netSafe(cl, "securitycenter", r, false);
            return;
    }

    private void h_com_miui_systemAdSolution(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_MSA)) return;
            Logs.i("attach msa");
            if (Config.on(Config.K_MSA_USAGE)) {
                stage("msaUsage", () -> new MsaHooks(this).installUsage(cl));
            }
            if (Config.on(Config.K_MSA_TRACK)) {
                stage("msaTrack", () -> TrackHooks.install(this, cl));
            }
            if (Config.on(Config.K_MSA_SPLASH)) {
                stage("msaSplash", () -> new MsaHooks(this).installSplash(cl));
            }
            // 广告 SDK 失败会重试，域名层默认不拦，保留自定义规则入口
            netSafe(cl, "msa", new ArrayList<>(), false);
            return;
    }

    private void h_com_sohu_inputmethod_sogou_xiaomi(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_IME_SOGOU)) return;
            Logs.i("attach sogou ime");
            if (Config.on(Config.K_SOGOU_CLIPBOARD)) {
                stage("sogouClipboard", () -> ImHooks.sogouClipboard(this, cl));
            }
            List<NetGuard.Rule> r = new ArrayList<>();
            // 统计域名是搜狗自有链路，与 OneTrack 无关；两个域名同属统计上报，共用一个开关
            if (Config.on(Config.K_SOGOU_PINGBACK)) {
                r.add(new NetGuard.Rule("kpi2.android.shouji.sogou.com"));
                r.add(new NetGuard.Rule("instantpb.android.shouji.sogou.com"));
            }
            netSafe(cl, "sogou", r, false);
            return;
    }

    private void h_com_xiaomi_type(String pkg, ClassLoader cl) {
            // 小米输入法：内嵌 OneTrack；自研击键统计（duration_s / key_cnt / action_list）
            // 类名混淆且没有稳定域名，暂不覆盖，见 docs/RULES.md
            if (!Config.on(Config.K_G_IME_MITYPE)) return;
            Logs.i("attach mitype ime");
            if (Config.on(Config.K_MITYPE_TRACK)) TrackHooks.install(this, cl);
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_MITYPE_TRACK)) {
                // OneTrack 上报域名：tracking 与 sdkconfig 各区域各一条
                r.add(new NetGuard.Rule("tracking.miui.com"));
                r.add(new NetGuard.Rule("tracking.intl.miui.com"));
                r.add(new NetGuard.Rule("tracking.rus.miui.com"));
                r.add(new NetGuard.Rule("tracking.india.miui.com"));
                r.add(new NetGuard.Rule("tracking.eu.miui.com"));
                r.add(new NetGuard.Rule("sdkconfig.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.intl.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.rus.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.india.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.eu.xiaomi.com"));
            }
            netSafe(cl, "mitype", r, false);
            return;
    }

    private void h_com_baidu_input_mi(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_IME_BAIDU)) return;
            Logs.i("attach baidu ime");
            if (Config.on(Config.K_BAIDU_STATS)) {
                stage("baiduStats", () -> ImHooks.baiduStats(this, cl));
            }
            if (Config.on(Config.K_BAIDU_SPEECH)) {
                stage("baiduSpeech", () -> ImHooks.baiduSpeech(this, cl));
            }
            return;
    }

    private void h_com_iflytek_inputmethod_miui(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_IME_IFLYTEK)) return;
            Logs.i("attach iflytek ime");
            if (Config.on(Config.K_IFLYTEK_STATS)) {
                stage("iflytekStats", () -> ImHooks.iflytekStats(this, cl));
            }
            return;
    }

    private void h_com_tencent_wetype(String pkg, ClassLoader cl) {
            /* 微信输入法。类可能被 LSPatch 之类的注入器重新装载，
             * 方法层全部走 stage() 兜异常，失败只记 miss，不影响域名层。 */
            if (!Config.on(Config.K_G_IME_WETYPE)) return;
            Logs.i("attach wetype ime");
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_WETYPE_TRACK)) {
                r.add(new NetGuard.Rule("h.trace.qq.com"));
                r.add(new NetGuard.Rule("rdelivery.qq.com"));
                r.add(new NetGuard.Rule("rconfig.qq.com"));
                r.add(new NetGuard.Rule("r.release.qq.com"));
                r.add(new NetGuard.Rule("dev.release.qq.com"));
                r.add(new NetGuard.Rule("rqd.uu.qq.com"));
            }
            if (Config.on(Config.K_WETYPE_CRASH)) {
                r.add(new NetGuard.Rule("bugly.qq.com"));
                r.add(new NetGuard.Rule("bugly.tencent.com"));
                r.add(new NetGuard.Rule("bugly.qcloud.com"));
                r.add(new NetGuard.Rule("rmonitor.qq.com"));
            }
            if (Config.on(Config.K_WETYPE_CLOUD)) {
                r.add(new NetGuard.Rule("wetype.wxqcloud.qq.com"));
                r.add(new NetGuard.Rule("z.weixin.qq.com"));
                r.add(new NetGuard.Rule("myqcloud.com"));
            }
            netSafe(cl, "wetype", r, false);
            return;
    }

    private void h_com_bytedance_android_doubaoime(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_IME_DOUBAO)) return;
            Logs.i("attach doubao ime");
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_DOUBAO_TRACK)) {
                r.add(new NetGuard.Rule("mon.zijieapi.com"));
                r.add(new NetGuard.Rule("log.zijieapi.com"));
                r.add(new NetGuard.Rule("mon.snssdk.com"));
                r.add(new NetGuard.Rule("i.snssdk.com"));
            }
            if (Config.on(Config.K_DOUBAO_CONFIG)) {
                r.add(new NetGuard.Rule("rc.snssdk.com"));
                r.add(new NetGuard.Rule("vcs.zijieapi.com"));
                r.add(new NetGuard.Rule("scc.bytedance.com"));
                r.add(new NetGuard.Rule("rmc.bytedance.com"));
                r.add(new NetGuard.Rule("verify.zijieapi.com"));
                r.add(new NetGuard.Rule("verify.snssdk.com"));
            }
            if (Config.on(Config.K_DOUBAO_CLOUD)) {
                r.add(new NetGuard.Rule("ime.doubao.com"));
                r.add(new NetGuard.Rule("shurufa.doubao.com"));
            }
            netSafe(cl, "doubao", r, false);
            return;
    }

    private void h_com_xiaomi_registration(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_REGISTRATION)) return;
            Logs.i("attach registration");
            privacySafe(cl, pkg, false, false, true, true, false);
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_REG_ZZHC)) r.add(new NetGuard.Rule("zzhc.vnet.cn"));
            if (Config.on(Config.K_REG_TYPDM)) r.add(new NetGuard.Rule("typdm.tydevice.com"));
            netSafe(cl, "registration", r, false);
            return;
    }

    private void h_com_miui_packageinstaller(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_PKG)) return;
            boolean pathOn = Config.on(Config.K_PATH);
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_PKG_AVL)) {
                r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/avl/upload"));
            }
            if (pathOn && Config.on(Config.K_PKG_STAT)) {
                r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/statistics/appactive"));
            }
            if (Config.on(Config.K_AD_PKG)) {
                // 这三个是纯域名规则，不该受「路径特征拦截」开关影响
                r.add(new NetGuard.Rule("api.ad.xiaomi.com"));
                r.add(new NetGuard.Rule("monitor-check.ad.xiaomi.com"));
                r.add(new NetGuard.Rule("sdkconfig.ad.xiaomi.com"));
                if (pathOn) {
                    r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/info/layout"));
                    // 推荐位的应用图标走商店图片 CDN，只拦缩略图路径
                    r.add(new NetGuard.Rule("t1.a.market.xiaomi.com", "/thumbnail/"));
                    r.add(new NetGuard.Rule("t2.a.market.xiaomi.com", "/thumbnail/"));
                }
            }
            if (Config.on(Config.K_PKG_CLOUD)) {
                // 云端参数：新未注册应用的备案提示、按钮文案、安全模式默认值都从这里下发
                // 5.4.x 安装器改走 /v3/cloud_config/query，v2 只覆盖老版本
                r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/v2/cloud_config/query"));
                r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/v3/cloud_config/query"));
                r.add(new NetGuard.Rule("preview-api.installer.xiaomi.com", "/v2/cloud_config/query"));
                r.add(new NetGuard.Rule("preview-api.installer.xiaomi.com", "/v3/cloud_config/query"));
            }
            if (Config.on(Config.K_PKG_RISK)) {
                // 云端风险校验：会带上待装应用的包名与哈希
                r.add(new NetGuard.Rule("verify.sec.xiaomi.com"));
                r.add(new NetGuard.Rule("tz.sec.xiaomi.com"));
            }
            if (Config.on(Config.K_PKG_GAME)) {
                // 游戏安装时的防篡改检查，含 normal / safemode / enhancemode
                r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/v2/game/interceptcheck"));
                r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/v3/game/interceptcheck"));
                r.add(new NetGuard.Rule("api.installer.xiaomi.com", "/v4/game/interceptcheck"));
            }
            // 方法层：MSA OAID，返回空串
            if (Config.on(Config.K_PKG_OAID)) {
                final java.util.List<String> oaCands = Hooks.classNames(
                        cl, s -> s.contains("OAID") || s.contains("MdidSdkHelper"), 80);
                int n = Hooks.hookBySignature(this, oaCands, cl,
                        m -> m.getReturnType() == String.class
                                && m.getParameterCount() <= 2
                                && m.getName().toLowerCase().contains("oaid"),
                        chain -> "");
                if (n == 0) {
                    // 方法名被混淆时，退到「类名含 OAID、返回 String、参数不超过 2」
                    n = Hooks.hookBySignature(this, oaCands, cl,
                            m -> m.getReturnType() == String.class && m.getParameterCount() <= 2,
                            chain -> "");
                }
                Logs.i("packageinstaller oaid hooked=" + n);
            }
            // 方法层：广告缓存读取，返回 null 让推荐位不渲染
            if (Config.on(Config.K_AD_PKG)) {
                int n = Hooks.hookBySignature(this,
                        Hooks.classNames(cl, s -> !s.startsWith("android.")
                                && !s.startsWith("java.") && !s.startsWith("kotlin."), 2500),
                        cl,
                        m -> m.getParameterCount() == 1
                                && m.getParameterTypes()[0] == String.class
                                && m.getReturnType().getName().contains("AdModel"),
                        chain -> null);
                Logs.i("packageinstaller ad cache hooked=" + n);
            }
            // 方法层：安装页广告位请求入口，static void 7 参、第 3 参 Integer、末参回调接口
            if (Config.on(Config.K_AD_PKG)) {
                Hooks.MethodFilter ad = m -> java.lang.reflect.Modifier.isStatic(m.getModifiers())
                        && m.getReturnType() == void.class
                        && m.getParameterCount() == 7
                        && m.getParameterTypes()[0] == String.class
                        && m.getParameterTypes()[1] == String.class
                        && m.getParameterTypes()[2] == Integer.class
                        && m.getParameterTypes()[3] == String.class
                        && m.getParameterTypes()[6].isInterface();
                int n = Hooks.hookBySignature(this,
                        Hooks.classNames(cl, s -> !s.startsWith("android.")
                                && !s.startsWith("java.") && !s.startsWith("kotlin."), 2500),
                        cl, ad, chain -> null);
                Logs.i("packageinstaller ad method hooked=" + n);
            }
            // 方法层：安装活跃统计入口，AppActiveStatService 内的 void(List) 方法
            if (Config.on(Config.K_PKG_STAT)) {
                int n = Hooks.hookBySignature(this,
                        Hooks.classNames(cl, s -> s.contains("AppActiveStatService"), 40), cl,
                        m -> m.getReturnType() == void.class
                                && m.getParameterCount() == 1
                                && java.util.List.class.isAssignableFrom(m.getParameterTypes()[0]),
                        chain -> null);
                Logs.i("packageinstaller stat method hooked=" + n);
            }
            // 方法层：AVL 上报入口，静态 4 参、第二参为 ApkInfo、返回 void
            if (Config.on(Config.K_PKG_AVL)) {
                Hooks.MethodFilter avl = m -> java.lang.reflect.Modifier.isStatic(m.getModifiers())
                        && m.getParameterCount() == 4
                        && m.getParameterTypes()[1].getName().contains("ApkInfo")
                        && m.getReturnType() == void.class;
                int n = Hooks.hookBySignature(this,
                        Hooks.classNames(cl, s -> s.startsWith("C2."), 900), cl, avl, chain -> null);
                if (n == 0) {
                    // 包名前缀变了就退到全量扫描
                    n = Hooks.hookBySignature(this,
                            Hooks.classNames(cl, s -> !s.startsWith("android.")
                                    && !s.startsWith("java.") && !s.startsWith("kotlin."), 2500),
                            cl, avl, chain -> null);
                }
                Logs.i("packageinstaller avl method hooked=" + n);
            }
            Logs.i("attach packageinstaller, rules=" + r.size());
            netSafe(cl, "packageinstaller", r, false);
            return;
    }

    private void h_com_xiaomi_market(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_AD_MARKET)) return;
            Logs.i("attach market");
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_AD_MARKET)) r.add(new NetGuard.Rule("sdkconfig.ad.xiaomi.com"));
            if (Config.on(Config.K_MARKET_TRACK)) {
                r.add(new NetGuard.Rule("tracking.miui.com", "/track/"));
            }
            netSafe(cl, "market", r, false);
            return;
    }

    private void h_com_xiaomi_xmsf(String pkg, ClassLoader cl) {
            if (!Config.on(Config.K_G_AD_XMSF)) return;
            Logs.i("attach xmsf");
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_AD_XMSF)) r.add(new NetGuard.Rule("adv.sec.miui.com"));
            if (Config.on(Config.K_XMSF_TRACK)) {
                r.add(new NetGuard.Rule("tracking.miui.com", "/track/"));
            }
            netSafe(cl, "xmsf", r, false);
            return;
    }

    private void h_com_miui_wmsvc(String pkg, ClassLoader cl) {
            // 网络管理服务：诊断类 OneTrack 埋点（tracking.miui.com / sdkconfig）
            if (!Config.on(Config.K_G_WM)) return;
            Logs.i("attach wmsvc");
            if (Config.on(Config.K_WM_TRACK)) TrackHooks.install(this, cl);
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_WM_TRACK)) trackHosts(r);
            netSafe(cl, "wmsvc", r, false);
            return;
    }

    private void h_com_xiaomi_aicr(String pkg, ClassLoader cl) {
            // AI 内容识别组件：OneTrack 埋点；不影响本地识别与模型推理
            if (!Config.on(Config.K_G_AICR)) return;
            Logs.i("attach aicr");
            if (Config.on(Config.K_AICR_TRACK)) TrackHooks.install(this, cl);
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_AICR_TRACK)) trackHosts(r);
            netSafe(cl, "aicr", r, false);
            return;
    }

    private void h_com_lenovo_ue_device(String pkg, ClassLoader cl) {
            // TabletUE：体验计划采集 + Reaper 上报；ZUXOS 2.0.10.262 / 8.6.238
            if (!Config.on(Config.K_G_LENOVO_UE)) return;
            Logs.i("attach lenovo.ue.device");
            // 设备标识与已装应用列表：这个组件是采集方，不是在替用户查东西
            if (Config.on(Config.K_LUE_IDS) || Config.on(Config.K_LUE_USAGE)) {
                privacySafe(cl, pkg, Config.on(Config.K_LUE_IDS), Config.on(Config.K_LUE_USAGE),
                        Config.on(Config.K_LUE_IDS), false, false);
            }
            if (Config.on(Config.K_LUE_TRACK)) stage("reaper ue", () -> ReaperHooks.install(this, cl, "ue"));
            if (Config.on(Config.K_LUE_PROVIDER)) {
                stage("ue provider", () -> LenovoHooks.ueProvider(this, cl));
            }
            if (Config.on(Config.K_LUE_DB)) stage("ue queue", () -> LenovoHooks.ueQueue(this, cl));
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_LUE_NET)) {
                // FSR 是联想的反馈 / 服务报告出口，Reaper 走 gr.lenovomm.com 的 /reaper/ 路径
                r.add(new NetGuard.Rule("uefsr.lenovomm.com"));
                r.add(new NetGuard.Rule("osfsr.lenovomm.com"));
                r.add(new NetGuard.Rule("gr.lenovomm.com", "/reaper/server/"));
            }
            netSafe(cl, "lenovo.ue.device", r, false);
            return;
    }

    private void h_com_zui_xlog(String pkg, ClassLoader cl) {
            // ZuiXlog：使用行为采集、对外事件库、Reaper 上报
            if (!Config.on(Config.K_G_LENOVO_XLOG)) return;
            Logs.i("attach zui.xlog");
            if (Config.on(Config.K_LXLOG_COLLECT)) {
                stage("xlog collect", () -> LenovoHooks.xlogCollect(this, cl));
            }
            if (Config.on(Config.K_LXLOG_PROVIDER)) {
                stage("xlog provider", () -> LenovoHooks.xlogProvider(this, cl));
            }
            if (Config.on(Config.K_LXLOG_TRACK)) {
                stage("reaper xlog", () -> ReaperHooks.install(this, cl, "xlog"));
            }
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_LXLOG_NET)) {
                r.add(new NetGuard.Rule("osfsr.lenovomm.com"));
                r.add(new NetGuard.Rule("gr.lenovomm.com", "/reaper/server/"));
            }
            netSafe(cl, "zui.xlog", r, false);
            return;
    }

    private void h_com_zui_deviceidservice(String pkg, ClassLoader cl) {
            // 设备标识服务：IMEI / OAID 映射上报，Binder 对外发标识
            if (!Config.on(Config.K_G_LENOVO_DEVID)) return;
            Logs.i("attach zui.deviceidservice");
            if (Config.on(Config.K_LDID_OAID)) {
                stage("devid oaid", () -> LenovoHooks.deviceidOaid(this, cl));
            }
            List<NetGuard.Rule> r = new ArrayList<>();
            if (Config.on(Config.K_LDID_NET)) {
                // 同域还有 light / 商店等接口，只断 imeimapping 这一条
                r.add(new NetGuard.Rule("cloud-service.lenovomm.com", "/zui/v1/imeimapping"));
            }
            netSafe(cl, "zui.deviceidservice", r, false);
            return;
    }

    /** OneTrack 的上报域名：tracking 与 sdkconfig 各区域都各有一条 */
    private static void trackHosts(List<NetGuard.Rule> r) {
        r.add(new NetGuard.Rule("tracking.miui.com"));
        r.add(new NetGuard.Rule("tracking.intl.miui.com"));
        r.add(new NetGuard.Rule("tracking.rus.miui.com"));
        r.add(new NetGuard.Rule("tracking.india.miui.com"));
        r.add(new NetGuard.Rule("tracking.eu.miui.com"));
        r.add(new NetGuard.Rule("sdkconfig.xiaomi.com"));
        r.add(new NetGuard.Rule("sdkconfig.intl.xiaomi.com"));
        r.add(new NetGuard.Rule("sdkconfig.rus.xiaomi.com"));
        r.add(new NetGuard.Rule("sdkconfig.india.xiaomi.com"));
        r.add(new NetGuard.Rule("sdkconfig.eu.xiaomi.com"));
    }
}
