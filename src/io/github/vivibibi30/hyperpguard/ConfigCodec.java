package io.github.vivibibi30.hyperpguard;

/** 编码配置串中的自定义规则值；配置格式中每个字符串值仅编码一次。 */
final class ConfigCodec {
    private ConfigCodec() {
    }

    static String encodeCustomRules(String value) {
        try {
            return java.net.URLEncoder.encode(value == null ? "" : value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        }
    }

    /**
     * 解码一次。非法 % 序列（例如规则里本来就有的「100%」）原样返回，不抛异常——
     * 导入是用户输入，不能让一个百分号把导入流程打断。
     */
    static String decodeCustomRules(String value) {
        if (value == null || value.isEmpty()) return "";
        try {
            return java.net.URLDecoder.decode(value, "UTF-8");
        } catch (java.io.UnsupportedEncodingException impossible) {
            throw new AssertionError(impossible);
        } catch (IllegalArgumentException malformed) {
            return value;
        }
    }

    /**
     * 旧版导入路径把规则二次编码过（导入的编码串被又编码一次再保存）。存储值里
     * 带「%xx」才尝试解码一次；解不开或解码后没变化就原样返回。
     */
    static String migrateLegacy(String value) {
        if (value == null || value.isEmpty() || value.indexOf('%') < 0) return value;
        String decoded = decodeCustomRules(value);
        return decoded.equals(value) ? value : decoded;
    }
}
