package org.zexnocs.teaneko.mc.feature.home;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.feature.home.utils.HomeCommandUtils;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * 我的家的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
@FoliaMainMenuEntry(id = "home", slot = 11, icon = Material.RED_BED, title = "我的家",
        description = {"选择已保存的家，跨世界也能回去。", "第一次设家请在目的地输入 /home set。"},
        permission = HomeService.PERMISSION, actionLabel = "选择要回的家")
public final class HomeMenuEntry implements IFoliaGuide, IFoliaMainMenuAction {
    private final HomeService homes;
    private final FoliaMenuService menus;

    /**
     * @param homes 异步读取玩家已保存的家
     * @param menus 在当前会话显示选择页
     */
    public HomeMenuEntry(HomeService homes, FoliaMenuService menus) {
        this.homes = homes;
        this.menus = menus;
    }

    /** 查询结果只交给发起请求的窗口，传送指令按名称重新读取当前位置记录。 */
    @Override
    public CompletionStage<Void> open(FoliaMenuClick click) {
        return homes.findAllHomes(click.player().uuid()).thenCompose(list ->
                menus.updateForViewer(click.player(), click.sessionId(), HomeService.PERMISSION, viewer -> {
                    if (list.isEmpty()) {
                        return Map.of(22, FoliaMenuButton.named(Material.RED_BED,
                                        Component.text("还没有家", NamedTextColor.GOLD),
                                        List.of(Component.text("在想回来的地方输入 /home set", NamedTextColor.YELLOW))),
                                47, FoliaMenuLinks.back());
                    }
                    return new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, Component.text("我的家"), list,
                            (home, page) -> destination(home), FoliaMenuLinks.back()).page(1);
                }));
    }

    /** 已保存的名称须能作为单个指令参数，显示时使用纯文本。 */
    private static FoliaMenuButton destination(HomeService.HomeSnapshot home) {
        String name = home.homeName();
        var location = Component.text(home.worldName() + " · " + (int) Math.floor(home.x()) + ", "
                + (int) Math.floor(home.y()) + ", " + (int) Math.floor(home.z()), NamedTextColor.GRAY);
        return FoliaMenuButton.named(Material.RED_BED, Component.text(name, NamedTextColor.GOLD),
                        List.of(location, Component.text("左键 · 传送到这里", NamedTextColor.GREEN)))
                .withPlayerAction((click, player) -> {
                    if (click.click() != ClickType.LEFT) {
                        return;
                    }
                    if (HomeCommandUtils.normalizeAndValidate(name).isEmpty()
                            || name.chars().anyMatch(Character::isWhitespace)) {
                        player.sendMessage("这个家的名称无法用于传送指令，请联系管理员。");
                        return;
                    }
                    FoliaMenuLinks.run(player, "home tp " + name);
                });
    }

    /** @return 我的家的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("第一次设家",
                        "站到想回来的地方，\n朝向要保留的方向。\n输入 /home set\n保存默认家。\n\n"
                                + "以后输入 /home\n或在主菜单点我的家，\n左键目的地即可回去。"),
                new FoliaGuidePage("多个家",
                        "在农田边输入\n/home set farm\n单独保存名为 farm\n的家。同名会覆盖。\n\n"
                                + "/home tp farm 回家\n/home list 查列表\n删除农田的家用\n/home remove farm"));
    }
}
