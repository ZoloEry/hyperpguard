package io.github.vivibibi30.hyperpguard;

import android.content.ContentValues;
import android.net.Uri;

import io.github.libxposed.api.XposedModule;

/**
 * 联想 ZUXOS 组件的对外接口、本地队列与服务入口。
 *
 * 类名与表名取自 TabletUE / ZuiXlog / ZuiDeviceid 三个 APK 的 DEX 常量
 * （ZUXOS 2.0.10.262）。upload_info 按表名精确匹配；xlog 的 xlog / logs
 * 表名太通用，只从 provider 与采集入口两头收。
 */
final class LenovoHooks {

    private LenovoHooks() {
    }

    /** UxProvider 的对外写入：返回 null，与它自己拒绝写入的分支一致。 */
    static void ueProvider(XposedModule m, ClassLoader cl) {
        Hooks.ret(m, cl, "com.lenovo.ue.device.provider.UxProvider", "insert",
                new Class<?>[]{Uri.class, ContentValues.class}, null);
    }

    /** upload_info：Reaper 的上报队列，拦了写入等于事件不落盘。 */
    static void ueQueue(XposedModule m, ClassLoader cl) {
        blockInsert(m, cl, "ue upload_info", "upload_info");
    }

    /** content://my.xlog/xlog 的写入：insert 返回 null、bulkInsert 返回 0。 */
    static void xlogProvider(XposedModule m, ClassLoader cl) {
        Hooks.ret(m, cl, "com.zui.xlog.provider.XlogDBProvider", "insert",
                new Class<?>[]{Uri.class, ContentValues.class}, null);
        Hooks.ret(m, cl, "com.zui.xlog.provider.XlogDBProvider", "bulkInsert",
                new Class<?>[]{Uri.class, ContentValues[].class}, Integer.valueOf(0));
    }

    /** UsageCollectorService 的采集入口：C(Intent) 与 p / q 两条落库路径，均返回 void。 */
    static void xlogCollect(XposedModule m, ClassLoader cl) {
        try {
            Class<?> c = Class.forName("com.zui.usagecollector.UsageCollectorService", false, cl);
            int n = Hooks.allByName(m, c, "C", chain -> null);
            n += Hooks.allByName(m, c, "p", chain -> null);
            n += Hooks.allByName(m, c, "q", chain -> null);
            Logs.i("xlog collect hooked=" + n);
        } catch (Throwable t) {
            Logs.i("xlog collect miss: " + t);
        }
    }

    /** Binder 取标识：onTransact code=1 直接调 DeviceidService$d#d()。 */
    static void deviceidOaid(XposedModule m, ClassLoader cl) {
        try {
            Class<?> c = Class.forName("com.zui.deviceidservice.DeviceidService$d", false, cl);
            int n = Hooks.allByName(m, c, "d", chain -> "");
            Logs.i("devid oaid hooked=" + n);
        } catch (Throwable t) {
            Logs.i("devid oaid miss: " + t);
        }
    }

    /** 按表名拦 SQLiteDatabase 的写入，返回「没有插入」的 -1。 */
    private static void blockInsert(XposedModule m, ClassLoader cl, String tag, String... tables) {
        final java.util.Set<String> names =
                new java.util.HashSet<>(java.util.Arrays.asList(tables));
        try {
            Class<?> db = Class.forName("android.database.sqlite.SQLiteDatabase", false, cl);
            int n = 0;
            for (java.lang.reflect.Method method : db.getDeclaredMethods()) {
                String name = method.getName();
                if (!"insert".equals(name) && !"insertOrThrow".equals(name)
                        && !"insertWithOnConflict".equals(name)
                        && !"replace".equals(name) && !"replaceOrThrow".equals(name)) continue;
                if (method.getReturnType() != long.class) continue;
                if (method.getParameterCount() < 1) continue;
                if (method.getParameterTypes()[0] != String.class) continue;
                try {
                    m.hook(method).intercept(chain -> {
                        Object a0 = chain.getArg(0);
                        if (a0 instanceof String && names.contains((String) a0)) {
                            Logs.i("block db write " + tag + " " + a0);
                            return Long.valueOf(-1L);
                        }
                        return chain.proceed();
                    });
                    n++;
                } catch (Throwable ignored) {
                }
            }
            Logs.i("db " + tag + " methods=" + n);
        } catch (Throwable t) {
            Logs.i("db " + tag + " miss: " + t);
        }
    }
}
