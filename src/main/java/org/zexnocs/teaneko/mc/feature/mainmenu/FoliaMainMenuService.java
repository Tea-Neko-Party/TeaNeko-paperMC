package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * 一次登记玩家与管理员入口。教程目录复用玩家布局，管理员的操作和教程只在独立窗口中展示。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@TeaNekoInitializer(priority = 100, dependsOn = FoliaMenuService.class)
public final class FoliaMainMenuService implements ITeaNekoInitializer {
    private static final FoliaMenuSkin PLAYER_SKIN =
            new FoliaMenuSkin(new NamespacedKey("teaneko", "main_menu"), FoliaMenu.DEFAULT_ROWS);
    private final IBeanScanner scanner;
    private final FoliaMenuService menus;
    private final RegistrationSlot<Directory> directory = new RegistrationSlot<>("功能菜单目录");

    /**
     * @param scanner 仅在初始化时查找声明入口的组件
     * @param menus 管理库存会话与实体回调
     */
    public FoliaMainMenuService(IBeanScanner scanner, FoliaMenuService menus) {
        this.scanner = scanner;
        this.menus = menus;
    }

    /**
     * 一次发布全部有效入口，冲突时报告两个来源，禁止互相覆盖。
     *
     * @throws IllegalArgumentException 入口声明无效、标识重复或在同一菜单内占用同一位置
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        directory.register(() -> {
            var resolve = FoliaMessages.references(() -> plugin.getDataFolder().toPath());
            var messages = FoliaMessages.load(plugin.getDataFolder().toPath(), "menu-navigation");
            var links = new FoliaMenuLinks(messages);
            var ids = new HashMap<String, String>();
            var playerSlots = new HashMap<Integer, String>();
            var adminSlots = new HashMap<Integer, String>();
            var entries = new HashMap<String, FoliaMenuDestination>();
            scanner.getBeansWithAnnotation(FoliaMainMenuEntry.class).forEach((name, pair) -> {
                var entry = pair.first();
                if (entry.id().isBlank() || !entry.id().equals(entry.id().strip())) {
                    throw new IllegalArgumentException("菜单入口标识为空或带有首尾空白：" + name);
                }
                var previous = ids.putIfAbsent(entry.id(), name);
                if (previous != null) {
                    throw new IllegalArgumentException("菜单入口标识重复：" + entry.id() + "，来自 " + previous + " 和 " + name);
                }
                if (entry.slot() < 0 || entry.slot() >= FoliaMenu.sizeForRows(FoliaMenu.DEFAULT_ROWS - 1)) {
                    throw new IllegalArgumentException("菜单槽位须在 0 至 44 之间：" + name + " 使用了 " + entry.slot());
                }
                var slots = entry.adminOnly() ? adminSlots : playerSlots;
                previous = slots.putIfAbsent(entry.slot(), name);
                if (previous != null) {
                    String menu = entry.adminOnly() ? "管理员菜单" : "主菜单";
                    throw new IllegalArgumentException(menu + "槽位冲突：" + entry.slot() + "，来自 " + previous + " 和 " + name);
                }
                entries.put(entry.id(), FoliaMenuDestination.bind(entry, pair.second(), resolve, links, messages));
            });
            return new Directory(Map.copyOf(entries), messages, links);
        });
    }

    /**
     * 在玩家所属实体域按最新权限生成面板。控制台与打开前撤权的玩家由原指令通道接收反馈。
     *
     * @param actor 指令发送者快照
     * @param tutorials 是否只展示教程入口
     * @return 打开界面或反馈完成的阶段
     */
    public CompletionStage<Void> open(FoliaCommandActor actor, boolean tutorials) {
        var panel = tutorials ? Panel.GUIDE : Panel.PLAYER;
        return open(actor, panel, viewer -> layout(viewer, panel));
    }

    /**
     * 从书页返回已登记的公开选书目录，只允许阅读，无法借此触发业务操作或打开管理入口。
     *
     * @param actor 指令发送者快照
     * @param id 教程所属入口的标识
     * @param page 从一开始的选书页码，非法输入为零
     * @return 打开选书目录或发送反馈的阶段
     */
    public CompletionStage<Void> openGuide(FoliaCommandActor actor, String id, int page) {
        var current = directory.requireReady();
        var entry = current.entries().get(id);
        if (entry == null || entry.adminOnly() || entry.guides().size() < 2) {
            return actor.sendMessage(current.messages().text("menu.teaneko.guide_usage"));
        }
        if (page < 1 || page > Math.ceilDiv(entry.guides().size(), FoliaGuideBook.SHELF_CAPACITY)) {
            return actor.sendMessage(current.messages().text("menu.teaneko.guide.page_usage"));
        }
        return open(actor, Panel.GUIDE, reader -> entry.shelf(reader, menus, page));
    }

    /**
     * 使用独立的管理员权限创建会话，后续点击与更新由菜单服务按同一权限复核。
     *
     * @param actor 指令发送者快照
     * @return 窗口打开或拒绝提示完成的阶段
     * @since MC-1.3.0
     */
    public CompletionStage<Void> openAdmin(FoliaCommandActor actor) {
        return open(actor, Panel.ADMIN, viewer -> layout(viewer, Panel.ADMIN));
    }

    /** 指令和窗口使用同一权限节点，切换到实体域后撤权也会拒绝打开。 */
    private CompletionStage<Void> open(FoliaCommandActor actor, Panel panel, Function<Player, FoliaMenu> layout) {
        var messages = directory.requireReady().messages();
        var player = actor.player();
        if (player.isEmpty()) {
            return actor.sendMessage(messages.format("menu.teaneko.in_game", Map.of("page", messages.text(panel.key))));
        }
        return menus.openForViewer(player.get(), panel.permission, layout)
                .exceptionallyCompose(failure -> {
                    var cause = TaskFuture.unwrapException(failure);
                    if (cause instanceof SecurityException) {
                        return actor.sendMessage(messages.text("menu.teaneko.denied"));
                    }
                    return CompletableFuture.failedStage(cause);
                });
    }

    /** 先按入口归属隔离，再过滤权限。用本菜单声明的最末行定位导航，不因个别玩家缺少权限而移动按钮。 */
    private FoliaMenu layout(Player viewer, Panel panel) {
        var current = directory.requireReady();
        var messages = current.messages();
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        boolean tutorials = panel == Panel.GUIDE;
        boolean canRead = tutorials || viewer.hasPermission(FoliaMenuLinks.GUIDE_PERMISSION);
        int lastSlot = 0;
        for (var entry : current.entries().values()) {
            if (entry.adminOnly() != (panel == Panel.ADMIN)) {
                continue;
            }
            lastSlot = Math.max(lastSlot, entry.slot());
            if (!entry.allowed(viewer)) {
                continue;
            }
            var button = entry.button(tutorials, canRead, menus);
            if (button != null) {
                buttons.put(entry.slot(), button);
            }
        }
        // 家和玩家传送在原窗口内分页，须保留六行容量。管理员菜单按实际入口行数另加一行导航。
        int rows = panel == Panel.ADMIN ? lastSlot / 9 + 2 : FoliaMenu.DEFAULT_ROWS;
        int navigation = FoliaMenu.sizeForRows(rows - 1);
        if (tutorials && viewer.hasPermission(FoliaMenuLinks.MENU_PERMISSION)) {
            buttons.put(navigation, current.links().backButton());
        }
        buttons.put(navigation + 4, FoliaMenuButton.named(Material.BARRIER,
                        Component.text(messages.text("menu.teaneko.close"), NamedTextColor.RED))
                .withPlayerAction((click, player) -> player.closeInventory()));
        String label = messages.text(panel.key);
        var title = Component.text(tutorials ? label : messages.format("menu.teaneko.heading", Map.of("page", label)));
        // 玩家窗口兼作家、传送和随机传送列表。底图不标出特定权限才有的入口。
        return new FoliaMenu(panel == Panel.PLAYER
                ? PLAYER_SKIN.title(title, rows, menus.hasMenuResources(viewer)) : title, rows, buttons);
    }

    /** 撤回目录与所有功能组件的引用，窗口由菜单服务统一关闭。 */
    @Override
    public void close() {
        directory.close();
    }

    /**
     * 同一轮初始化发布的入口与导航文案，点击和翻页只读取内存。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Directory(Map<String, FoliaMenuDestination> entries, FoliaMessages messages, FoliaMenuLinks links) {
    }

    /**
     * 将每个窗口的名称和权限绑定在一起，避免管理入口误用玩家窗口权限。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.3.0
     * @version MC-1.8.0
     */
    private enum Panel {
        PLAYER("menu.teaneko.player", FoliaMenuLinks.MENU_PERMISSION),
        GUIDE("menu.teaneko.guide", FoliaMenuLinks.GUIDE_PERMISSION),
        ADMIN("menu.teaneko.admin", FoliaMenuLinks.ADMIN_PERMISSION);

        private final String key;
        private final String permission;

        Panel(String key, String permission) {
            this.key = key;
            this.permission = permission;
        }
    }
}
