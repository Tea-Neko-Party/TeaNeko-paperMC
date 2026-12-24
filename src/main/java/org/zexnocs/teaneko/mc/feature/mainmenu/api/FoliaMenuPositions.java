package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * 玩家目录的一次页面订阅。只在该玩家实体域记住当前页目标的位置，刷新时重新绑定按钮。
 * 手动翻页创建新订阅，页数缩减引起的回退也从新页的排序开始。
 *
 * @param <K> 跨刷新不变的目标标识
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaMenuPositions<K> {
    private final int requested;
    private final Map<K, Integer> positions = new LinkedHashMap<>();
    private final ArrayDeque<Integer> free = new ArrayDeque<>();
    private int displayed;

    /** @param requested 玩家选择的页码，从一开始 */
    public FoliaMenuPositions(int requested) {
        this.requested = requested;
    }

    /**
     * 保留通用分页的成员及导航。先用旧空格，再复用本次撤下的槽，尽量避免在指针下换人。
     *
     * @param directory 非空目录的最新有序快照
     * @param key 每个可见条目的唯一标识
     * @param navigate 手动翻页时重新订阅目录
     * @param <T> 目录条目类型
     * @return 含最新操作和导航的当前页
     */
    public <T> Map<Integer, FoliaMenuButton> page(FoliaPagedMenu<T> directory, Function<T, K> key,
            BiFunction<FoliaMenuClick, Integer, CompletionStage<Void>> navigate) {
        int number = Math.min(requested, directory.pageCount());
        int capacity = directory.pageSize();
        var buttons = directory.page(number, navigate);
        if (number != displayed) {
            displayed = number;
            positions.clear();
            free.clear();
            for (int slot = 0; slot < capacity; slot++) {
                free.addLast(slot);
            }
        }
        int start = (number - 1) * capacity;
        var entries = directory.entries();
        var keys = entries.subList(start, Math.min(start + capacity, entries.size())).stream().map(key).toList();
        var visible = new HashSet<>(keys);
        positions.entrySet().removeIf(entry -> {
            if (visible.contains(entry.getKey())) {
                return false;
            }
            free.addLast(entry.getValue());
            return true;
        });
        var layout = new HashMap<>(buttons);
        layout.keySet().removeIf(slot -> slot < capacity);
        for (int index = 0; index < keys.size(); index++) {
            int slot = positions.computeIfAbsent(keys.get(index), ignored -> free.removeFirst());
            layout.put(slot, buttons.get(index));
        }
        return Map.copyOf(layout);
    }
}
