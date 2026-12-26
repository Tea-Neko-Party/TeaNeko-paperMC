package org.zexnocs.teaneko.mc.feature.breeding.config;

import org.bukkit.NamespacedKey;
import tools.jackson.core.JacksonException;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 在共享文件边界校验类型与字段，不允许宽松转换。路径从根节点随每一次取值传递。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record HybridNode(JsonNode node, String path) {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).build();
    static final String RESOURCE = "breeding/hybrid.json";
    private static final Pattern KEY = Pattern.compile("[a-z0-9_.-]+:[a-z0-9._-]+(?:/[a-z0-9._-]+)*");

    /** 严格按原始字节解码，JSON 词法阶段检查重复键，不能让同名项覆盖前一项。 */
    static HybridNode read(byte[] bytes) {
        String text;
        try {
            text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
        } catch (CharacterCodingException failure) {
            throw new IllegalArgumentException(RESOURCE + " $ 不是有效的 UTF-8。", failure);
        }
        if (text.isBlank() || text.startsWith("\uFEFF") || text.indexOf('\r') >= 0) {
            throw new IllegalArgumentException(RESOURCE + " $ 需要非空的 UTF-8 无 BOM、LF 文件。");
        }
        try (var parser = JSON.createParser(text)) {
            try {
                return new HybridNode(JSON.readTree(parser), "$");
            } catch (JacksonException failure) {
                var location = failure.getLocation();
                String place = location == null ? "" : " 第 " + location.getLineNr() + " 行，第 "
                        + location.getColumnNr() + " 列";
                throw new IllegalArgumentException(RESOURCE + " $" + parser.streamReadContext().pathAsPointer()
                        + place + " JSON 语法错误、键重复或包含多余内容。", failure);
            }
        }
    }

    Set<String> keys() {
        if (!node.isObject()) {
            throw error("需要 JSON 对象。");
        }
        for (var key : node.propertyNames()) {
            requireText(key);
        }
        return Set.copyOf(node.propertyNames());
    }

    void fields(String... allowed) {
        var accept = List.of(allowed);
        for (String name : keys()) {
            if (!accept.contains(name)) {
                throw get(name).error("未知字段。");
            }
        }
    }

    HybridNode get(String name) {
        var value = node.get(name);
        if (value == null) {
            throw error("缺少字段 " + name);
        }
        return new HybridNode(value, path + "." + name);
    }

    HybridNode at(int i) {
        return new HybridNode(node.get(i), path + "[" + i + "]");
    }

    String text() {
        if (!node.isString()) {
            throw error("需要非空的单行文本。");
        }
        var value = node.asString();
        requireText(value);
        return value;
    }

    /** 键和值均按 Unicode 标量校验。单独的代理项不能在跨端编码时被替换为其他字符。 */
    private void requireText(String value) {
        boolean content = false;
        for (int i = 0; i < value.length();) {
            int code = value.codePointAt(i);
            if (Character.isISOControl(code) || code >= Character.MIN_SURROGATE && code <= Character.MAX_SURROGATE) {
                throw error("文本或字段名包含控制字符或不完整的 Unicode 字符。");
            }
            if (!Character.isSpaceChar(code) && code != 0xFEFF) {
                content = true;
            }
            i += Character.charCount(code);
        }
        if (!content) {
            throw error("文本或字段名不能全为空白。");
        }
    }

    String oneOf(String... options) {
        String value = text();
        if (!List.of(options).contains(value)) {
            throw error("不支持的取值，应为 " + String.join("、", options));
        }
        return value;
    }

    int integer(int min, int max) {
        if (!node.isIntegralNumber() || !node.canConvertToInt() || node.asInt() < min || node.asInt() > max) {
            throw error("需要 " + min + " 至 " + max + " 的整数。");
        }
        return node.asInt();
    }

    /** 保留原始小数直到转为 binary64，显式禁用的零与解析时丢失的非零值须区分。 */
    double constant() {
        if (!node.isNumber()) {
            throw error("需要有限数值。");
        }
        var original = node.decimalValue();
        double value = original.doubleValue();
        if (!Double.isFinite(value)) {
            throw error("数值超出有限范围。");
        }
        if (value == 0 && original.signum() != 0) {
            throw error("非零常量下溢。");
        }
        return value;
    }

    double number() {
        double value = constant();
        if (value < 0) {
            throw error("需要非负有限数值。");
        }
        return value;
    }

    double probability() {
        double value = number();
        if (value > 1) {
            throw error("概率不能超过 1。");
        }
        return value;
    }

    NamespacedKey vanilla() {
        var key = id();
        if (!key.getNamespace().equals("minecraft")) {
            throw error("需要原版物品标识。");
        }
        return key;
    }

    NamespacedKey id() {
        return key(text());
    }

    NamespacedKey key(String name) {
        if (!KEY.matcher(name).matches()) {
            throw error("需要带命名空间的小写标识。");
        }
        int colon = name.indexOf(':');
        String namespace = name.substring(0, colon);
        String key = name.substring(colon + 1);
        if (namespace.equals(".") || namespace.equals("..")
                || List.of(key.split("/")).stream().anyMatch(part -> part.equals(".") || part.equals(".."))) {
            throw error("标识不可包含路径跳转。");
        }
        return new NamespacedKey(namespace, key);
    }

    IllegalArgumentException error(String message) {
        return new IllegalArgumentException(RESOURCE + " " + path + " " + message);
    }
}
