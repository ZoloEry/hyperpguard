package io.github.vivibibi30.hyperpguard;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import io.github.libxposed.api.XposedModule;

/**
 * 联想 Reaper 统计 SDK 的收口（com.lenovo.lps.reaper.sdk）。
 *
 * TabletUE 与 ZuiXlog 各自内嵌一份，事件都从 AnalyticsTracker 的 trackEvent 系列进去；
 * 拦掉就不入队、不落盘、不补发。两包的参数类不同（b.d / api.ParamMap），
 * 所以按「前缀 + void」判定，只拦 void，查询类方法保持原样。
 */
final class ReaperHooks {

    private ReaperHooks() {
    }

    /** 返回挂上的方法数；类不存在时记 miss，不抛异常。 */
    static int install(XposedModule m, ClassLoader cl, String tag) {
        int n = 0;
        try {
            Class<?> c = Class.forName("com.lenovo.lps.reaper.sdk.AnalyticsTracker", false, cl);
            for (Method method : c.getDeclaredMethods()) {
                if (!method.getName().startsWith("trackEvent")) continue;
                if (method.getReturnType() != void.class) continue;
                int mod = method.getModifiers();
                if (Modifier.isAbstract(mod) || Modifier.isNative(mod)) continue;
                try {
                    m.hook(method).intercept(chain -> null);
                    n++;
                } catch (Throwable ignored) {
                }
            }
            Logs.i("reaper " + tag + " hooked=" + n);
        } catch (Throwable t) {
            Logs.i("reaper " + tag + " miss: " + t);
        }
        return n;
    }
}
