package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import java.util.List;

/**
 * 由功能模块提供玩家教程。可单独作为阅读入口，也可附在有操作的主菜单入口上。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
@FunctionalInterface
public interface IFoliaGuide {
    /** @return 初始化时按阅读顺序提供的书页，第一章从第一页正文开始 */
    List<FoliaGuidePage> pages();
}
