package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import org.bukkit.Material;

import java.util.List;

/**
 * 向同一个菜单入口提供多本独立手册。各册分别编排章节，阅读权限沿用所属入口。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.4.0
 * @see IFoliaGuide
 */
@FunctionalInterface
public interface IFoliaGuideCollection {
    /** @return 初始化时按陈列顺序提供的手册 */
    List<Volume> volumes();

    /**
     * 一本手册的选书图标、摘要与章节。标题同时用作选书按钮和书名。
     *
     * @param icon 选书图标
     * @param title 书名
     * @param summary 点击前展示的内容摘要
     * @param chapters 依阅读顺序排列的章节
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.4.0
     */
    record Volume(Material icon, String title, String summary, List<FoliaGuidePage> chapters) {
        /** @throws IllegalArgumentException 图标、书名或摘要无法展示 */
        public Volume {
            if (icon.isAir() || !icon.isItem() || title.isBlank() || summary.isBlank()) {
                throw new IllegalArgumentException("手册图标、书名或摘要无效：" + title);
            }
            chapters = List.copyOf(chapters);
        }
    }
}
