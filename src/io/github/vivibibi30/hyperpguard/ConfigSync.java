package io.github.vivibibi30.hyperpguard;

/**
 * {@code Settings.Global} 配置串的唯一写入口：合并写 + 世代栅栏。
 *
 * 旧实现每次改动都单开一个线程做「读 Settings → 合并 → settings put」，连点时多个
 * 读改写互相覆盖，最后一次写出去的可能是旧快照；把整段塞进单线程串行虽然解决了覆盖，
 * 但 root 授权弹窗一卡，排在后面的热重载就永远轮不到。这里两个毛病一起绕开：
 *
 * <ul>
 *   <li><b>合并写</b>：worker 永远只处理「当前最新一代」，一串连续改动的中间态不会被写出去，
 *       N 次连点最多两次落盘（在途一次 + 最新一次）；</li>
 *   <li><b>世代栅栏</b>：{@link #request()} 返回世代号，{@link #synced(long)} 表示它已落盘。
 *       等待方自带超时（见 Config#afterSync），落盘卡住也不会把调用方拖死。</li>
 * </ul>
 *
 * 快照在 worker 线程里现取自 SharedPreferences，所以调用点不需要传值，也不会用到旧值。
 */
final class ConfigSync {

    /** 由 Config 注入：把当前偏好与 Settings 合成一条配置串；返回 null / 空表示无需写入 */
    interface Builder {
        String build();
    }

    /** 由 Config 注入：把配置串写到 {\code Settings.Global}；测试里换成计数实现 */
    interface Writer {
        void write(String dump);
    }

    private static final Object LOCK = new Object();

    private static volatile long requested;
    private static volatile long committed;
    private static volatile Builder builder;
    private static volatile Writer writer;
    private static boolean workerStarted;

    private ConfigSync() {
    }

    /** 绑定快照构建器与写入实现；可重复调用，后绑定的生效 */
    static void bind(Builder b, Writer w) {
        synchronized (LOCK) {
            builder = b;
            writer = w;
            startWorker();
        }
    }

    /** 请求把当前配置落盘，返回本次的世代号；连续调用会合并成更少的实际写入。 */
    static long request() {
        synchronized (LOCK) {
            long epoch = ++requested;
            startWorker();
            LOCK.notifyAll();
            return epoch;
        }
    }

    static long requested() {
        return requested;
    }

    /** 世代 epoch 是否已落盘 */
    static boolean synced(long epoch) {
        return committed >= epoch;
    }

    private static void startWorker() {
        if (workerStarted) return;
        workerStarted = true;
        Thread t = new Thread(ConfigSync::loop, "hyperpguard-config-sync");
        t.setDaemon(true);
        t.start();
    }

    private static void loop() {
        while (true) {
            long target;
            synchronized (LOCK) {
                while (requested <= committed) {
                    try {
                        LOCK.wait();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
                target = requested;
            }
            String dump = null;
            Builder b = builder;
            try {
                dump = b == null ? null : b.build();
            } catch (Throwable t) {
                Logs.i("config build fail: " + t);
            }
            Writer w = writer;
            if (dump != null && !dump.isEmpty() && w != null) {
                try {
                    w.write(dump);
                } catch (Throwable t) {
                    Logs.i("config sync fail: " + t);
                }
            }
            synchronized (LOCK) {
                committed = target;
                LOCK.notifyAll();
            }
        }
    }
}
