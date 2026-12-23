package org.zexnocs.teaneko.mc.feature.tpa;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

/**
 * 玩家传送的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
@FoliaMainMenuEntry(id = "tpa", slot = 15, icon = Material.ENDER_PEARL, title = "玩家传送",
        description = {"选择可见的在线玩家。", "可以去对方身边，也可以邀请对方。"},
        permission = TpaService.PERMISSION, actionLabel = "选择在线玩家")
public final class TpaMenuEntry implements IFoliaGuide, IFoliaMainMenuAction {
    private final FoliaPlayerDirectory players;
    private final FoliaMenuService menus;

    /**
     * @param players 本轮登录身份与玩家可见性目录
     * @param menus 在原窗口分页展示目标
     */
    public TpaMenuEntry(FoliaPlayerDirectory players, FoliaMenuService menus) {
        this.players = players;
        this.menus = menus;
    }

    /** 只向当前玩家列出可见的其他在线玩家，翻页时只保留身份快照。 */
    @Override
    public CompletionStage<Void> open(FoliaMenuClick click) {
        return menus.updateForViewer(click.player(), click.sessionId(), TpaService.PERMISSION, viewer -> {
            var targets = players.visibleOnlinePlayerNames(viewer).stream()
                    .map(players::findOnline)
                    .flatMap(Optional::stream)
                    .filter(target -> !target.uuid().equals(click.player().uuid()))
                    .toList();
            if (targets.isEmpty()) {
                return Map.of(22, FoliaMenuButton.named(Material.BARRIER,
                                Component.text("暂时没有可选择的玩家", NamedTextColor.GRAY)),
                        47, FoliaMenuLinks.back());
            }
            return new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, Component.text("玩家传送"), targets,
                    (target, page) -> targetButton(target), FoliaMenuLinks.back()).page(1);
        });
    }

    /** 目标可能在玩家选择期间离线、重连或隐藏，点击时核对连接与可见性。 */
    private FoliaMenuButton targetButton(FoliaOnlinePlayerRef target) {
        return FoliaMenuButton.named(Material.PLAYER_HEAD, Component.text(target.name(), NamedTextColor.GOLD),
                        List.of(Component.text("左键 · 申请去对方身边", NamedTextColor.GREEN),
                                Component.text("右键 · 邀请对方来这里", NamedTextColor.YELLOW)))
                .withPlayerAction((click, viewer) -> {
                    if (!players.isOnline(target)
                            || !players.visibleOnlinePlayerNames(viewer).contains(target.name())) {
                        viewer.closeInventory();
                        viewer.sendMessage("这个玩家已不可选，请重新打开玩家传送。");
                        return;
                    }
                    String command = click.click() == ClickType.LEFT ? "tpa " : "tpa here ";
                    FoliaMenuLinks.run(viewer, command + target.uuid());
                });
    }

    /** @return 玩家传送的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("找朋友",
                        "在主菜单点玩家传送，\n再选择在线玩家。\n\n左键申请去对方那里，\n/tpa 玩家名\n"
                                + "右键邀请对方过来，\n/tpa here 玩家名"),
                new FoliaGuidePage("收到请求",
                        "先看清是谁去谁那里。\n点聊天栏绿色「接受」\n或红色「拒绝」。\n\n每次只能收一条请求，\n"
                                + "60 秒内有效。\n传送地点取接受时\n目的玩家的位置。"));
    }
}
