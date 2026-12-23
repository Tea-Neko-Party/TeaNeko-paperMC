package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;

/**
 * 在菜单实体回调中以玩家身份进入本插件指令，沿用指令自身的权限、参数解析和异步反馈。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.0
 */
public final class FoliaMenuLinks {
    public static final String MENU_PERMISSION = "teaneko.menu.use";
    /** 管理员菜单的独立入口权限，模板管理和模型领取仍由各自模块授权。 */
    public static final String ADMIN_PERMISSION = "teaneko.adminmenu.use";
    public static final String GUIDE_PERMISSION = "teaneko.guide.use";

    private FoliaMenuLinks() {
    }

    /**
     * 在当前窗口仍有效时切换到目标功能。限定插件命名空间，避免同名指令被其他插件接管。
     *
     * @param viewer 当前实体回调借用的玩家
     * @param command 不带斜杠的指令，只使用固定文本或已验证的参数
     */
    public static void run(Player viewer, String command) {
        viewer.closeInventory();
        if (!viewer.performCommand("teanekomc:" + command)) {
            viewer.sendMessage(Component.text("该功能暂时无法打开，请稍后再试。", NamedTextColor.RED));
        }
    }

    /** @return 由子菜单返回主菜单并重新检查权限的导航按钮 */
    public static FoliaMenuButton back() {
        return FoliaMenuButton.named(Material.ARROW, Component.text("返回主菜单", NamedTextColor.GREEN))
                .withPlayerAction((click, viewer) -> run(viewer, "menu"));
    }
}
