package org.zexnocs.teaneko.mc.core.menu.api;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.NamespacedKey;

import java.util.Objects;

/**
 * 将箱式菜单的上半部背景绑定到独立字体。真实槽位、按钮与权限仍由原菜单管理。
 *
 * @param key 背景在命名空间的 textures/gui/menu 目录下的相对标识
 * @param rows 原图所对应的箱子行数
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record FoliaMenuSkin(NamespacedKey key, int rows) {
    /** @throws IllegalArgumentException 行数不在一至六行内 */
    public FoliaMenuSkin {
        Objects.requireNonNull(key, "菜单背景标识不能为空。");
        if (rows < 1 || rows > 6) {
            throw new IllegalArgumentException("菜单背景必须对应一至六行箱子：" + key);
        }
    }

    /**
     * 在玩家实体域打开窗口时选择标题。背景和正文使用平级组件，避免专用字体影响普通文字。
     *
     * @param original 本地化的普通标题
     * @param actualRows 本页实际使用的箱子行数
     * @param resources 当前连接已加载本版本的配套资源
     * @return 可用时带背景的标题，其他情况原样返回普通标题
     */
    public Component title(Component original, int actualRows, boolean resources) {
        if (!resources || actualRows != rows) {
            return original;
        }
        var background = Component.text("\uE001\uE002\uE003", NamedTextColor.WHITE)
                .font(Key.key(key.namespace(), "menu/" + key.value()))
                .decoration(TextDecoration.BOLD, false)
                .decoration(TextDecoration.ITALIC, false)
                .shadowColor(ShadowColor.none());
        return Component.empty().append(background)
                .append(original.font(Key.key("minecraft", "default")).color(TextColor.color(0x404040)));
    }
}
