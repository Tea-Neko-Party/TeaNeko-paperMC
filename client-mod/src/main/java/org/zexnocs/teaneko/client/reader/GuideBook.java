package org.zexnocs.teaneko.client.reader;

import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.PlainTextContents;
import org.zexnocs.teaneko.view.GuideFormat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.zexnocs.teaneko.view.GuideFormat.CHAPTERS_PER_INDEX;

/**
 * 只取服务端实际下发的纯文本与页码。正文没有动作，唯一可提交的命令来自整册一致的白名单页脚。
 *
 * @param format 同册页标
 * @param pages 以原书顺序保存的书页
 * @param back 返回按钮文字
 * @param command 原书返回动作
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record GuideBook(GuideFormat format, List<Page> pages, String back, String command) {
    /**
     * @param source 经过原版过滤的书页
     * @return 可完整展示的教程，遇到普通书、未知格式或损坏的导航时保留原版
     */
    static Optional<GuideBook> read(List<Component> source) {
        if (source.isEmpty() || source.size() > 100) {
            return Optional.empty();
        }
        var identity = Optional.ofNullable(source.getFirst().getStyle().getInsertion()).flatMap(GuideFormat::identify);
        if (identity.isEmpty()) {
            return Optional.empty();
        }
        var format = identity.get();
        int indexes = format.indexes();
        int chapters = source.size() - indexes;
        if (chapters < 1 || indexes != (chapters == 1 ? 0 : Math.ceilDiv(chapters, CHAPTERS_PER_INDEX))) {
            return Optional.empty();
        }
        var first = source.getFirst().getSiblings();
        if (first.isEmpty() || !(first.getLast().getStyle().getClickEvent() instanceof ClickEvent.RunCommand exit)
                || !(first.getLast().getContents() instanceof PlainTextContents label) || label.text().isBlank()
                || !first.getLast().getSiblings().isEmpty()) {
            return Optional.empty();
        }
        String command = exit.command();
        String shelf = GuideFormat.shelfCommand(format.entry(), 1);
        // 选书页只允许追加一个十进制页码。入口取自本册页标，禁止正文或页脚改指其他手册组。
        boolean paged = command.startsWith(shelf + " ")
                && GuideFormat.positiveNumber(command.substring(shelf.length() + 1)).isPresent();
        if (!command.equals("/teanekomc:guide") && !command.equals("/teanekomc:adminmenu")
                && !command.equals(shelf) && !paged) {
            return Optional.empty();
        }
        var pages = new ArrayList<Page>(source.size());
        for (int i = 0; i < source.size(); i++) {
            var page = source.get(i);
            var parts = page.getSiblings();
            if (!format.marker(i + 1).equals(page.getStyle().getInsertion())
                    || !(page.getContents() instanceof PlainTextContents title) || title.text().isBlank()
                    || page.getStyle().getClickEvent() != null || parts.isEmpty()
                    || !first.getLast().equals(parts.getLast())) {
                return Optional.empty();
            }
            var parsed = Page.read(title.text(), parts, i, indexes, source.size());
            if (parsed.isEmpty()) {
                return Optional.empty();
            }
            pages.add(parsed.get());
        }
        return Optional.of(new GuideBook(format, List.copyOf(pages), label.text(), command));
    }

    /**
     * 目录的链接指向各章，正文的链接返回对应目录页。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Page(String title, String body, String illustration, List<Link> links) {
        /** 只接受原书的单层文字，并逐页核对章节到对应目录页的双向跳转。 */
        private static Optional<Page> read(String title, List<Component> parts, int index, int indexes, int total) {
            var links = new ArrayList<Link>();
            String body = "";
            String illustration = "";
            for (int j = 0; j < parts.size() - 1; j++) {
                var part = parts.get(j);
                if (!(part.getContents() instanceof PlainTextContents text) || !part.getSiblings().isEmpty()) {
                    return Optional.empty();
                }
                var event = part.getStyle().getClickEvent();
                String marker = part.getStyle().getInsertion();
                if (marker != null && marker.startsWith(GuideFormat.BODY)) {
                    illustration = marker.substring(GuideFormat.BODY.length());
                    if (!GuideFormat.ILLUSTRATION.matcher(illustration).matches()) {
                        return Optional.empty();
                    }
                    if (index < indexes || !body.isEmpty() || event != null || text.text().isBlank()) {
                        return Optional.empty();
                    }
                    body = text.text();
                } else if (event instanceof ClickEvent.ChangePage jump) {
                    int target = jump.page() - 1;
                    if (target < 0 || target >= total || text.text().isBlank()) {
                        return Optional.empty();
                    }
                    if (index >= indexes || target >= indexes) {
                        links.add(new Link(text.text(), target));
                    }
                } else if (event != null) {
                    return Optional.empty();
                }
            }
            if (index < indexes) {
                int first = indexes + index * CHAPTERS_PER_INDEX;
                if (links.size() != Math.min(CHAPTERS_PER_INDEX, total - first)) {
                    return Optional.empty();
                }
                for (int j = 0; j < links.size(); j++) {
                    if (links.get(j).target() != first + j) {
                        return Optional.empty();
                    }
                }
            } else if (body.isEmpty() || (indexes == 0 ? !links.isEmpty()
                    : links.size() != 1 || links.getFirst().target() != (index - indexes) / CHAPTERS_PER_INDEX)) {
                return Optional.empty();
            }
            return Optional.of(new Page(title, body, illustration, List.copyOf(links)));
        }
    }

    /**
     * 原书跳转文字与从零开始的目标页下标。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Link(String label, int target) {
    }
}
