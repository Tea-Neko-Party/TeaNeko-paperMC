package org.zexnocs.teaneko.mc.feature.mainmenu.api;

/**
 * 教程书的一章。目录跳转和页脚导航由菜单统一生成。
 *
 * @param title 简短的章节标题
 * @param body 手动换行的正文，建议每行十个汉字以内，每页不超过九行
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public record FoliaGuidePage(String title, String body) {
    /** @throws IllegalArgumentException 章节标题或正文为空 */
    public FoliaGuidePage {
        if (title.isBlank() || body.isBlank()) {
            throw new IllegalArgumentException("教程章节标题与正文不能为空。");
        }
    }
}
