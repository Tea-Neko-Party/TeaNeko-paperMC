package org.zexnocs.teaneko.mc.feature.itembrowser;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.util.List;

/**
 * 配方图鉴的主菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
@FoliaMainMenuEntry(id = "recipes", slot = 23, icon = Material.CRAFTING_TABLE, title = "配方图鉴",
        description = {"查看插件物品的做法与用途。", "想做硝磷基肥，先找「猫猫科技」。"},
        permission = FoliaItemBrowser.RECIPE_PERMISSION, command = "recipes", actionLabel = "浏览配方")
public final class FoliaRecipeTutorial implements IFoliaGuide {
    /** @return 配方图鉴的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("查一张配方",
                        "在主菜单点配方图鉴，\n或输入 /recipes。\n选分类或全部物品。\n\n左键物品查看做法，\n"
                                + "右键查看能做什么。\n例如点「猫猫科技」\n左键杂交架看配方，\n右键基肥查用途。"),
                new FoliaGuidePage("读懂配方页",
                        "玻璃框里看材料，\n右边看成品和数量。\n工作台旁的绿书表示\n无序合成，位置不限。\n"
                                + "有序合成按图留空。\n\n点备选原料看替换项。\n箭头翻页，指南针返回。\n这里只收录插件配方。"));
    }
}
