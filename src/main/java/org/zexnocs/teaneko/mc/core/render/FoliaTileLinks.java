package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 连片基础层的同高邻接索引。只记录显式声明连接的格子，跨区域只比较不可变模型键。
 * 增删时影响范围限于八邻格，同一 Region 内就地刷新，其他区域合并通知后再计算边框。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.6.0
 */
final class FoliaTileLinks implements AutoCloseable {
    private final ConcurrentMap<FoliaViewChunk, Area> chunks = new ConcurrentHashMap<>();
    private final @Nullable FoliaGridBatch grids;
    private final IFoliaDisplayOutput output;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private volatile boolean closed;

    FoliaTileLinks(@Nullable FoliaGridBatch grids, IFoliaDisplayOutput output, FoliaExecutionService execution,
                   ILogger logger) {
        this.grids = grids;
        this.output = output;
        this.execution = execution;
        this.logger = logger;
    }

    /** 生长和动画不会改变邻接关系，直接复用当前基础层。 */
    FoliaDisplayAtlas.Entry update(Block block, FoliaBlockPosition position, FoliaDisplayAtlas.Entry base,
                                   List<FoliaDisplayAtlas.Entry> variants) {
        if (variants.isEmpty()) {
            remove(block, position);
            return base;
        }
        var chunk = FoliaViewChunk.of(position);
        var area = chunks.computeIfAbsent(chunk, ignored -> new Area());
        var old = area.cells.get(position);
        if (old != null && old.variants == variants) {
            return old.selected;
        }
        var cell = new Cell(variants);
        area.cells.put(position, cell);
        cell.selected = select(position, cell);
        if (old == null || !old.matches(cell)) {
            neighbors(block, chunk, position);
        }
        return cell.selected;
    }

    /** 恢复周围仍存在的模型边缘。 */
    void remove(Block block, FoliaBlockPosition position) {
        var chunk = FoliaViewChunk.of(position);
        var area = chunks.get(chunk);
        if (area == null || area.cells.remove(position) == null) {
            return;
        }
        if (area.cells.isEmpty()) {
            chunks.remove(chunk, area);
            area.cancel();
        }
        neighbors(block, chunk, position);
    }

    /** 按模型局部方向选边。框架独立判断四个角，普通边框继续使用单一对角变体。 */
    private FoliaDisplayAtlas.Entry select(FoliaBlockPosition position, Cell cell) {
        var facing = cell.variants.getFirst().image().rotation();
        int x = facing.cos();
        int z = facing.sin();
        int mask = 0;
        if (matches(position, -z, -x, cell)) {
            mask |= FoliaGridModel.NORTH;
        }
        if (matches(position, x, -z, cell)) {
            mask |= FoliaGridModel.EAST;
        }
        if (matches(position, z, x, cell)) {
            mask |= FoliaGridModel.SOUTH;
        }
        if (matches(position, -x, z, cell)) {
            mask |= FoliaGridModel.WEST;
        }
        if (cell.variants.size() == FoliaGridModel.EIGHT_WAY_VARIANTS) {
            if (matches(position, x - z, -x - z, cell)) {
                mask |= FoliaGridModel.NORTH_EAST;
            }
            if (matches(position, x + z, x - z, cell)) {
                mask |= FoliaGridModel.SOUTH_EAST;
            }
            if (matches(position, z - x, x + z, cell)) {
                mask |= FoliaGridModel.SOUTH_WEST;
            }
            if (matches(position, -x - z, z - x, cell)) {
                mask |= FoliaGridModel.NORTH_WEST;
            }
        } else if (mask == 0 && (matches(position, -1, -1, cell) || matches(position, 1, -1, cell)
                || matches(position, -1, 1, cell) || matches(position, 1, 1, cell))) {
            mask = FoliaGridModel.DIAGONAL;
        }
        return cell.variants.get(mask);
    }

    private boolean matches(FoliaBlockPosition origin, int dx, int dz, Cell cell) {
        var position = new FoliaBlockPosition(origin.worldId(), origin.x() + dx, origin.y(), origin.z() + dz);
        var area = chunks.get(FoliaViewChunk.of(position));
        return area != null && cell.matches(area.cells.get(position));
    }

    /** 同区块借用当前回调。卸载时源区块已离开索引，无需读取已卸载的方块。 */
    private void neighbors(@Nullable Block block, FoliaViewChunk source, FoliaBlockPosition origin) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (dx == 0 && dz == 0) {
                    continue;
                }
                var position = new FoliaBlockPosition(origin.worldId(), origin.x() + dx, origin.y(), origin.z() + dz);
                var target = FoliaViewChunk.of(position);
                var area = chunks.get(target);
                if (area == null || !area.cells.containsKey(position)) {
                    continue;
                }
                if (block != null && source.equals(target)) {
                    refresh(block, area, position);
                } else if (block != null && Bukkit.isOwnedByCurrentRegion(block.getWorld(), target.x(), target.z())) {
                    // 同一 Region 持有边界两侧时，赶在本轮批量提交前一起收边，避免先发出临时接缝。
                    execution.visitLoadedBlock(block.getWorld(), position, owned -> refresh(owned, area, position));
                } else {
                    schedule(target, area, position);
                }
            }
        }
    }

    /** 一个目标区块只保留一份跨界任务，任务不捕获任何 Bukkit 活对象。 */
    private void schedule(FoliaViewChunk chunk, Area area, FoliaBlockPosition position) {
        synchronized (area) {
            if (closed || chunks.get(chunk) != area) {
                return;
            }
            area.changed.add(position);
            if (area.pending != null && !area.pending.isDone()) {
                return;
            }
            var stage = execution.runAtBlock(position, block -> {
                Set<FoliaBlockPosition> affected;
                synchronized (area) {
                    if (closed || chunks.get(chunk) != area) {
                        return;
                    }
                    affected = Set.copyOf(area.changed);
                    area.changed.clear();
                    area.pending = null;
                }
                affected.forEach(cell -> refresh(block, area, cell));
            });
            area.pending = stage.toCompletableFuture();
            stage.whenComplete((ignored, failure) -> {
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    logger.warn("方块渲染", "刷新相邻区块边缘失败：" + chunk, TaskFuture.unwrapException(failure));
                }
            });
        }
    }

    /** 迟到通知只重新读取最新格子，不携带会覆盖新实例的旧外观。 */
    private void refresh(Block block, Area area, FoliaBlockPosition position) {
        var cell = area.cells.get(position);
        if (cell == null) {
            return;
        }
        var selected = select(position, cell);
        if (selected == cell.selected) {
            return;
        }
        try {
            if (grids == null) {
                output.put(block, new FoliaDisplayKey(position, FoliaGridSize.ONE, false), selected.image());
            } else {
                var layers = output.layers();
                if (layers != null) {
                    layers.border(position, selected.model());
                }
                grids.border(block, position, selected);
            }
            cell.selected = selected;
        } catch (RuntimeException failure) {
            logger.warn("方块渲染", "更新相邻格边缘失败：" + position, failure);
        }
    }

    /** 仅区块外圈可能影响其他区域。 */
    void unload(FoliaViewChunk chunk) {
        var area = chunks.remove(chunk);
        if (area != null) {
            area.cancel();
            for (var position : area.cells.keySet()) {
                int x = position.x() & 15;
                int z = position.z() & 15;
                if (x == 0 || x == 15 || z == 0 || z == 15) {
                    neighbors(null, chunk, position);
                }
            }
        }
    }

    /** 关闭时撤销待发通知，不触发相邻区块重建。 */
    @Override
    public void close() {
        closed = true;
        chunks.values().forEach(Area::cancel);
        chunks.clear();
    }

    /**
     * 位置与模型表允许其他区域只读查询，待处理边界由目标区块的锁保护。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.6.0
     */
    private static final class Area {
        private final ConcurrentMap<FoliaBlockPosition, Cell> cells = new ConcurrentHashMap<>();
        private final Set<FoliaBlockPosition> changed = new HashSet<>();
        private @Nullable CompletableFuture<Void> pending;

        private synchronized void cancel() {
            if (pending != null) {
                pending.cancel(false);
            }
            changed.clear();
        }
    }

    /**
     * 不同区域只读不可变的变体表，当前选择仅由本区域读写。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.6.0
     */
    private static final class Cell {
        private final List<FoliaDisplayAtlas.Entry> variants;
        private FoliaDisplayAtlas.Entry selected;

        private Cell(List<FoliaDisplayAtlas.Entry> variants) {
            this.variants = variants;
            this.selected = variants.getFirst();
        }

        private boolean matches(@Nullable Cell other) {
            return other != null && variants.getFirst().image().model().equals(other.variants.getFirst().image().model());
        }
    }
}
