package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.UnaryOperator;

/**
 * 入口的不可变发布快照。只在注册时读取注解和编排教程，玩家打开界面时根据实时权限附加操作提示。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
record FoliaMenuDestination(int slot, boolean adminOnly, Material icon, String title, List<String> description,
                            String permission, String command, String actionLabel,
                            @Nullable IFoliaMainMenuAction action, List<FoliaGuideBook> guides, FoliaMenuLinks links,
                            FoliaMessages messages) {
    /**
     * @param entry 业务模块的声明
     * @param bean 容器创建的入口实例
     * @param resolve 从语言表解析注解中的文案引用
     * @param links 当次注册共用的插件指令导航
     * @param messages 本轮注册的导航文案
     * @return 已校验且有明确点击行为的入口
     * @throws IllegalArgumentException 展示信息或操作声明不完整、有歧义
     */
    static FoliaMenuDestination bind(FoliaMainMenuEntry entry, Object bean, UnaryOperator<String> resolve,
                                     FoliaMenuLinks links, FoliaMessages messages) {
        String title = resolve.apply(entry.title());
        String actionLabel = resolve.apply(entry.actionLabel());
        var description = List.of(entry.description()).stream().map(resolve).toList();
        if (title.isBlank() || description.isEmpty() || description.stream().anyMatch(String::isBlank)
                || entry.icon().isAir() || !entry.icon().isItem() || actionLabel.isBlank()) {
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
        var guides = FoliaGuideBook.bind(entry, bean, title, description.getFirst(), messages);
        if (action == null && entry.command().isEmpty() && guides.isEmpty()) {
            throw new IllegalArgumentException("菜单入口缺少指令、操作或教程：" + entry.id());
        }
        return new FoliaMenuDestination(entry.slot(), entry.adminOnly(), entry.icon(), title, description,
                entry.permission(), entry.command(), actionLabel, action, guides, links, messages);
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
     * @param menus 为多册教程创建独立的选书会话
     * @return 根据可用动作生成的按钮，无可用动作时隐藏
     */
    @Nullable FoliaMenuButton button(boolean tutorials, boolean canRead, FoliaMenuService menus) {
        boolean readable = !guides.isEmpty() && canRead;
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
            String actionHint = messages.format("menu.teaneko.action", Map.of("action", actionLabel));
            lore.add(Component.text(actionHint, NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false));
        }
        if (readable) {
            String key = guides.size() > 1 ? "menu.teaneko.select" : "menu.teaneko.read";
            String prompt = messages.text(executable ? key + "_secondary" : key);
            lore.add(Component.text(prompt, NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false));
        }
        return FoliaMenuButton.named(icon, Component.text(title, NamedTextColor.GOLD), lore)
                .withPlayerStage((click, viewer) -> {
                    boolean read = !executable || click.click() == ClickType.RIGHT;
                    if (read && !readable) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return activate(click, viewer, read, menus);
                });
    }

    /** 在实际操作前重查入口权限和阅读权限，防止打开窗口后撤权仍然生效。 */
    private CompletionStage<Void> activate(FoliaMenuClick click, Player viewer, boolean read,
                                           FoliaMenuService menus) {
        if (!allowed(viewer) || read && !viewer.hasPermission(FoliaMenuLinks.GUIDE_PERMISSION)) {
            viewer.closeInventory();
            viewer.sendMessage(Component.text(messages.text("menu.teaneko.revoked"), NamedTextColor.RED));
        } else if (read && guides.size() > 1) {
            return menus.openForViewer(click.player(), FoliaMenuLinks.GUIDE_PERMISSION,
                    reader -> shelf(reader, menus, 1));
        } else if (read) {
            viewer.closeInventory();
            viewer.openBook(guides.getFirst().book());
        } else if (action != null) {
            return action.open(click);
        } else {
            links.execute(viewer, command);
        }
        return CompletableFuture.completedFuture(null);
    }

    /**
     * 少量手册沿用中行布局。超过一窗容量时在同一会话分页，每次重绘都核对入口与管理权限。
     *
     * @param viewer 正在打开选书目录的玩家
     * @param menus 会话和教程权限的管理者
     * @param page 从一开始的选书页码
     * @return 当前入口的只读选书目录
     * @throws SecurityException 玩家不再拥有所属功能或管理权限
     */
    FoliaMenu shelf(Player viewer, FoliaMenuService menus, int page) {
        if (!allowed(viewer) || adminOnly && !viewer.hasPermission(FoliaMenuLinks.ADMIN_PERMISSION)) {
            throw new SecurityException("你没有阅读这组手册的权限。");
        }
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var heading = Component.text(messages.format("menu.teaneko.guide.shelf", Map.of("title", title)));
        String backKey = adminOnly ? "menu.teaneko.guide.admin_back" : "menu.teaneko.guide.back";
        var back = FoliaMenuButton.named(Material.ARROW, Component.text(messages.text(backKey), NamedTextColor.GREEN))
                .withPlayerAction((click, reader) -> links.execute(reader, adminOnly ? "adminmenu" : "guide"));
        var close = FoliaMenuButton.named(Material.BARRIER,
                        Component.text(messages.text("menu.teaneko.close"), NamedTextColor.RED))
                .withPlayerAction((click, reader) -> reader.closeInventory());
        int count = guides.size();
        if (count > FoliaGuideBook.SHELF_CAPACITY) {
            var pages = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, Component.text(title, NamedTextColor.GOLD),
                    guides, (volume, number) -> bookButton(volume), back);
            buttons.putAll(pages.page(page, (click, number) ->
                    menus.updateForViewer(click.player(), click.sessionId(), permission,
                            reader -> shelf(reader, menus, number).buttons())));
            buttons.put(FoliaGuideBook.SHELF_CAPACITY + 6, close);
            return new FoliaMenu(heading, buttons);
        }
        int rows = Math.max(3, Math.ceilDiv(count, 9) + 1);
        for (int i = 0; i < count; i++) {
            int slot = count <= 5 ? 13 + 2 * i - (count - 1) : i;
            buttons.put(slot, bookButton(guides.get(i)));
        }
        int navigation = FoliaMenu.sizeForRows(rows - 1);
        buttons.put(navigation, back);
        buttons.put(navigation + 4, close);
        return new FoliaMenu(heading, rows, buttons);
    }

    /** 点击时重新核对所有阅读权限，只打开当前按钮绑定的手册。 */
    private FoliaMenuButton bookButton(FoliaGuideBook volume) {
        var summary = Component.text(volume.summary(), NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false);
        return FoliaMenuButton.named(volume.icon(), Component.text(volume.displayTitle(), NamedTextColor.GOLD),
                List.of(summary)).withPlayerAction((click, reader) -> {
            reader.closeInventory();
            if (allowed(reader) && reader.hasPermission(FoliaMenuLinks.GUIDE_PERMISSION)
                    && (!adminOnly || reader.hasPermission(FoliaMenuLinks.ADMIN_PERMISSION))) {
                reader.openBook(volume.book());
            } else {
                reader.sendMessage(Component.text(messages.text("menu.teaneko.guide.revoked"), NamedTextColor.RED));
            }
        });
    }
}
