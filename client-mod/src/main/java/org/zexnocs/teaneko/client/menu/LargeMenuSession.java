package org.zexnocs.teaneko.client.menu;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.ILargeMenuPacket;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Binding;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Browse;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Click;
import org.zexnocs.teaneko.view.ILargeMenuPacket.End;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Frame;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Icon;
import org.zexnocs.teaneko.view.ILargeMenuPacket.Search;

import java.util.ArrayList;
import java.util.List;

import static org.zexnocs.teaneko.view.ILargeMenuPacket.CAPACITY;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.COLUMNS;
import static org.zexnocs.teaneko.view.ILargeMenuPacket.MAX_QUERY;

/**
 * 单个真实箱子的一次增强会话。只在客户端线程拼接帧，等待应答时合并浏览意图，不排队重放点击。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class LargeMenuSession {
    private static final int TIMEOUT_TICKS = 80;
    private final List<Icon> icons = new ArrayList<>(CAPACITY);
    private Binding binding;
    private @Nullable Frame partial;
    private @Nullable Frame frame;
    private int waiting;
    private String query = "";
    private int offset;
    private int debounce;

    LargeMenuSession(Binding binding) {
        this.binding = binding;
    }

    Binding binding() {
        return partial == null ? binding : partial.binding();
    }

    String query() {
        return query;
    }

    int offset() {
        return offset;
    }

    /** @return 本窗口尚在等候的修订是否也已被撤销 */
    boolean endedBy(End end) {
        return binding.capability().equals(end.capability()) && binding.session().equals(end.session())
                && end.revision() >= binding().revision();
    }

    /**
     * 旧连接、旧窗口和重发的已完成帧不能改变画面。同一帧的连续分片须具有相同元数据。
     *
     * @param part 已通过协议边界检查的分片
     * @return 完整的可绘制帧，未收齐或过期时为空
     * @throws IllegalArgumentException 本窗口分片断序或元数据冲突
     */
    @Nullable Frame receive(Frame part) {
        var stamp = part.binding();
        if (!binding.capability().equals(stamp.capability()) || !binding.session().equals(stamp.session())
                || binding.window() != stamp.window() || stamp.revision() < binding().revision()
                || frame != null && stamp.revision() == binding.revision()) {
            return null;
        }
        if (frame == null && stamp.revision() != binding.revision()
                || frame != null && frame.searchable() != part.searchable() || part.start() != icons.size()) {
            throw new IllegalArgumentException("巨型箱子的修订、搜索能力或分片顺序不符。");
        }
        if (partial != null && (!partial.binding().equals(stamp)
                || !partial.title().equals(part.title()) || !partial.query().equals(part.query())
                || partial.searchable() != part.searchable() || partial.back() != part.back()
                || partial.total() != part.total() || partial.offset() != part.offset())) {
            throw new IllegalArgumentException("巨型箱子的同帧分片内容不一致。");
        }
        if (waiting < 0) {
            waiting = 0;
        }
        partial = part;
        icons.addAll(part.icons());
        if (icons.size() < Math.min(CAPACITY, part.total() - part.offset())) {
            return null;
        }
        if (frame == null) {
            query = part.query();
            offset = part.offset();
        }
        binding = stamp;
        frame = new Frame(stamp, part.title(), part.searchable(), part.query(), part.back(),
                part.total(), part.offset(), 0, icons);
        partial = null;
        icons.clear();
        waiting = -1;
        return frame;
    }

    /** @return 等待首帧、后续分片或操作应答是否超时 */
    boolean tick() {
        if (debounce > 0) {
            debounce--;
        }
        return waiting >= 0 && ++waiting >= TIMEOUT_TICKS;
    }

    /** 只接受启用搜索的本页输入，清空与重新输入都从首行开始。 */
    void search(String value) {
        if (frame == null || !frame.searchable() || query.equals(value)
                || value.codePointCount(0, value.length()) > MAX_QUERY
                || value.codePoints().anyMatch(Character::isISOControl)) {
            return;
        }
        query = value;
        offset = 0;
        debounce = value.isEmpty() ? 0 : 3;
    }

    /** 缩放后按实际可见行数重算末屏，不把旧结果的范围应用到新查询。 */
    void scroll(LargeMenuLayout layout, long target) {
        if (frame != null && query.equals(frame.query())) {
            offset = Math.clamp(target, 0, layout.limit(frame.total())) / COLUMNS * COLUMNS;
        }
    }

    /** @return 每刻最多一条请求，未结算前只记住最新输入 */
    @Nullable ILargeMenuPacket next() {
        if (frame == null || waiting >= 0 || debounce > 0) {
            return null;
        }
        if (frame.searchable() && !query.equals(frame.query())) {
            waiting = 0;
            return new Search(binding, query);
        }
        if (offset != frame.offset()) {
            waiting = 0;
            return new Browse(binding, offset);
        }
        return null;
    }

    /** @return 只有与当前意图完全一致的可见帧才允许高亮及点击 */
    boolean ready() {
        return frame != null && waiting < 0 && query.equals(frame.query()) && offset == frame.offset();
    }

    /** @return 经按下、释放及本帧权限检查后的单次浏览动作，绝不转换为原版槽位操作 */
    @Nullable Click click(Binding pressed, int index, boolean right, LargeMenuLayout layout) {
        if (!ready() || !binding.equals(pressed) || frame == null) {
            return null;
        }
        if (index == -1 ? !frame.back() || right : index < 0 || index >= layout.rows() * COLUMNS
                || index >= frame.icons().size() || !frame.icons().get(index).active()) {
            return null;
        }
        waiting = 0;
        return new Click(binding, index, right);
    }
}
