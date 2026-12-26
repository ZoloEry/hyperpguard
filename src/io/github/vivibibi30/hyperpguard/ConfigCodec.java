package io.github.vivibibi30.hyperpguard;

/**
 * 配置串里字符串值的唯一编解码器。
 *
 * 约定：{@code Settings.Global} 里每个字符串值只编码一次。URLEncoder 一定会把
 * {@code ; # / | =} 这些配置格式自身的分隔符转义掉，所以「已编码」与「明文」
 * 在字符集上是可区分的——{@link #decodeStable(String)} 就靠这一点收敛。
 *
 * 历史的 2.1.x 及更早版本在导入时没解码，存回去的值每往返一次就多一层编码，
 * 于是同一个设置里可能同时存在明文、单层、双层三种形态。读取统一走 decodeStable，
 * 写回统一走 encode，一次迁移后即恢复单层。
 */
final class ConfigCodec {

    /** 最多解几层：历史最多两层，留一层余量 */
    private static final int MAX_ROUNDS = 3;

    private ConfigCodec() {
    }

    static String encode(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (Throwable t) {
            return value == null ? "" : value;
        }
    }

    static String decodeOnce(String value) {
        try {
            return java.net.URLDecoder.decode(value == null ? "" : value, "UTF-8");
        } catch (Throwable t) {
            return value == null ? "" : value;
        }
    }

    /**
     * 反复解码到稳定，最多 {@link #MAX_ROUNDS} 轮。
     *
     * 解码对不含 {@code %} / {@code +} 的文本是恒等的，正常数据一轮即收敛；
     * 只有被历史版本重复编码过的值会继续变化。解出的文本一旦含 {@code ; # /}
     * 就说明已经到了明文（编码形态里不可能出现这三个字符），立即停止，
     * 避免把规则里本来就有的 {@code %XX} 字样再解一层。
     */
    static String decodeStable(String value) {
        String v = value == null ? "" : value;
        if (looksPlain(v)) return v;   // 已经是明文，不要再动它
        for (int round = 0; round < MAX_ROUNDS; round++) {
            String next = decodeOnce(v);
            if (next.equals(v)) return v;
            v = next;
            if (looksPlain(v)) return v;
        }
        return v;
    }

    /** 明文规则里可能出现 {@code ; # /}，而 URLEncoder 一定会转义它们 */
    private static boolean looksPlain(String v) {
        return v.indexOf(';') >= 0 || v.indexOf('#') >= 0 || v.indexOf('/') >= 0;
    }
}
