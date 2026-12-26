package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import org.zexnocs.teaneko.view.GuideFormat;

/**
 * 教程书的一章。目录跳转和页脚导航由菜单统一生成。
 *
 * @param title 简短的章节标题
 * @param body 手动换行的正文，建议每行十个汉字以内，每页不超过九行
 * @param illustration 同一入口内的稳定插图键，空串使用手册主题图
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
public record FoliaGuidePage(String title, String body, String illustration) {
    /**
     * 沿用手册主题图。
     *
     * @param title 章节标题
     * @param body 章节正文
     */
    public FoliaGuidePage(String title, String body) {
        this(title, body, "");
    }

    /** @throws IllegalArgumentException 章节标题或正文为空，或插图键格式错误 */
    public FoliaGuidePage {
        if (title.isBlank() || body.isBlank()) {
            throw new IllegalArgumentException("教程章节标题与正文不能为空。");
        }
        if (!GuideFormat.ILLUSTRATION.matcher(illustration).matches()) {
            throw new IllegalArgumentException("教程插图键只能包含小写字母、数字、下划线和连字符。");
        }
    }
}
