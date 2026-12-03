package org.zexnocs.teaneko.mc.core.menu.template;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;

import java.util.Objects;

/**
 * 解析模板中的展示文字，只开放文字与样式，移除命令、链接、悬浮和插入等交互能力。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaMenuTemplateText {
    private static final MiniMessage FORMAT = MiniMessage.miniMessage(MiniMessage.Preset.FORMATTED_TEXT);

    private FoliaMenuTemplateText() {
    }

    /**
     * @param text 支持颜色、装饰及渐变的 MiniMessage 文字
     * @return 不携带交互事件的展示组件，未开放的标签按普通文字处理
     */
    public static Component render(String text) {
        return FORMAT.deserialize(Objects.requireNonNull(text, "模板文字不能为空。"));
    }
}
