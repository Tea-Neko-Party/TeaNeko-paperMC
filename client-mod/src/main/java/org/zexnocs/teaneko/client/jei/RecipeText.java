package org.zexnocs.teaneko.client.jei;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * JEI 原料提示和配方分类共用的语言条目。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class RecipeText {
    private static final Properties MESSAGES = new Properties();

    static {
        try (var input = RecipeText.class.getResourceAsStream("/assets/teaneko/i18n/zh_cn/jei.properties")) {
            if (input == null) {
                throw new IllegalStateException("缺少 JEI 配方文案。");
            }
            MESSAGES.load(new InputStreamReader(input, StandardCharsets.UTF_8));
        } catch (IOException failure) {
            throw new IllegalStateException("无法读取 JEI 配方文案。", failure);
        }
    }

    private RecipeText() {
    }

    /**
     * @param key 不含 jei 前缀的条目键
     * @return 供显示或替换具名参数的文案
     * @throws IllegalArgumentException 条目缺失或为空时
     */
    static String label(String key) {
        var text = MESSAGES.getProperty("jei." + key);
        if (text == null || text.isBlank()) {
            throw new IllegalArgumentException("缺少 JEI 配方文案：" + key);
        }
        return text;
    }
}
