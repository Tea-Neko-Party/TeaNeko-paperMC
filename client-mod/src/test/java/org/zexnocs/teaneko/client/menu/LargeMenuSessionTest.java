package org.zexnocs.teaneko.client.menu;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Binding;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Browse;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Click;
import org.zexnocs.teaneko.view.ILargeMenuPacket.End;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Icon;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Search;
import org.zexnocs.teaneko.view.LargeMenuCodec;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.CAPACITY;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.COLUMNS;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.MAX_QUERY;

/**
 * 按真实协议接收分片，验证待确认期间的滚动、搜索、缩放、过期帧和单次只读操作。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class LargeMenuSessionTest {
    private final UUID connection = UUID.randomUUID();
    private final UUID window = UUID.randomUUID();
    private final LargeMenuSession view = new LargeMenuSession(stamp(1));
    private final LargeMenuLayout compact = LargeMenuLayout.fit(427, 240, true);
    private final LargeMenuLayout expanded = LargeMenuLayout.fit(640, 360, true);

    private Binding stamp(long revision) {
        return new Binding(connection, window, revision, 8);
    }

    private static Frame frame(Binding binding, int total, int offset, String query, boolean search) {
        var icons = IntStream.range(offset, Math.min(total, offset + CAPACITY))
                .mapToObj(i -> new Icon("minecraft:paper", "", 1, "物品" + (i + 1), List.of("查看用途"), i != 0))
                .toList();
        return new Frame(binding, "物品", search, query, true, total, offset, 0, icons);
    }

    private static Frame part(Frame frame, int first, int end) {
        var fragment = new Frame(frame.binding(), frame.title(), frame.searchable(), frame.query(), frame.back(),
                frame.total(), frame.offset(), first, frame.icons().subList(first, end));
        return assertInstanceOf(Frame.class, LargeMenuCodec.decodeServer(LargeMenuCodec.encode(fragment)));
    }

    @Test
    void onlyACompleteMatchingFrameAcceptsOneVisibleAction() {
        var original = frame(stamp(1), 71, 0, "", true);
        assertNull(view.receive(part(original, 0, 54)));
        assertFalse(view.ready());
        assertNull(view.click(stamp(1), 53, false, compact));
        assertNull(view.receive(frame(new Binding(UUID.randomUUID(), window, 1, 8), 1, 0, "", true)));
        assertNull(view.receive(frame(new Binding(connection, UUID.randomUUID(), 1, 8), 1, 0, "", true)));
        assertNull(view.receive(frame(new Binding(connection, window, 1, 9), 1, 0, "", true)));
        assertEquals(original, view.receive(part(original, 54, 71)));
        assertNull(view.click(stamp(1), 0, false, compact));
        assertNull(view.click(stamp(1), 70, false, compact));
        assertNull(view.click(stamp(1), -1, true, compact));
        var click = view.click(stamp(1), 54, true, compact);
        assertEquals(new Click(stamp(1), 54, true), LargeMenuCodec.decodeClient(LargeMenuCodec.encode(click)));
        assertNull(view.click(stamp(1), 54, true, compact));
        assertNull(view.receive(original));
        assertFalse(view.ready());
        view.receive(frame(stamp(2), 71, 0, "", true));
        assertNull(view.click(stamp(1), 54, false, expanded));
        assertNull(view.click(stamp(2), 71, false, expanded));
        assertEquals(new Click(stamp(2), 70, false), view.click(stamp(2), 70, false, expanded));
    }

    @Test
    void dragScrollAndResizeRememberOnlyTheLastRequestedFirstRow() {
        view.receive(frame(stamp(1), 71, 0, "", true));
        view.scroll(compact, COLUMNS);
        assertNull(view.click(stamp(1), 53, false, compact));
        assertEquals(new Browse(stamp(1), 12), view.next());
        view.scroll(expanded, view.offset());
        assertNull(view.next());
        var tail = view.receive(frame(stamp(2), 71, 12, "", true));
        assertEquals("物品71", tail.icons().get(58).name());
        assertFalse(view.ready());
        assertEquals(new Browse(stamp(2), 0), view.next());
        view.receive(frame(stamp(3), 71, 0, "", true));
        assertEquals(new Click(stamp(3), 53, false), view.click(stamp(3), 53, false, expanded));
    }

    @Test
    void chineseIdentifierAndClearingCannotIssueCompetingRequestsOrSelectOldResults() {
        view.receive(frame(stamp(1), 180, 72, "猫尾", true));
        assertEquals("猫尾", view.query());
        assertEquals(72, view.offset());
        view.search("猫尾穗");
        assertNull(view.next());
        assertNull(view.click(stamp(1), 1, false, compact));
        IntStream.range(0, 3).forEach(i -> assertFalse(view.tick()));
        assertEquals(new Search(stamp(1), "猫尾穗"), view.next());
        view.search("teaneko:");
        view.search("teaneko:cat_tail_ear");
        IntStream.range(0, 3).forEach(i -> assertFalse(view.tick()));
        assertNull(view.next());
        view.receive(frame(stamp(2), 0, 0, "猫尾穗", true));
        assertEquals(new Search(stamp(2), "teaneko:cat_tail_ear"), view.next());
        view.search("");
        assertNull(view.next());
        view.receive(frame(stamp(3), 1, 0, "teaneko:cat_tail_ear", true));
        assertEquals(new Search(stamp(3), ""), view.next());
        assertEquals(0, view.offset());
        view.receive(frame(stamp(4), 180, 0, "", true));
        assertTrue(view.ready());
        view.search("麦".repeat(MAX_QUERY + 1));
        view.search("非法\n输入");
        assertEquals("", view.query());
        assertEquals(new Click(stamp(4), -1, false), view.click(stamp(4), -1, false, compact));
    }

    @Test
    void disabledSearchEvenRejectsEmptyRequestsAndStillAllowsScrolling() {
        view.receive(frame(stamp(1), 101, 0, "", false));
        view.search("猫尾穗");
        view.search("");
        IntStream.range(0, 4).forEach(i -> assertFalse(view.tick()));
        assertNull(view.next());
        var layout = LargeMenuLayout.fit(640, 360, false);
        view.scroll(layout, Long.MAX_VALUE);
        assertEquals(new Browse(stamp(1), 24), view.next());
        assertNull(view.next());
        view.receive(frame(stamp(2), 101, 24, "", false));
        assertTrue(view.ready());
    }

    @Test
    void missingFragmentsExpireAndEarlierEndCannotRetireANewerRevision() {
        view.receive(frame(stamp(1), 120, 0, "", true));
        view.scroll(expanded, 24);
        assertNotNull(view.next());
        var second = frame(stamp(2), 120, 24, "", true);
        assertNull(view.receive(part(second, 0, 16)));
        assertFalse(view.endedBy(new End(connection, window, 1)));
        assertFalse(view.endedBy(new End(UUID.randomUUID(), window, 3)));
        assertFalse(view.endedBy(new End(connection, UUID.randomUUID(), 3)));
        assertTrue(view.endedBy(new End(connection, window, 2)));
        assertFalse(view.ready());
        assertNull(view.receive(frame(stamp(1), 120, 0, "", true)));
        assertTrue(IntStream.range(0, 100).anyMatch(i -> view.tick()));
    }

    @Test
    void mismatchedSlicesCannotCreateAMixedResult() {
        var first = frame(stamp(1), 71, 0, "小麦", true);
        assertNull(view.receive(part(first, 0, 45)));
        assertThrows(IllegalArgumentException.class, () -> view.receive(part(first, 46, 71)));
        var altered = frame(stamp(1), 71, 0, "水稻", true);
        assertThrows(IllegalArgumentException.class, () -> view.receive(part(altered, 45, 71)));
        assertFalse(view.ready());
    }
}
