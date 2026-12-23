package org.zexnocs.teaneko.mc.feature.itembrowser;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.util.List;

/**
 * 模型预览的管理员菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.0
 */
@FoliaMainMenuEntry(id = "itembrowser", adminOnly = true, slot = 11, icon = Material.ITEM_FRAME, title = "模型预览",
        description = {"按分类检查模型和材质。", "领取物品还需要发放权限。"},
        permission = FoliaItemBrowser.PERMISSION, command = "itembrowser", actionLabel = "预览模型")
public final class FoliaModelTutorial implements IFoliaGuide {
    /** @return 模型预览的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("检查物品模型",
                        "先加载服务器资源包。\n输入 /itembrowser\n选分类或全部物品。\n\n普通左键领取一件，\n"
                                + "须有物品发放权限。\n背包满时请先留空位。\n查配方用 /recipes。"));
    }
}
