package org.zexnocs.teaneko.mc.feature.menueditor;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.util.List;

/**
 * 菜单模板的管理员菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.0
 */
@FoliaMainMenuEntry(id = "menutemplate", adminOnly = true, slot = 13, icon = Material.CHEST, title = "菜单模板",
        description = {"列出本地模板，学习创建、编辑和保存。"},
        permission = FoliaMenuEditorService.PERMISSION, command = "menutemplate list",
        actionLabel = "列出已保存模板")
public final class FoliaTemplateTutorial implements IFoliaGuide {
    /** @return 菜单模板的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("新建草稿",
                        "完整指令以\n/menutemplate\n开头，空格后接下方\n示例中的子命令。\n\n"
                                + "create farm 3\n新建三行的 farm。\n省略行数默认六行。"),
                new FoliaGuidePage("摆放图标",
                        "空手左键点上方槽位，\n再左键点背包物品，\n图标就会复制过去。\n右键上方格清除图标。\n\n"
                                + "关窗后用 name 改名，\nlore 改说明，用 | 分行\n用 edit 回到原草稿。"),
                new FoliaGuidePage("保存与查看",
                        "以下均接在\n/menutemplate 后。\n\nsave 保存当前草稿。\nview farm 预览模板。\n"
                                + "edit farm 重新编辑。\nlist 查看已存模板。\n\n下线前记得保存。"));
    }
}
