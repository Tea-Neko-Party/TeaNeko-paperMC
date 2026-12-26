package org.zexnocs.teaneko.mc.feature.menueditor;

import org.bukkit.Material;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.nio.file.Path;
import java.util.List;

/**
 * 菜单模板的管理员菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
@FoliaMainMenuEntry(id = "menutemplate", adminOnly = true, slot = 13, icon = Material.CHEST,
        title = "i18n:menu-editor:editor.teaneko.title",
        description = {"i18n:menu-editor:editor.teaneko.intro"},
        permission = FoliaMenuEditorService.PERMISSION, command = "menutemplate list",
        actionLabel = "i18n:menu-editor:editor.teaneko.open")
public final class FoliaTemplateTutorial implements IFoliaGuide {
    private final List<FoliaGuidePage> chapters;

    /** @param dataDirectory 存放教程文案覆盖项的插件数据目录 */
    public FoliaTemplateTutorial(@Value("${teaneko.mc.data-directory}") String dataDirectory) {
        var messages = FoliaMessages.load(Path.of(dataDirectory), "menu-editor");
        chapters = List.of(
                new FoliaGuidePage(messages.text("editor.teaneko.guide.create.title"),
                        messages.text("editor.teaneko.guide.create.body")),
                new FoliaGuidePage(messages.text("editor.teaneko.guide.edit.title"),
                        messages.text("editor.teaneko.guide.edit.body")),
                new FoliaGuidePage(messages.text("editor.teaneko.guide.save.title"),
                        messages.text("editor.teaneko.guide.save.body")));
    }

    /** @return 菜单模板的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return chapters;
    }
}
