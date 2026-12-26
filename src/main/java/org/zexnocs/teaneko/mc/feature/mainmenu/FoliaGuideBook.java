package org.zexnocs.teaneko.mc.feature.mainmenu;

import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaGuidePage;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuide;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.IFoliaGuideCollection;
import org.zexnocs.teaneko.view.GuideFormat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.zexnocs.teaneko.view.GuideFormat.CHAPTERS_PER_INDEX;

/**
 * 启动时把章节编为只读书。可更新的手册在点击时核对正文版本，旧书架按钮也能打开最新内容。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
record FoliaGuideBook(Material icon, String displayTitle, String summary, Supplier<Book> contents) {
    static final int SHELF_CAPACITY = FoliaMenu.sizeForRows(FoliaMenu.DEFAULT_ROWS - 1);
    // 每组正文还要留出一页目录，尾组不足一组时也占一页。
    private static final int MAX_CHAPTERS = 100 * CHAPTERS_PER_INDEX / (CHAPTERS_PER_INDEX + 1);

    /** @return 点击时可读的完整书本，不持有玩家或菜单会话 */
    Book book() {
        return contents.get();
    }

    /**
     * 超过原版页数上限时仅在章节之间分卷。各卷仍用原始册号选取图文主题，后续手册的册号不受影响。
     *
     * @param entry 菜单入口声明
     * @param bean 所属业务组件
     * @param title 已解析的入口标题
     * @param summary 已解析的单册简介
     * @param messages 选书和分卷使用的导航文案
     * @return 已编排的书目，非教程入口返回空表
     * @throws IllegalArgumentException 单册与多册声明冲突，或书目无法展示
     */
    static List<FoliaGuideBook> bind(FoliaMainMenuEntry entry, Object bean, String title, String summary,
                                     FoliaMessages messages) {
        List<IFoliaGuideCollection.Volume> volumes;
        if (bean instanceof IFoliaGuide provider) {
            if (bean instanceof IFoliaGuideCollection) {
                throw new IllegalArgumentException("菜单入口不能同时提供单册和多册教程：" + entry.id());
            }
            volumes = List.of(new IFoliaGuideCollection.Volume(entry.icon(), title, summary, provider.pages()));
        } else if (bean instanceof IFoliaGuideCollection collection) {
            volumes = collection.volumes();
            if (volumes.size() < 2) {
                throw new IllegalArgumentException("选书目录须至少包含两本手册：" + entry.id());
            }
        } else {
            return List.of();
        }
        boolean shelf = !entry.adminOnly()
                && (volumes.size() > 1 || volumes.getFirst().chapters().size() > MAX_CHAPTERS);
        var titles = new HashSet<String>();
        var books = new ArrayList<FoliaGuideBook>();
        int number = 0;
        for (var volume : volumes) {
            number++;
            if (!titles.add(volume.title())) {
                throw new IllegalArgumentException("选书目录内的手册重名：" + volume.title());
            }
            var chapters = volume.chapters();
            if (chapters.isEmpty()) {
                throw new IllegalArgumentException("教程缺少正文：" + volume.title());
            }
            int parts = Math.ceilDiv(chapters.size(), MAX_CHAPTERS);
            for (int part = 0; part < parts; part++) {
                int start = part * MAX_CHAPTERS;
                int end = start + Math.min(MAX_CHAPTERS, chapters.size() - start);
                String name = parts == 1 ? volume.title() : messages.format("menu.teaneko.guide.part",
                        Map.of("title", volume.title(), "part", part + 1, "parts", parts));
                String key;
                String command;
                if (entry.adminOnly()) {
                    key = "menu.teaneko.guide.admin";
                    command = "/teanekomc:adminmenu";
                } else if (shelf) {
                    key = "menu.teaneko.guide.select";
                    command = GuideFormat.shelfCommand(entry.id(), books.size() / SHELF_CAPACITY + 1);
                } else {
                    key = "menu.teaneko.guide.catalog";
                    command = "/teanekomc:guide";
                }
                var back = Component.text(messages.text(key), NamedTextColor.DARK_GREEN)
                        .decorate(TextDecoration.UNDERLINED).clickEvent(ClickEvent.runCommand(command));
                String id = entry.id();
                int index = number;
                var book = compile(id, index, volume.title(), chapters.subList(start, end), back, messages);
                Supplier<Book> contents = () -> book;
                if (bean instanceof IFoliaGuideCollection collection && collection.refreshable()) {
                    var cached = new AtomicReference<>(new Edition(volume, book));
                    contents = () -> {
                        var previous = cached.get();
                        var latest = collection.volumes().get(index - 1);
                        if (previous.volume() == latest) {
                            return previous.book();
                        }
                        if (!latest.title().equals(previous.volume().title())
                                || latest.chapters().size() != previous.volume().chapters().size()) {
                            throw new IllegalStateException("教程热更新不能改变册名或章节数：" + id);
                        }
                        var pages = latest.chapters().subList(start, end);
                        var current = compile(id, index, latest.title(), pages, back, messages);
                        cached.compareAndSet(previous, new Edition(latest, current));
                        return current;
                    };
                }
                books.add(new FoliaGuideBook(volume.icon(), name, volume.summary(), contents));
            }
        }
        return List.copyOf(books);
    }

    /**
     * 一次编排的正文来源和对应分卷，避免不同实体域交错更新时覆盖较新的版本。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Edition(IFoliaGuideCollection.Volume volume, Book book) {
    }

    /**
     * 多章书先列可点击的分章目录。书本页码从一开始，每章可返回自己所在的目录页。
     *
     * @param entry 入口标识
     * @param volume 当前册号
     * @param title 入口标题
     * @param chapters 功能模块提供的正文
     * @param back 当前手册的返回入口
     * @param messages 同一目录快照中的导航文案
     * @return 不持有玩家或菜单会话的成书
     */
    private static Book compile(String entry, int volume, String title, List<FoliaGuidePage> chapters,
                                Component back, FoliaMessages messages) {
        int count = chapters.size();
        int indexes = count == 1 ? 0 : Math.ceilDiv(count, CHAPTERS_PER_INDEX);
        var format = new GuideFormat(entry, volume, indexes);
        var pages = new ArrayList<Component>(indexes + count);
        for (int index = 0; index < indexes; index++) {
            var contents = Component.text(title, NamedTextColor.DARK_RED)
                    .append(Component.text(messages.text("menu.teaneko.guide.index"), NamedTextColor.DARK_GRAY));
            int end = Math.min((index + 1) * CHAPTERS_PER_INDEX, count);
            for (int i = index * CHAPTERS_PER_INDEX; i < end; i++) {
                String label = messages.format("menu.teaneko.guide.chapter",
                        Map.of("number", i + 1, "title", chapters.get(i).title()));
                contents = contents.append(jump(label, indexes + i + 1)).appendNewline();
            }
            contents = contents.appendNewline();
            if (indexes > 1) {
                if (index > 0) {
                    contents = contents.append(jump(messages.text("menu.teaneko.guide.previous"), index)).appendSpace();
                }
                if (index + 1 < indexes) {
                    contents = contents.append(jump(messages.text("menu.teaneko.guide.next"), index + 2)).appendSpace();
                }
            }
            pages.add(contents.append(back).insertion(format.marker(pages.size() + 1)));
        }
        for (int i = 0; i < count; i++) {
            var chapter = chapters.get(i);
            var page = Component.text(chapter.title(), NamedTextColor.DARK_RED).appendNewline().appendNewline()
                    .append(Component.text(chapter.body(), NamedTextColor.BLACK)
                            .insertion(GuideFormat.BODY + chapter.illustration()))
                    .appendNewline().appendNewline();
            if (indexes > 0) {
                page = page.append(jump(messages.text("menu.teaneko.guide.contents"), i / CHAPTERS_PER_INDEX + 1))
                        .appendSpace();
            }
            pages.add(page.append(back).insertion(format.marker(pages.size() + 1)));
        }
        return Book.book(Component.text(title), Component.text(messages.text("menu.teaneko.guide.author")), pages);
    }

    /** 书中跳转只使用客户端页码，不给章节内容附带指令执行权。 */
    private static Component jump(String text, int page) {
        return Component.text(text, NamedTextColor.DARK_BLUE).decorate(TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.changePage(page));
    }
}
