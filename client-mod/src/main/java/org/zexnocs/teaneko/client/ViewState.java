package org.zexnocs.teaneko.client;

import net.minecraft.core.BlockPos;
import org.joml.Matrix4f;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewChange;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewCatalog.Role;

import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * 一轮连接和资源版本的可见外观。先校验基准、目录与实例，再原子替换单层。
 * 异常增量只请求一次所在区块的纠偏，其余区块仍可更新。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
final class ViewState {
    /**
     * 同一世界的区块与绝对高度，负坐标使用相同的局部索引。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Key(int x, int y, int z) {
    }

    /**
     * 同层上一次成功应用的版本与不可变格子。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.4.0
     * @version MC-1.5.0
     */
    record Row(long sequence, Map<Integer, ViewCell> cells, Map<Integer, Motion> motions) {
    }

    /**
     * 从当前部件底部依次摆向两侧再归位。只保留时间和模型参数，无延时任务或结束回调。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.4.0
     * @version MC-1.8.0
     */
    record Motion(long start, long duration, float radians, float lift, int rotation) {
        float angle(long now) {
            double t = (double) (now - start) / duration;
            if (t <= 0 || t >= 3) {
                return 0;
            }
            return (float) (radians * (t < 1 ? -t : t < 2 ? 2 * t - 3 : 3 - t));
        }

        long end() {
            return start + 3 * duration;
        }

        /** 两条绘制路径围绕同一部件底部摆动，朝向取自目录，光影切换不重播。 */
        void rotate(Matrix4f matrix, float x, float z, float angle) {
            float yaw = rotation * (float) (Math.PI / 2);
            matrix.translate(x, lift, z).rotateY(yaw).rotateZ(angle).rotateY(-yaw).translate(-x, -lift, -z);
        }
    }

    private final ViewCatalog catalog;
    private final Map<Key, Row> rows = new HashMap<>();
    private final Map<Key, BitSet> dirty = new HashMap<>();
    private final Set<Long> repairing = new HashSet<>();
    private long last;

    ViewState(ViewCatalog catalog) {
        this.catalog = catalog;
    }

    /** @return 本轮订阅索引对应的外观，选层、动作和层次校验共用同一版目录 */
    ViewCatalog.Model model(int index) {
        if (index < 0 || index >= catalog.models().size()) {
            throw new IllegalArgumentException("外观序号超出本轮资源目录。");
        }
        return catalog.models().get(index);
    }

    /** 在提交整层前核对绑定。附属件只能与静态装饰中件共用上层实例。 */
    private void validateModels(ViewCell cell) {
        if (model(cell.base()).key().detail()) {
            throw new IllegalArgumentException("不能将上层模型用作外观底座。");
        }
        if (cell.detail() < 0) {
            return;
        }
        var center = model(cell.detail());
        boolean valid = switch (center.role()) {
            case NORMAL -> cell.extraA() < 0 && cell.extraB() < 0;
            case DECORATION -> cell.ticks() == 0
                    && (cell.extraA() < 0 || model(cell.extraA()).role() == Role.EXTRA_A)
                    && (cell.extraB() < 0 || model(cell.extraB()).role() == Role.EXTRA_B);
            case EXTRA_A, EXTRA_B -> false;
        };
        if (!center.key().detail() || !valid) {
            throw new IllegalArgumentException("外观目录的上层角色或动作不匹配。");
        }
    }

    /** 未收到外观或目标区块正在等待纠偏时，保留原版准星。 */
    boolean canPick(BlockPos pos) {
        return !rows.isEmpty() && !repairing.contains(chunk(pos.getX() >> 4, pos.getZ() >> 4));
    }

    /** 选取只接受当前格的有效快照。区块正在等候纠偏时，旧网格不得参与交互。 */
    @Nullable ViewCell cell(BlockPos pos) {
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        var row = rows.get(new Key(x, pos.getY(), z));
        if (row == null || repairing.contains(chunk(x, z))) {
            return null;
        }
        return row.cells().get((pos.getZ() & 15) * 16 + (pos.getX() & 15));
    }

    private static long chunk(int x, int z) {
        return ((long) x << 32) | Integer.toUnsignedLong(z);
    }

    /** @return 是否需要服务端重新发送该区块，不局部套用缺少基准的增量 */
    boolean apply(IViewPacket.Layer layer) {
        long chunk = chunk(layer.x(), layer.z());
        if (layer.sequence() <= last || repairing.contains(chunk)) {
            return false;
        }
        last = layer.sequence();
        var key = new Key(layer.x(), layer.y(), layer.z());
        var previous = rows.get(key);
        if (layer.previous() != 0 && (previous == null || previous.sequence() != layer.previous())) {
            return repairing.add(chunk);
        }
        boolean complete = layer.previous() == 0;
        var cells = complete ? new HashMap<Integer, ViewCell>() : new HashMap<>(previous.cells());
        var motions = complete ? new HashMap<Integer, Motion>() : new HashMap<>(previous.motions());
        long now = System.nanoTime();
        for (var change : layer.changes().entrySet()) {
            var index = change.getKey();
            var old = previous == null ? null : previous.cells().get(index);
            ViewCell next;
            if (change.getValue() instanceof ViewCell full) {
                next = full;
            } else {
                IViewChange update = change.getValue();
                if (old == null || update.detail() >= 0 && old.detail() < 0) {
                    return repairing.add(chunk);
                }
                var part = update.detail() < 0 ? old.instance() : old.part();
                next = new ViewCell(old.instance(), update.revision(), update.base(), update.detail(), part,
                        update.radians(), update.ticks(), update.extraA(), update.extraB());
            }
            if (next.base() < 0) {
                if (old == null || !next.instance().equals(old.instance()) || old.revision() != next.revision()) {
                    return repairing.add(chunk);
                }
                cells.remove(index);
                motions.remove(index);
            } else {
                validateModels(next);
                if (old != null && (old.revision() > next.revision() || old.revision() == next.revision()
                        && (!old.instance().equals(next.instance()) || !old.part().equals(next.part())
                        || old.detail() != next.detail() || old.extraA() != next.extraA()
                        || old.extraB() != next.extraB()))) {
                    return repairing.add(chunk);
                }
                if (old == null || old.revision() != next.revision()) {
                    motions.remove(index);
                    if (next.ticks() > 0) {
                        var model = model(next.detail());
                        motions.put(index, new Motion(now, next.ticks() * 50_000_000L, next.radians(),
                                model.lift(), model.key().rotation()));
                    }
                }
                cells.put(index, next.steady());
            }
        }
        var changed = dirty.computeIfAbsent(key, _ -> new BitSet(256));
        if (complete && previous != null) {
            previous.cells().keySet().forEach(changed::set);
        }
        layer.changes().keySet().forEach(changed::set);
        if (cells.isEmpty()) {
            rows.remove(key);
        } else {
            rows.put(key, new Row(last, Map.copyOf(cells), Map.copyOf(motions)));
        }
        return false;
    }

    /** 迟到的清理包不能撤销重新订阅的同一区块。 */
    void forget(IViewPacket.Forget packet) {
        if (packet.sequence() > last) {
            last = packet.sequence();
            unload(packet.x(), packet.z());
        }
    }

    void unload(int x, int z) {
        repairing.remove(chunk(x, z));
        rows.keySet().removeIf(key -> {
            if (key.x() != x || key.z() != z) {
                return false;
            }
            var changed = dirty.computeIfAbsent(key, _ -> new BitSet(256));
            rows.get(key).cells().keySet().forEach(changed::set);
            return true;
        });
    }

    /** @return 各层自上次提取后变化过的格子。位集交给调用方，具体绘制粒度由渲染器选择。 */
    Map<Key, BitSet> drain() {
        if (dirty.isEmpty()) {
            return Map.of();
        }
        var changes = Map.copyOf(dirty);
        dirty.clear();
        return changes;
    }

    @Nullable Row row(Key key) {
        return rows.get(key);
    }
}
