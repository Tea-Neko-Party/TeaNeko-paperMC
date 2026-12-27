package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.ILargeMenuPacket;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.stream.IntStream;

/**
 * 一次显示的公开条目和导航。只为当前视口生成按钮，动作始终指向原目录页内格。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class LargeMenuGrid {
    final Component title;
    final int pageSize;
    final @Nullable FoliaMenuButton back;
    final Supplier<Map<Integer, FoliaMenuButton>> fallback;
    private final int count;
    private final IntFunction<FoliaMenuButton> renderer;
    private final @Nullable IntFunction<String> search;
    private final BiConsumer<String, Integer> remember;
    private int @Nullable [] matches;
    private String query = "";
    private int offset;
    private Map<Integer, FoliaMenuButton> visible = Map.of();

    LargeMenuGrid(Component title, int count, int pageSize, @Nullable FoliaMenuButton back,
                  IntFunction<FoliaMenuButton> renderer, @Nullable IntFunction<String> search,
                  Supplier<Map<Integer, FoliaMenuButton>> fallback, String query, int offset,
                  BiConsumer<String, Integer> remember) {
        this.title = title;
        this.count = count;
        this.pageSize = pageSize;
        this.back = back;
        this.renderer = renderer;
        this.search = search;
        this.fallback = fallback;
        this.query = query;
        this.offset = offset;
        this.remember = remember;
    }

    /** 只在已授权的连接确认开窗后恢复上次过滤；原版不会调用索引。 */
    void open() {
        filter(query);
        move(offset);
    }

    boolean searchable() {
        return search != null;
    }

    /** 空条件直接使用完整目录，滚动时复用同一次查询，搜索只在服务器声明的字段内进行。 */
    void filter(String text) {
        query = text;
        String needle = text.strip().toLowerCase(Locale.ROOT);
        matches = search == null || needle.isEmpty() ? null : IntStream.range(0, count)
                .filter(index -> search.apply(index).toLowerCase(Locale.ROOT).contains(needle))
                .toArray();
    }

    /** 清掉离开视口的按钮，只复用上一次视口中仍然可见的原条目。 */
    void move(int requested) {
        int start = requested - requested % ILargeMenuPacket.COLUMNS;
        offset = Math.min(start, ILargeMenuPacket.maxOffset(total()));
        int size = Math.min(ILargeMenuPacket.CAPACITY, total() - offset);
        Map<Integer, FoliaMenuButton> next = new HashMap<>();
        for (int i = 0; i < size; i++) {
            int index = original(i);
            var existing = visible.get(index);
            next.put(index, existing == null ? renderer.apply(index) : existing);
        }
        visible = next;
    }

    void remember() {
        remember.accept(query, offset);
    }

    int total() {
        return matches == null ? count : matches.length;
    }

    String query() {
        return query;
    }

    int offset() {
        return offset;
    }

    int size() {
        return visible.size();
    }

    int slot(int index) {
        return index == -1 ? pageSize + 2 : original(index) % pageSize;
    }

    /** 只有已发布的可见条目和独立返回按钮可供点击，空白位置不产生动作。 */
    @Nullable FoliaMenuButton button(int index) {
        if (index == -1) {
            return back;
        }
        return index >= 0 && index < visible.size() ? visible.get(original(index)) : null;
    }

    private int original(int index) {
        int position = offset + index;
        return matches == null ? position : matches[position];
    }
}
