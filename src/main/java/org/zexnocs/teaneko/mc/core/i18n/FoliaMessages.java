package org.zexnocs.teaneko.mc.core.i18n;

import org.jspecify.annotations.Nullable;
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
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * 按功能加载简体中文文案。加载时核对内置模板和服主的局部覆盖，发布后只在内存中替换具名参数。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.5.0
 * @version MC-1.8.0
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
     * 为一次声明扫描建立局部解析器。同一文件只加载一次，扫描结束后只发布解析结果。
     * 引用格式为 {@code i18n:文件名:文案键}，原有的字面值保持原样。
     *
     * @param dataDirectory 配置目录，仅在有文案引用时使用
     * @return 只在本次初始化使用的文案解析器
     */
    public static UnaryOperator<String> references(Supplier<Path> dataDirectory) {
        var loaded = new HashMap<String, FoliaMessages>();
        return value -> {
            if (!value.startsWith("i18n:")) {
                return value;
            }
            int separator = value.indexOf(':', 5);
            if (separator < 0) {
                throw new IllegalArgumentException("文案引用缺少文件名或文案键：" + value);
            }
            String bundle = value.substring(5, separator);
            return loaded.computeIfAbsent(bundle, key -> load(dataDirectory.get(), key))
                    .text(value.substring(separator + 1));
        };
    }

    /**
     * @param dataDirectory 插件数据目录
     * @param bundles 功能文件名，不含扩展名，多个文件共享同一套文案键
     * @return 合并后的不可变文案表
     * @throws UncheckedIOException 语言文件读取失败
     * @throws IllegalStateException 插件缺少内置文案
     * @throws IllegalArgumentException 功能名、文案或覆盖参数无效
     */
    public static FoliaMessages load(Path dataDirectory, String... bundles) {
        var result = new HashMap<String, String>();
        for (var bundle : bundles) {
            loadBundle(dataDirectory, bundle).forEach((key, value) -> {
                if (result.putIfAbsent(key, value) != null) {
                    throw new IllegalArgumentException("不同语言文件声明了相同文案键：" + key);
                }
            });
        }
        return new FoliaMessages(result);
    }

    /**
     * 启动时为没有插件数据目录的旧入口准备内置文案，不查找外部覆盖。
     *
     * @param bundle 功能文件名，不含扩展名
     * @return 包内文案的不可变快照
     * @throws UncheckedIOException 读取内置文件失败
     * @throws IllegalStateException 插件缺少内置文件
     * @throws IllegalArgumentException 功能名或文案无效
     */
    public static FoliaMessages bundled(String bundle) {
        return new FoliaMessages(loadBundle(null, bundle));
    }

    /** 每个外部文件只能覆盖同名内置文件，不能受合并次序影响。 */
    private static Map<String, String> loadBundle(@Nullable Path dataDirectory, String bundle) {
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
            if (dataDirectory == null) {
                return entries;
            }
            var external = dataDirectory.resolve(file);
            if (Files.exists(external)) {
                try (var input = Files.newInputStream(external)) {
                    read(input, entries, true);
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("语言文件读取失败：" + file, failure);
        }
        return entries;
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
     * @param key 可选的个体文案标识
     * @return 当前语言表是否声明了该键，供共用模板在缺省时接替
     */
    public boolean contains(String key) {
        return templates.containsKey(key);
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
