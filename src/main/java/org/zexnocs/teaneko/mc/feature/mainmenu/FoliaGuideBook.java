package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuideCollection;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

/**
 * 启动时把章节编为只读书。原生翻页不创建服务端确认会话，退出阅读也没有待释放的回调。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.6.0
 */
record FoliaGuideBook(Material icon, String summary, Book book) {
    private static final int CHAPTERS_PER_INDEX = 8;
    private static final Component PLAYER_RETURN = Component.text("[教程目录]", NamedTextColor.DARK_GREEN)
            .decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.runCommand("/teanekomc:guide"));
    private static final Component ADMIN_RETURN = Component.text("[管理员菜单]", NamedTextColor.DARK_GREEN)
            .decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.runCommand("/teanekomc:adminmenu"));

    /**
     * 单册沿用入口标题，多册各自编页。页脚只能返回已登记的选书目录，不接受正文传入的指令。
     *
     * @param entry 菜单入口声明
     * @param bean 所属业务组件
     * @param title 已解析的入口标题
     * @param summary 已解析的单册简介
     * @return 已编排的书目，非教程入口返回空表
     * @throws IllegalArgumentException 单册与多册声明冲突，或书目无法展示
     */
    static List<FoliaGuideBook> bind(FoliaMainMenuEntry entry, Object bean, String title, String summary) {
        var back = entry.adminOnly() ? ADMIN_RETURN : PLAYER_RETURN;
        if (bean instanceof IFoliaGuide provider) {
            if (bean instanceof IFoliaGuideCollection) {
                throw new IllegalArgumentException("菜单入口不能同时提供单册和多册教程：" + entry.id());
            }
            return List.of(new FoliaGuideBook(entry.icon(), summary,
                    compile(title, provider.pages(), back)));
        }
        if (!(bean instanceof IFoliaGuideCollection collection)) {
            return List.of();
        }
        var volumes = collection.volumes();
        if (volumes.size() < 2 || volumes.size() > 45) {
            throw new IllegalArgumentException("选书目录须包含 2 至 45 本手册：" + entry.id());
        }
        if (!entry.adminOnly()) {
            if (!entry.id().matches("[a-z0-9_-]+")) {
                throw new IllegalArgumentException("选书目录标识不能用作指令参数：" + entry.id());
            }
            back = Component.text("[选手册]", NamedTextColor.DARK_GREEN).decorate(TextDecoration.UNDERLINED)
                    .clickEvent(ClickEvent.runCommand("/teanekomc:guide " + entry.id()));
        }
        var titles = new HashSet<String>();
        var books = new ArrayList<FoliaGuideBook>();
        for (var volume : volumes) {
            if (!titles.add(volume.title())) {
                throw new IllegalArgumentException("选书目录内的手册重名：" + volume.title());
            }
            books.add(new FoliaGuideBook(volume.icon(), volume.summary(),
                    compile(volume.title(), volume.chapters(), back)));
        }
        return List.copyOf(books);
    }

    /**
     * 多章书先列可点击的分章目录。书本页码从一开始，每章可返回自己所在的目录页。
     *
     * @param title 入口标题
     * @param chapters 功能模块提供的正文
     * @param back 当前手册的返回入口
     * @return 不持有玩家或菜单会话的成书
     * @throws IllegalArgumentException 没有正文或连同目录超过一百页
     */
    private static Book compile(String title, List<FoliaGuidePage> chapters, Component back) {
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
            contents = contents.appendNewline();
            if (indexes > 1) {
                if (index > 0) {
                    contents = contents.append(jump("[上页]", index)).appendSpace();
                }
                if (index + 1 < indexes) {
                    contents = contents.append(jump("[下页]", index + 2)).appendSpace();
                }
            }
            pages.add(contents.append(back));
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
