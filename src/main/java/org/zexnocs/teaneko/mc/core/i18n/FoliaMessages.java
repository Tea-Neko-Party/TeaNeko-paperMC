package org.zexnocs.teaneko.mc.core.i18n;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 按功能加载简体中文文案。异步读取内置模板和服主的局部覆盖，发布后只在内存中替换具名参数。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.5.0
 * @version MC-1.5.0
 */
public final class FoliaMessages {
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_READING_DUP_TREE_KEY)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .build();
    private static final Pattern PLACEHOLDER = Pattern.compile("\\{([a-zA-Z][a-zA-Z0-9_]*)}");
    private final Map<String, String> templates;

    private FoliaMessages(Map<String, String> templates) {
        this.templates = Map.copyOf(templates);
    }

    /**
     * @param dataDirectory 插件数据目录
     * @param bundle 功能文件名，不含扩展名
     * @return 合并后的不可变文案表
     * @throws UncheckedIOException 语言文件读取失败
     * @throws IllegalStateException 插件缺少内置文案
     * @throws IllegalArgumentException 功能名、文案或覆盖参数无效
     */
    public static FoliaMessages load(Path dataDirectory, String bundle) {
        if (!bundle.matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("语言文件名无效：" + bundle);
        }
        String file = "i18n/zh_cn/" + bundle + ".json";
        var entries = new HashMap<String, String>();
        try (var defaults = FoliaMessages.class.getResourceAsStream("/" + file)) {
            if (defaults == null) {
                throw new IllegalStateException("插件缺少内置语言文件：" + file);
            }
            read(defaults, entries, false);
            var external = dataDirectory.resolve(file);
            if (Files.exists(external)) {
                try (var input = Files.newInputStream(external)) {
                    read(input, entries, true);
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("语言文件读取失败：" + file, failure);
        }
        return new FoliaMessages(entries);
    }

    /** 覆盖只改变措辞，不能偷偷删去已有参数或引入调用方无法提供的参数。 */
    private static void read(InputStream input, Map<String, String> entries, boolean override) {
        var root = JSON.readTree(input);
        if (!root.isObject()) {
            throw new IllegalArgumentException("语言文件必须使用键值对象。");
        }
        for (var entry : root.properties()) {
            String key = entry.getKey();
            if (key.isBlank() || !entry.getValue().isString()) {
                throw new IllegalArgumentException("文案键和文本必须为字符串：" + key);
            }
            String value = entry.getValue().asString();
            if (override) {
                String previous = entries.get(key);
                if (previous == null || !parameters(previous).equals(parameters(value))) {
                    throw new IllegalArgumentException("覆盖的文案键或参数与内置模板不一致：" + key);
                }
            }
            entries.put(key, value);
        }
    }

    private static Set<String> parameters(String text) {
        return PLACEHOLDER.matcher(text).results().map(match -> match.group(1))
                .collect(Collectors.toSet());
    }

    /**
     * @param key 稳定的文案标识
     * @return 不含动态参数的文案
     */
    public String text(String key) {
        return format(key, Map.of());
    }

    /**
     * @param key 稳定的文案标识
     * @param arguments 按名称传入的原样文本或数值，不再次解析其中的占位符
     * @return 替换后的完整文案
     * @throws IllegalArgumentException 未声明此键或缺少模板要求的参数
     */
    public String format(String key, Map<String, ?> arguments) {
        var template = templates.get(key);
        if (template == null) {
            throw new IllegalArgumentException("未声明的文案键：" + key);
        }
        return PLACEHOLDER.matcher(template).replaceAll(match -> {
            var value = arguments.get(match.group(1));
            if (value == null) {
                throw new IllegalArgumentException("文案 " + key + " 缺少参数：" + match.group(1));
            }
            return Matcher.quoteReplacement(value.toString());
        });
    }
}
