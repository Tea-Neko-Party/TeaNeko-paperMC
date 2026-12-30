package org.zexnocs.teaneko.mc.core.render;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 单格投影与原版组合同批提交。只有区块所属 Region 能改写暂存层，玩家域只借用已发布的不可变层。
 * 同一高度首次修改时才复制，原版改组、插值或换取光点均不产生单格变更。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
final class FoliaViewLayers {
    private final ConcurrentMap<FoliaViewChunk, Map<Integer, Map<Integer, ViewCell>>> published =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<FoliaViewChunk, Map<Integer, Map<Integer, ViewCell>>> pending =
            new ConcurrentHashMap<>();

    /** 使用本轮目录下标，绝不向客户端下发物品、实物数据或原版组合编号。 */
    void show(FoliaViewFrame frame, int base, int detail, int extraA, int extraB, @Nullable FoliaViewSwing swing) {
        var view = frame.view();
        var position = frame.position();
        var part = view.detail() == null ? view.instance() : view.detail().instance();
        var cell = new ViewCell(view.instance(), frame.revision(), base, detail, part,
                swing == null ? 0 : swing.radians(), swing == null ? 0 : swing.ticks(), extraA, extraB);
        var layer = edit(position);
        int index = index(position);
        var old = layer.get(index);
        if (old == null || old.revision() != cell.revision() || old.base() != base
                || !old.instance().equals(cell.instance()) || !old.part().equals(part)
                || old.detail() != detail || old.extraA() != extraA || old.extraB() != extraB) {
            layer.put(index, cell);
        }
    }

    /** 仅更新邻接变体，保留在同一次区域提交中刚产生的动画。 */
    void border(FoliaBlockPosition position, int base) {
        edit(position).computeIfPresent(index(position), (slot, cell) -> new ViewCell(cell.instance(),
                cell.revision(), base, cell.detail(), cell.part(), cell.radians(), cell.ticks(),
                cell.extraA(), cell.extraB()));
    }

    void remove(FoliaBlockPosition position) {
        edit(position).remove(index(position));
    }

    private static int index(FoliaBlockPosition position) {
        return (position.z() & 15) << 4 | (position.x() & 15);
    }

    private Map<Integer, ViewCell> edit(FoliaBlockPosition position) {
        var chunk = FoliaViewChunk.of(position);
        return pending.computeIfAbsent(chunk, ignored -> new HashMap<>())
                .computeIfAbsent(position.y(), y -> new HashMap<>(snapshot(chunk).getOrDefault(y, Map.of())));
    }

    /** @return 是否发布了需要通知订阅者的新快照 */
    boolean commit(FoliaViewChunk chunk) {
        var changed = pending.remove(chunk);
        if (changed == null) {
            return false;
        }
        var old = snapshot(chunk);
        var next = new HashMap<>(old);
        changed.forEach((y, cells) -> {
            if (cells.isEmpty()) {
                next.remove(y);
            } else if (!cells.equals(old.get(y))) {
                next.put(y, Map.copyOf(cells));
            }
        });
        if (next.equals(old)) {
            return false;
        }
        if (next.isEmpty()) {
            published.remove(chunk);
        } else {
            published.put(chunk, Map.copyOf(next));
        }
        return true;
    }

    Map<Integer, Map<Integer, ViewCell>> snapshot(FoliaViewChunk chunk) {
        return published.getOrDefault(chunk, Map.of());
    }

    boolean unload(FoliaViewChunk chunk) {
        pending.remove(chunk);
        return published.remove(chunk) != null;
    }

    void clear() {
        pending.clear();
        published.clear();
    }
}
