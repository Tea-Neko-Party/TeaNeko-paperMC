package org.zexnocs.teaneko.mc.feature.status;

import org.bukkit.Material;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.nio.file.Path;
import java.util.List;

/**
 * 插件状态的管理员菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
@FoliaMainMenuEntry(id = "status", adminOnly = true, slot = 15, icon = Material.SPYGLASS,
        title = "i18n:performance:status.teaneko.title",
        description = {"i18n:performance:status.teaneko.intro"},
        permission = "teaneko.command.status", command = "teaneko",
        actionLabel = "i18n:performance:status.teaneko.open")
public final class TeaNekoStatusTutorial implements IFoliaGuide {
    private final List<FoliaGuidePage> chapters;

    /** @param dataDirectory 存放教程文案覆盖项的插件数据目录 */
    public TeaNekoStatusTutorial(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        var messages = FoliaMessages.load(Path.of(dataDirectory), "performance");
        chapters = List.of(
                new FoliaGuidePage(messages.text("status.teaneko.guide.version.title"),
                        messages.text("status.teaneko.guide.version.body")));
    }

    /** @return 插件状态的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return chapters;
    }
}
