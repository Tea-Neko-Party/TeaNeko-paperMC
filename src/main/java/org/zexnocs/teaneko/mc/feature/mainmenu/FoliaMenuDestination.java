package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 入口的不可变发布快照。只在注册时读取注解和编排教程，玩家打开界面时根据实时权限附加操作提示。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.0
 */
record FoliaMenuDestination(int slot, boolean adminOnly, Material icon, String title, List<String> description,
                            String permission, String command, String actionLabel,
                            @Nullable IFoliaMainMenuAction action, @Nullable Book guide) {
    /**
     * @param entry 业务模块的声明
     * @param bean 容器创建的入口实例
     * @return 已校验且有明确点击行为的入口
     * @throws IllegalArgumentException 展示信息或操作声明不完整、有歧义
     */
    static FoliaMenuDestination bind(FoliaMainMenuEntry entry, Object bean) {
        var description = List.of(entry.description());
        if (entry.title().isBlank() || description.isEmpty() || description.stream().anyMatch(String::isBlank)
                || entry.icon().isAir() || !entry.icon().isItem() || entry.actionLabel().isBlank()) {
            throw new IllegalArgumentException("菜单入口的图标、名称、描述或操作提示无效：" + entry.id());
        }
        if (entry.permission().chars().anyMatch(Character::isWhitespace)
                || !entry.command().isEmpty() && !entry.command().matches("[a-z0-9_-]+(?: [^\\s]+)*")) {
            throw new IllegalArgumentException("菜单入口的权限或指令格式错误：" + entry.id());
        }
        var action = bean instanceof IFoliaMainMenuAction custom ? custom : null;
        if (action != null && !entry.command().isEmpty()) {
            throw new IllegalArgumentException("菜单入口不能同时指定指令和自定义操作：" + entry.id());
        }
        var guide = bean instanceof IFoliaGuide provider
                ? FoliaGuideBook.compile(entry.title(), provider.pages(), entry.adminOnly()) : null;
        if (action == null && entry.command().isEmpty() && guide == null) {
            throw new IllegalArgumentException("菜单入口缺少指令、操作或教程：" + entry.id());
        }
        return new FoliaMenuDestination(entry.slot(), entry.adminOnly(), entry.icon(), entry.title(), description,
                entry.permission(), entry.command(), entry.actionLabel(), action, guide);
    }

    /** @return 当前玩家是否仍拥有此功能的权限 */
    boolean allowed(Player viewer) {
        return permission.isEmpty() || viewer.hasPermission(permission);
    }

    /**
     * 教程目录只提供阅读操作。纯教程条目在主菜单同样只读，任何点击都不会执行其他功能。
     *
     * @param tutorials 当前是否为教程目录
     * @param canRead 玩家打开时是否有教程权限
     * @return 根据可用动作生成的按钮，无可用动作时隐藏
     */
    @Nullable FoliaMenuButton button(boolean tutorials, boolean canRead) {
        boolean readable = guide != null && canRead;
        boolean executable = !tutorials && (action != null || !command.isEmpty());
        if (!readable && !executable) {
            return null;
        }
        var lore = new ArrayList<Component>();
        for (var line : description) {
            lore.add(Component.text(line, NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false));
        }
        lore.add(Component.empty());
        if (executable) {
            lore.add(Component.text("左键 · " + actionLabel, NamedTextColor.GREEN)
                    .decoration(TextDecoration.ITALIC, false));
        }
        if (readable) {
            lore.add(Component.text((executable ? "右键" : "点击") + " · 阅读教程", NamedTextColor.YELLOW)
                    .decoration(TextDecoration.ITALIC, false));
        }
        return FoliaMenuButton.named(icon, Component.text(title, NamedTextColor.GOLD), lore)
                .withPlayerStage((click, viewer) -> {
                    boolean read = !executable || click.click() == ClickType.RIGHT;
                    if (read && !readable) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return activate(click, viewer, read);
                });
    }

    /** 在实际操作前重查入口权限和阅读权限，防止打开窗口后撤权仍然生效。 */
    private CompletionStage<Void> activate(FoliaMenuClick click, Player viewer, boolean read) {
        if (!allowed(viewer) || read && !viewer.hasPermission(FoliaMenuLinks.GUIDE_PERMISSION)) {
            viewer.closeInventory();
            viewer.sendMessage(Component.text("该入口的权限已变更，请重新打开菜单。", NamedTextColor.RED));
        } else if (read && guide != null) {
            viewer.closeInventory();
            viewer.openBook(guide);
        } else if (action != null) {
            return action.open(click);
        } else {
            FoliaMenuLinks.run(viewer, command);
        }
        return CompletableFuture.completedFuture(null);
    }
}
