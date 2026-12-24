package org.zexnocs.teaneko.mc.feature.tpa;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuPositions;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * 玩家传送的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@FoliaMainMenuEntry(id = "tpa", slot = 15, icon = Material.ENDER_PEARL,
        title = "i18n:menu-tpa:tpa.teaneko.title",
        description = {"i18n:menu-tpa:tpa.teaneko.intro", "i18n:menu-tpa:tpa.teaneko.hint"},
        permission = TpaService.PERMISSION, actionLabel = "i18n:menu-tpa:tpa.teaneko.open")
public final class TpaMenuEntry implements IFoliaGuide, IFoliaMainMenuAction {
    private final FoliaPlayerDirectory players;
    private final FoliaMenuService menus;
    private final FoliaMessages messages;
    private final FoliaMenuLinks links;

    /**
     * @param players 本轮登录身份与玩家可见性目录
     * @param menus 在原窗口分页展示目标
     * @param dataDirectory 玩家传送目录与教程的语言文件覆盖目录
     */
    public TpaMenuEntry(FoliaPlayerDirectory players, FoliaMenuService menus,
                        @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.players = players;
        this.menus = menus;
        messages = FoliaMessages.load(Path.of(dataDirectory), "menu-tpa", "menu-navigation");
        links = new FoliaMenuLinks(messages);
    }

    /** 只向当前玩家列出可见的其他在线玩家，翻页时只保留身份快照。 */
    @Override
    public CompletionStage<Void> open(FoliaMenuClick click) {
        return show(click, 1);
    }

    /** 每次变化重新核对可见性和连接身份。最后一页清空时回退到仍有内容的一页。 */
    private CompletionStage<Void> show(FoliaMenuClick click, int number) {
        var owner = click.player().uuid();
        var positions = new FoliaMenuPositions<UUID>(number);
        return menus.watchForViewer(click.player(), click.sessionId(), TpaService.PERMISSION,
                refresh -> players.watchVisiblePlayers(owner, refresh), viewer -> {
                    var targets = players.visibleOnlinePlayerNames(viewer).stream()
                            .map(players::findOnline)
                            .flatMap(Optional::stream)
                            .filter(target -> !target.uuid().equals(owner))
                            .toList();
                    if (targets.isEmpty()) {
                        return Map.of(22, FoliaMenuButton.named(Material.BARRIER,
                                        Component.text(messages.text("tpa.teaneko.empty"), NamedTextColor.GRAY)),
                                47, links.backButton());
                    }
                    var directory = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                            Component.text(messages.text("tpa.teaneko.title")), targets,
                            (target, page) -> targetButton(target), links.backButton());
                    return positions.page(directory, FoliaOnlinePlayerRef::uuid, this::show);
                });
    }

    /** 目标可能在玩家选择期间离线、重连或隐藏，点击时核对连接与可见性。 */
    private FoliaMenuButton targetButton(FoliaOnlinePlayerRef target) {
        return FoliaMenuButton.named(Material.PLAYER_HEAD, Component.text(target.name(), NamedTextColor.GOLD),
                        List.of(Component.text(messages.text("tpa.teaneko.visit"), NamedTextColor.GREEN),
                                Component.text(messages.text("tpa.teaneko.invite"), NamedTextColor.YELLOW)))
                .withPlayerAction((click, viewer) -> {
                    if (!players.isOnline(target)
                            || !players.visibleOnlinePlayerNames(viewer).contains(target.name())) {
                        viewer.closeInventory();
                        viewer.sendMessage(messages.text("tpa.teaneko.unavailable"));
                        return;
                    }
                    String command = click.click() == ClickType.LEFT ? "tpa " : "tpa here ";
                    links.execute(viewer, command + target.uuid());
                });
    }

    /** @return 玩家传送的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage(messages.text("tpa.teaneko.guide.find.title"),
                        messages.text("tpa.teaneko.guide.find.body")),
                new FoliaGuidePage(messages.text("tpa.teaneko.guide.receive.title"),
                        messages.text("tpa.teaneko.guide.receive.body")));
    }
}
