package io.github.vivibibi30.hyperpguard;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Proxy;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketAddress;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedInterface.Chain;
import io.github.libxposed.api.XposedInterface.ExceptionMode;
import io.github.libxposed.api.XposedInterface.HookBuilder;
import io.github.libxposed.api.XposedInterface.HookHandle;
import io.github.libxposed.api.XposedInterface.Hooker;
import io.github.libxposed.api.XposedModule;

/**
 * Tests production NetGuard against the bundled libxposed API, without ART or network I/O.
 * Only configuration, class discovery and the framework's hook execution are test doubles.
 * The protective-mode model follows the pre/post-proceed contract documented at:
 * https://libxposed.github.io/api/io/github/libxposed/api/XposedInterface.ExceptionMode.html
 */
public final class NetGuardTest {
    private static int passed;
    private static int failed;

    public static void main(String[] args) throws Throwable {
        // Control: an exception alone is NOT a denial under the default protective policy.
        Hook control = new Hook(InetAddress.class.getDeclaredMethod("getByName", String.class));
        control.intercept(chain -> { throw new UnknownHostException("intentional denial"); });
        Call defaultCall = new Call(control, "blocked.example", "/");
        check(control.invoke(defaultCall) == defaultCall.result && defaultCall.proceeds == 1,
                "protective default continues the original call");
        Hook afterProceed = new Hook(control.executable);
        afterProceed.intercept(chain -> {
            chain.proceed();
            throw new IOException("hook failure after proceed");
        });
        Call completed = new Call(afterProceed, "allowed.example", "/");
        check(afterProceed.invoke(completed) == completed.result && completed.proceeds == 1,
                "protective mode preserves the original result after proceed");
        expectOriginalFailure(afterProceed);

        List<NetGuard.Rule> rules = Arrays.asList(new NetGuard.Rule("blocked.example"),
                new NetGuard.Rule("203.0.113.10"));
        Map<Executable, Hook> hooks = install(rules, false, true);
        for (Hook hook : hooks.values()) {
            check(hook.mode == ExceptionMode.PASSTHROUGH, "passthrough: " + hook.executable);
            expect(hook, "blocked.example", "/collect", hook.hasHost());
            expect(hook, "child.blocked.example", "/collect", hook.hasHost());
            expect(hook, "allowed.example", "/collect", false);
            expect(hook, "notblocked.example", "/collect", false);
            expectOriginalFailure(hook);
        }

        // A path rule must not become a host-only block in DNS/socket hooks or when disabled.
        List<NetGuard.Rule> pathRules = Collections.singletonList(
                new NetGuard.Rule("path.example", "/collect/"));
        for (boolean pathOn : new boolean[]{true, false}) {
            for (Hook hook : install(pathRules, false, pathOn).values()) {
                boolean blocked = pathOn && hook.executable.getDeclaringClass() == URL.class;
                expect(hook, "path.example", "/collect/event", blocked);
                expect(hook, "path.example", "/public", false);
            }
        }

        // Strict mode must still allow local destinations and hostless constructors.
        for (Hook hook : install(Collections.emptyList(), true, true).values()) {
            expect(hook, "remote.example", "/", hook.hasHost());
            expect(hook, "10.evil.example", "/", hook.hasHost());
            expect(hook, "localhost", "/", false);
            expect(hook, "127.0.0.1", "/", false);
            for (String ipv6 : new String[]{"::1", "[::1]", "fc00::1", "fd12:3456::1",
                    "fe80::1", "fe80::1%1", "[fe80::1%1]", "2001:db8::1", "[2001:db8::1]"}) {
                int before = android.net.InetAddresses.calls;
                expect(hook, ipv6, "/", hook.hasHost() && ipv6.contains("2001:db8::1"));
                check(android.net.InetAddresses.calls - before == (hook.hasHost() ? 1 : 0),
                        "IPv6 uses numeric-only parser once: " + hook.executable + " " + ipv6);
            }
            if (hook.executable.getDeclaringClass() == InetAddress.class) {
                expect(hook, "not:an:ipv6", "/", true);
                Call nullHost = new Call(hook, "allowed.example", "/");
                nullHost.args.set(0, null);
                check(hook.invoke(nullHost) == nullHost.result && nullHost.proceeds == 1,
                        "null DNS host proceeds: " + hook.executable);
            }
        }

        System.out.println("NetGuard: passed " + passed + ", failed " + failed);
        if (failed != 0) System.exit(1);
    }

    private static Map<Executable, Hook> install(List<NetGuard.Rule> rules, boolean strict,
                                                  boolean pathOn) throws Exception {
        Config.pathOn = pathOn;
        Map<Executable, Hook> hooks = new LinkedHashMap<>();
        XposedInterface framework = (XposedInterface) Proxy.newProxyInstance(
                NetGuardTest.class.getClassLoader(), new Class<?>[]{XposedInterface.class},
                (proxy, method, args) -> {
                    if (!method.getName().equals("hook")) throw new AssertionError(method);
                    Executable executable = (Executable) args[0];
                    Hook hook = new Hook(executable);
                    if (hooks.put(executable, hook) != null) throw new AssertionError("duplicate hook");
                    return hook;
                });
        XposedModule module = new XposedModule() {};
        module.attachFramework(framework, () -> {});
        new NetGuard(module).install(NetGuardTest.class.getClassLoader(), "test", rules, strict);

        Set<Executable> expected = new LinkedHashSet<>();
        expected.add(URL.class.getDeclaredMethod("openConnection"));
        expected.add(InetAddress.class.getDeclaredMethod("getByName", String.class));
        expected.add(InetAddress.class.getDeclaredMethod("getAllByName", String.class));
        expected.add(okhttp3.Dns.TestDns.class.getDeclaredMethod("lookup", String.class));
        expected.addAll(Arrays.asList(Socket.class.getDeclaredConstructors()));
        expected.add(Socket.class.getDeclaredMethod("connect", SocketAddress.class));
        expected.add(Socket.class.getDeclaredMethod("connect", SocketAddress.class, int.class));
        check(hooks.keySet().equals(expected), "all expected hooks registered");
        for (Hook hook : hooks.values()) {
            check(hook.interceptor != null, "callback installed: " + hook.executable);
        }
        return hooks;
    }

    private static void expect(Hook hook, String host, String path, boolean blocked) throws Throwable {
        Call call = new Call(hook, host, path);
        Object result = null;
        Throwable thrown = null;
        try {
            result = hook.invoke(call);
        } catch (Throwable t) {
            thrown = t;
        }
        String label = hook.executable + " host=" + host + " path=" + path;
        if (blocked) {
            Class<?> expected = hook.executable.getDeclaringClass() == InetAddress.class
                    || hook.executable.getDeclaringClass() == okhttp3.Dns.TestDns.class
                    ? UnknownHostException.class : IOException.class;
            check(thrown != null && thrown.getClass() == expected, "denial exception: " + label);
            check(call.proceeds == 0, "blocked call must not proceed: " + label);
        } else {
            check(thrown == null && result == call.result && call.proceeds == 1,
                    "allowed call proceeds once, preserving result: " + label);
        }
    }

    private static void expectOriginalFailure(Hook hook) throws Throwable {
        Call call = new Call(hook, "allowed.example", "/");
        call.failure = new IOException("original failure");
        Throwable thrown = null;
        try {
            hook.invoke(call);
        } catch (Throwable t) {
            thrown = t;
        }
        check(thrown == call.failure && call.proceeds == 1,
                "original exception preserved: " + hook.executable);
    }

    private static void check(boolean condition, String label) {
        if (condition) {
            passed++;
        } else {
            failed++;
            System.out.println("FAIL " + label);
        }
    }

    private static final class Hook implements HookBuilder {
        final Executable executable;
        ExceptionMode mode = ExceptionMode.DEFAULT;
        Hooker interceptor;

        Hook(Executable executable) {
            this.executable = executable;
        }

        boolean hasHost() {
            if (!(executable instanceof Constructor<?>)) return true;
            for (Class<?> type : executable.getParameterTypes()) {
                if (type == String.class || type == InetAddress.class
                        || type == SocketAddress.class) return true;
            }
            return false;
        }

        @Override
        public HookBuilder setExceptionMode(ExceptionMode mode) {
            if (interceptor != null) throw new AssertionError("mode set after installation");
            this.mode = mode;
            return this;
        }

        @Override
        public HookHandle intercept(Hooker interceptor) {
            this.interceptor = interceptor;
            // NetGuard does not use the handle; fail loudly if that ever changes.
            return (HookHandle) Proxy.newProxyInstance(NetGuardTest.class.getClassLoader(),
                    new Class<?>[]{HookHandle.class}, (proxy, method, args) -> {
                        throw new AssertionError("Unexpected handle call: " + method);
                    });
        }

        Object invoke(Call call) throws Throwable {
            try {
                return interceptor.intercept(call);
            } catch (Throwable t) {
                if (mode == ExceptionMode.PASSTHROUGH) throw t;
                // DEFAULT resolves to PROTECTIVE without a module-level override.
                if (call.proceeds == 0) return call.proceed();
                if (call.failure != null) throw call.failure;
                return call.result;
            }
        }

        @Override public HookBuilder setPriority(int priority) { throw new AssertionError("unused"); }
        @Override public HookBuilder setId(String id) { throw new AssertionError("unused"); }
    }

    private static final class Call implements Chain {
        final Hook hook;
        final Object receiver;
        final List<Object> args = new ArrayList<>();
        final Object result = new Object();
        Throwable failure;
        int proceeds;

        Call(Hook hook, String host, String path) throws Exception {
            this.hook = hook;
            receiver = hook.executable.getDeclaringClass() == URL.class
                    ? new URL("https", host, path) : null;
            // Controlled fixture addresses: no DNS, socket creation or external connections.
            boolean local = host.equals("localhost") || host.equals("127.0.0.1");
            boolean blockedHost = host.equals("blocked.example") || host.endsWith(".blocked.example");
            byte[] ip = local ? new byte[]{127, 0, 0, 1}
                    : new byte[]{(byte) 203, 0, 113, (byte) (blockedHost ? 10 : 11)};
            for (Class<?> type : hook.executable.getParameterTypes()) {
                if (type == String.class) args.add(host);
                else if (type == InetAddress.class) args.add(host.indexOf(':') >= 0
                        ? InetAddress.getByName(host) : InetAddress.getByAddress(ip));
                else if (type == SocketAddress.class) args.add(InetSocketAddress.createUnresolved(host, 443));
                else if (type == int.class) args.add(443);
                else if (type == boolean.class) args.add(true);
                else if (type == java.net.Proxy.class) args.add(java.net.Proxy.NO_PROXY);
                else args.add(null);
            }
        }

        @Override public Executable getExecutable() { return hook.executable; }
        @Override public Object getThisObject() { return receiver; }
        @Override public List<Object> getArgs() { return args; }
        @Override public Object getArg(int index) { return args.get(index); }
        @Override public Object proceed() throws Throwable {
            proceeds++;
            if (failure != null) throw failure;
            return result;
        }
        @Override public Object proceed(Object[] args) { throw new AssertionError("unused"); }
        @Override public Object proceedWith(Object receiver) { throw new AssertionError("unused"); }
        @Override public Object proceedWith(Object receiver, Object[] args) { throw new AssertionError("unused"); }
    }
}

// Test-only collaborators: compile NetGuard itself, not Android configuration or dex scanning.
final class Config {
    static final String K_PATH = "path";
    static final String K_SNIFF = "sniff";
    static boolean pathOn;

    static boolean on(String key) {
        if (K_PATH.equals(key)) return pathOn;
        if (K_SNIFF.equals(key)) return false;
        throw new AssertionError("Unexpected config key: " + key);
    }
}

final class Hooks {
    static List<String> classNames(ClassLoader cl, Predicate<String> filter, int max) {
        String name = okhttp3.Dns.TestDns.class.getName();
        return max > 0 && filter.test(name) ? Collections.singletonList(name) : Collections.emptyList();
    }
}
