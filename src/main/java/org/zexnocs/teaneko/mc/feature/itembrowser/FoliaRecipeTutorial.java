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
 * 配方图鉴的主菜单入口，涵盖查配方、开办工坊和搬机器。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.1.0
 * @version MC-1.12.0
 */
@FoliaMainMenuEntry(id = "recipes", slot = 23, icon = Material.CRAFTING_TABLE,
        title = "i18n:item-browser:browser.teaneko.catalog",
        description = {"i18n:item-browser:browser.teaneko.guide.intro", "i18n:item-browser:browser.teaneko.guide.hint"},
        permission = FoliaItemBrowser.RECIPE_PERMISSION, command = "recipes",
        actionLabel = "i18n:item-browser:browser.teaneko.guide.open")
public final class FoliaRecipeTutorial implements IFoliaGuide {
    private final List<FoliaGuidePage> chapters;

    /** @param dataDirectory 存放图鉴语言文件覆盖项的插件数据目录 */
    public FoliaRecipeTutorial(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        var messages = FoliaMessages.load(Path.of(dataDirectory), "item-browser");
        chapters = List.of("find", "read", "planter", "collect", "network", "wrench").stream()
                .map(key -> {
                    String prefix = "browser.teaneko.guide." + key;
                    return new FoliaGuidePage(messages.text(prefix + ".title"), messages.text(prefix + ".body"), key);
                })
                .toList();
    }

    /** @return 查找做法、阅读配方和使用工坊机器的步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return chapters;
    }
}
