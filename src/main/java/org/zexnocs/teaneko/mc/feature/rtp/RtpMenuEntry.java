package org.zexnocs.teaneko.mc.feature.rtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * 随机传送的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
@FoliaMainMenuEntry(id = "rtp", slot = 13, icon = Material.COMPASS, title = "随机传送",
        description = {"在当前世界寻找新的落脚点。", "点开后确认才会传送。"},
        permission = RtpService.PERMISSION, actionLabel = "查看并确认")
public final class RtpMenuEntry implements IFoliaGuide, IFoliaMainMenuAction {
    private final FoliaMenuService menus;

    /** @param menus 管理本次传送确认页面 */
    public RtpMenuEntry(FoliaMenuService menus) {
        this.menus = menus;
    }

    /** 只允许再次左键点击确认图标后发起原指令，冷却和落点仍由随机传送服务决定。 */
    @Override
    public CompletionStage<Void> open(FoliaMenuClick click) {
        return menus.updateForViewer(click.player(), click.sessionId(), RtpService.PERMISSION, viewer -> Map.of(
                21, FoliaMenuButton.named(Material.LIME_DYE, Component.text("确认随机传送", NamedTextColor.GREEN),
                                List.of(Component.text("左键 · 离开当前位置，成功后进入冷却", NamedTextColor.YELLOW)))
                        .withPlayerAction((confirm, player) -> {
                            if (confirm.click() == ClickType.LEFT) {
                                FoliaMenuLinks.run(player, "rtp");
                            }
                        }),
                23, FoliaMenuLinks.back()));
    }

    /** @return 随机传送的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("出发前",
                        "想回来先设家。\n主菜单点随机传送，\n再左键绿色图标确认。\n箭头可取消并返回。\n\n"
                                + "直接输入 /rtp\n会立即开始找落点。"),
                new FoliaGuidePage("范围与冷却",
                        "以你当前位置为中心，\n在当前世界寻找落点。\n默认半径 1000 格，\n成功后默认等 60 秒。\n两项均可由服主调整。\n"
                                + "\n失败时不扣冷却。"));
    }
}
