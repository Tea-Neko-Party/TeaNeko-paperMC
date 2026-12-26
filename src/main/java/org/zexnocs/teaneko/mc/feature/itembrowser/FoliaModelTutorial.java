package org.zexnocs.teaneko.mc.feature.itembrowser;

import org.bukkit.Material;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.nio.file.Path;
import java.util.List;

/**
 * 模型预览的管理员菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
@FoliaMainMenuEntry(id = "itembrowser", adminOnly = true, slot = 11, icon = Material.ITEM_FRAME,
        title = "i18n:item-browser:browser.teaneko.preview.title",
        description = {"i18n:item-browser:browser.teaneko.preview.intro",
                "i18n:item-browser:browser.teaneko.preview.permission"},
        permission = FoliaItemBrowser.PERMISSION, command = "itembrowser",
        actionLabel = "i18n:item-browser:browser.teaneko.preview.open")
public final class FoliaModelTutorial implements IFoliaGuide {
    private final List<FoliaGuidePage> chapters;

    /** @param dataDirectory 存放教程文案覆盖项的插件数据目录 */
    public FoliaModelTutorial(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        var messages = FoliaMessages.load(Path.of(dataDirectory), "item-browser");
        chapters = List.of(
                new FoliaGuidePage(messages.text("browser.teaneko.preview.guide.check.title"),
                        messages.text("browser.teaneko.preview.guide.check.body")));
    }

    /** @return 模型预览的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return chapters;
    }
}
