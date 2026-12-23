package org.zexnocs.teaneko.mc.feature.status;

import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;

import java.util.List;

/**
 * 插件状态的管理员菜单入口与分章教程。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.0
 */
@FoliaMainMenuEntry(id = "status", adminOnly = true, slot = 15, icon = Material.SPYGLASS, title = "插件状态",
        description = {"查看插件版本和核心就绪状态。"},
        permission = "teaneko.command.status", command = "teaneko", actionLabel = "在聊天栏查看状态")
public final class TeaNekoStatusTutorial implements IFoliaGuide {
    /** @return 插件状态的阅读步骤 */
    @Override
    public List<FoliaGuidePage> pages() {
        return List.of(
                new FoliaGuidePage("查看版本",
                        "左键点「插件状态」，\n或输入 /teaneko。\n\n聊天栏会显示版本号\n和核心就绪提示。\n"
                                + "遇到问题时，记下\n版本和操作步骤，\n方便管理员排查。"));
    }
}
