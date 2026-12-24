package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;

/**
 * 在菜单实体回调中以玩家身份进入本插件指令，沿用指令自身的权限、参数解析和异步反馈。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
public final class FoliaMenuLinks {
    public static final String MENU_PERMISSION = "teaneko.menu.use";
    /** 管理员菜单的独立入口权限，模板管理和模型领取仍由各自模块授权。 */
    public static final String ADMIN_PERMISSION = "teaneko.adminmenu.use";
    public static final String GUIDE_PERMISSION = "teaneko.guide.use";

    // 入口在启动时创建导航，同时为旧静态调用备好内置文案。静态对象不持有插件或容器。
    private static final FoliaMenuLinks DEFAULTS = new FoliaMenuLinks(FoliaMessages.bundled("menu-navigation"));
    private final Component backTitle;
    private final Component failure;

    /** @param messages 启动时载入的导航文案，包含服主覆盖项 */
    public FoliaMenuLinks(FoliaMessages messages) {
        backTitle = Component.text(messages.text("menu.teaneko.back"), NamedTextColor.GREEN);
        failure = Component.text(messages.text("menu.teaneko.open_failed"), NamedTextColor.RED);
    }

    /**
     * 在当前窗口仍有效时切换到目标功能。限定插件命名空间，避免同名指令被其他插件接管。
     *
     * @param viewer 当前实体回调借用的玩家
     * @param command 不带斜杠的指令，只使用固定文本或已验证的参数
     */
    public void execute(Player viewer, String command) {
        viewer.closeInventory();
        if (!viewer.performCommand("teanekomc:" + command)) {
            viewer.sendMessage(failure);
        }
    }

    /** @return 由子菜单返回主菜单并重新检查权限的导航按钮 */
    public FoliaMenuButton backButton() {
        return FoliaMenuButton.named(Material.ARROW, backTitle)
                .withPlayerAction((click, viewer) -> execute(viewer, "menu"));
    }

    /**
     * 保留使用内置文案的指令入口。
     *
     * @param viewer 当前实体回调借用的玩家
     * @param command 不带斜杠的指令
     */
    public static void run(Player viewer, String command) {
        DEFAULTS.execute(viewer, command);
    }

    /** @return 使用内置文案的返回主菜单按钮 */
    public static FoliaMenuButton back() {
        return DEFAULTS.backButton();
    }
}
