package org.zexnocs.teaneko.mc.feature.rtp;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.event.inventory.ClickType;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaMainMenuAction;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * 随机传送的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@FoliaMainMenuEntry(id = "rtp", slot = 13, icon = Material.COMPASS,
        title = "i18n:menu-rtp:rtp.teaneko.title",
        description = {"i18n:menu-rtp:rtp.teaneko.intro", "i18n:menu-rtp:rtp.teaneko.hint"},
        permission = RtpService.PERMISSION, actionLabel = "i18n:menu-rtp:rtp.teaneko.open")
public final class RtpMenuEntry implements IFoliaGuide, IFoliaMainMenuAction {
    private final FoliaMenuService menus;
    private final FoliaMessages messages;
    private final FoliaMenuLinks links;

    /**
     * @param menus 管理本次传送确认页面
     * @param dataDirectory 随机传送确认页与教程的语言文件覆盖目录
     */
    public RtpMenuEntry(FoliaMenuService menus, @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.menus = menus;
        messages = FoliaMessages.load(Path.of(dataDirectory), "menu-rtp", "menu-navigation");
        links = new FoliaMenuLinks(messages);
    }

    /** 只允许再次左键点击确认图标后发起原指令，冷却和落点仍由随机传送服务决定。 */
    @Override
    public CompletionStage<Void> open(FoliaMenuClick click) {
        return menus.updateForViewer(click.player(), click.sessionId(), RtpService.PERMISSION, viewer -> Map.of(
                21, FoliaMenuButton.named(Material.LIME_DYE,
                                Component.text(messages.text("rtp.teaneko.confirm"), NamedTextColor.GREEN),
                                List.of(Component.text(messages.text("rtp.teaneko.cooldown"), NamedTextColor.YELLOW)))
                        .withPlayerAction((confirm, player) -> {
                            if (confirm.click() == ClickType.LEFT) {
                                links.execute(player, "rtp");
                            }
                        }),
                23, links.backButton()));
    }

    /** @return 随机传送的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage(messages.text("rtp.teaneko.guide.start.title"),
                        messages.text("rtp.teaneko.guide.start.body")),
                new FoliaGuidePage(messages.text("rtp.teaneko.guide.range.title"),
                        messages.text("rtp.teaneko.guide.range.body")));
    }
}
