package io.github.vivibibi30.hyperpguard;

/** 编码配置串中的自定义规则值；配置格式中每个字符串值仅编码一次。 */
final class ConfigCodec {
    private ConfigCodec() {}

    static String encodeCustomRules(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    static String decodeCustomRules(String value) {
        try {
            return java.net.URLDecoder.decode(value == null ? "" : value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
