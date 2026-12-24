package org.zexnocs.teaneko.mc.feature.home;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.feature.home.utils.HomeCommandUtils;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuPositions;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * 我的家的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@FoliaMainMenuEntry(id = "home", slot = 11, icon = Material.RED_BED,
        title = "i18n:menu-home:home.teaneko.title",
        description = {"i18n:menu-home:home.teaneko.intro", "i18n:menu-home:home.teaneko.hint"},
        permission = HomeService.PERMISSION, actionLabel = "i18n:menu-home:home.teaneko.open")
public final class HomeMenuEntry implements IFoliaGuide, IFoliaMainMenuAction {
    private final HomeService homes;
    private final FoliaMenuService menus;
    private final FoliaMessages messages;
    private final FoliaMenuLinks links;

    /**
     * @param homes 异步读取玩家已保存的家
     * @param menus 在当前会话显示选择页
     * @param dataDirectory 家目录与教程的语言文件覆盖目录
     */
    public HomeMenuEntry(HomeService homes, FoliaMenuService menus,
                         @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.homes = homes;
        this.menus = menus;
        messages = FoliaMessages.load(Path.of(dataDirectory), "menu-home", "menu-navigation");
        links = new FoliaMenuLinks(messages);
    }

    /** 查询结果只交给发起请求的窗口，传送指令按名称重新读取当前位置记录。 */
    @Override
    public CompletionStage<Void> open(FoliaMenuClick click) {
        return show(click, 1);
    }

    /** 先订阅后异步读取。覆盖同名位置也要重绘坐标，只有当前页面可接收查询结果。 */
    private CompletionStage<Void> show(FoliaMenuClick click, int number) {
        var owner = click.player().uuid();
        var positions = new FoliaMenuPositions<String>(number);
        return menus.watchForViewer(click.player(), click.sessionId(), HomeService.PERMISSION,
                refresh -> homes.watch(owner, refresh), () -> homes.findAllHomes(owner), (viewer, list) -> {
                    if (list.isEmpty()) {
                        return Map.of(22, FoliaMenuButton.named(Material.RED_BED,
                                        Component.text(messages.text("home.teaneko.empty"), NamedTextColor.GOLD),
                                        List.of(Component.text(messages.text("home.teaneko.set"), NamedTextColor.YELLOW))),
                                47, links.backButton());
                    }
                    var directory = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                            Component.text(messages.text("home.teaneko.title")), list,
                            (home, page) -> destination(home), links.backButton());
                    return positions.page(directory, HomeService.HomeSnapshot::homeName, this::show);
                });
    }

    /** 已保存的名称须能作为单个指令参数，显示时使用纯文本。 */
    private FoliaMenuButton destination(HomeService.HomeSnapshot home) {
        String name = home.homeName();
        var location = Component.text(messages.format("home.teaneko.location", Map.of(
                "world", home.worldName(), "x", (int) Math.floor(home.x()),
                "y", (int) Math.floor(home.y()), "z", (int) Math.floor(home.z()))), NamedTextColor.GRAY);
        return FoliaMenuButton.named(Material.RED_BED, Component.text(name, NamedTextColor.GOLD),
                        List.of(location, Component.text(messages.text("home.teaneko.teleport"), NamedTextColor.GREEN)))
                .withPlayerAction((click, player) -> {
                    if (click.click() != ClickType.LEFT) {
                        return;
                    }
                    if (HomeCommandUtils.normalizeAndValidate(name).isEmpty()
                            || name.chars().anyMatch(Character::isWhitespace)) {
                        player.sendMessage(messages.text("home.teaneko.invalid_name"));
                        return;
                    }
                    links.execute(player, "home tp " + name);
                });
    }

    /** @return 我的家的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage(messages.text("home.teaneko.guide.first.title"),
                        messages.text("home.teaneko.guide.first.body")),
                new FoliaGuidePage(messages.text("home.teaneko.guide.more.title"),
                        messages.text("home.teaneko.guide.more.body")));
    }
}
