package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;

import java.util.ArrayList;
import java.util.List;

/**
 * 启动时把章节编为只读书。原生翻页不创建服务端确认会话，退出阅读也没有待释放的回调。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.0
 */
final class FoliaGuideBook {
    private static final int CHAPTERS_PER_INDEX = 8;
    private static final Component PLAYER_RETURN = Component.text("[教程目录]", NamedTextColor.DARK_GREEN)
            .decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.runCommand("/teanekomc:guide"));
    private static final Component ADMIN_RETURN = Component.text("[管理员菜单]", NamedTextColor.DARK_GREEN)
            .decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.runCommand("/teanekomc:adminmenu"));

    private FoliaGuideBook() {
    }

    /**
     * 多章书先列可点击的分章目录。书本页码从一开始，每章可返回自己所在的目录页。
     *
     * @param title 入口标题
     * @param chapters 功能模块提供的正文
     * @param adminOnly 管理教程返回管理员菜单，公共教程返回选书目录
     * @return 不持有玩家或菜单会话的成书
     * @throws IllegalArgumentException 没有正文或连同目录超过一百页
     */
    static Book compile(String title, List<FoliaGuidePage> chapters, boolean adminOnly) {
        var back = adminOnly ? ADMIN_RETURN : PLAYER_RETURN;
        int count = chapters.size();
        int indexes = count == 1 ? 0 : Math.ceilDiv(count, CHAPTERS_PER_INDEX);
        if (count == 0 || count + indexes > 100) {
            throw new IllegalArgumentException("教程《" + title + "》的总页数必须为 1 至 100 页，含章节目录。");
        }
        var pages = new ArrayList<Component>(indexes + count);
        for (int index = 0; index < indexes; index++) {
            var contents = Component.text(title, NamedTextColor.DARK_RED)
                    .append(Component.text("\n点击章节跳转\n\n", NamedTextColor.DARK_GRAY));
            int end = Math.min((index + 1) * CHAPTERS_PER_INDEX, count);
            for (int i = index * CHAPTERS_PER_INDEX; i < end; i++) {
                contents = contents.append(jump((i + 1) + ". " + chapters.get(i).title(), indexes + i + 1))
                        .appendNewline();
            }
            pages.add(contents.appendNewline().append(back));
        }
        for (int i = 0; i < count; i++) {
            var chapter = chapters.get(i);
            var page = Component.text(chapter.title(), NamedTextColor.DARK_RED).appendNewline().appendNewline()
                    .append(Component.text(chapter.body(), NamedTextColor.BLACK)).appendNewline().appendNewline();
            if (indexes > 0) {
                page = page.append(jump("[章节]", i / CHAPTERS_PER_INDEX + 1)).appendSpace();
            }
            pages.add(page.append(back));
        }
        return Book.book(Component.text(title), Component.text("TeaNeko MC"), pages);
    }

    /** 书中跳转只使用客户端页码，不给章节内容附带指令执行权。 */
    private static Component jump(String text, int page) {
        return Component.text(text, NamedTextColor.DARK_BLUE).decorate(TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.changePage(page));
    }
}
