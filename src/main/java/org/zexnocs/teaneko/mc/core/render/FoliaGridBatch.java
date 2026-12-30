package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static org.zexnocs.teaneko.mc.core.render.FoliaDisplayAtlas.Entry.codeOf;

/**
 * 同一区块的各高度、各网格共用一次 Region 调度。只提交发生更新的组，卸载和停服撤回待发任务。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
final class FoliaGridBatch implements AutoCloseable {
    private final ConcurrentMap<FoliaViewChunk, Batch> chunks = new ConcurrentHashMap<>();
    private final FoliaGridSize size;
    private final FoliaGridMerge merge;
    private final IFoliaDisplayOutput output;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private volatile boolean closed;

    FoliaGridBatch(FoliaGridSize size, FoliaGridMerge merge, IFoliaDisplayOutput output,
                   FoliaExecutionService execution, ILogger logger) {
        this.merge = merge;
        this.size = size;
        this.output = output;
        this.execution = execution;
        this.logger = logger;
    }

    /** 按区块可整除的宽与深对齐，负坐标也总是落在同一区块。 */
    private FoliaDisplayKey key(FoliaBlockPosition position) {
        int x = position.x() - Math.floorMod(position.x(), size.width());
        int z = position.z() - Math.floorMod(position.z(), size.depth());
        return new FoliaDisplayKey(new FoliaBlockPosition(position.worldId(), x, position.y(), z), size, false);
    }

    /** 只更新基础层边界，不改变上层实例、动画或实物修订。 */
    void border(Block block, FoliaBlockPosition position, FoliaDisplayAtlas.Entry base) {
        var chunk = FoliaViewChunk.of(position);
        var batch = chunks.get(chunk);
        var key = key(position);
        var group = batch == null ? null : batch.groups.get(key);
        if (group == null) {
            return;
        }
        int slot = key.slot(position, false);
        if (!group.slots[slot].equals(FoliaGridModel.EMPTY) && !group.slots[slot].equals(base.code())) {
            group.slots[slot] = base.code();
            enqueue(block, chunk, batch, key, group);
        }
    }

    /** 只合回仍在播放同一修订的上层。期间改变的边框保留最新值。 */
    void finish(Block block, FoliaViewFrame frame, FoliaDisplayAtlas.Entry detail) {
        var position = frame.position();
        var chunk = FoliaViewChunk.of(position);
        var batch = chunks.get(chunk);
        var key = key(position);
        var group = batch == null ? null : batch.groups.get(key);
        if (group == null) {
            return;
        }
        int slot = key.slot(position, false);
        if (group.revisions[slot] == frame.revision() && group.moving[slot]) {
            group.moving[slot] = false;
            group.slots[key.slot(position, true)] = detail.code();
            group.overlays.put(new FoliaDisplayKey(position, FoliaGridSize.ONE, true), null);
            enqueue(block, chunk, batch, key, group);
        }
    }

    /** 只记录本次修订。相同修订仍允许显式恢复意外丢失的展示。 */
    void update(Block block, FoliaBlockPosition position, long revision, FoliaDisplayAtlas.@Nullable Entry base,
                FoliaDisplayAtlas.Upper upper, boolean swing, @Nullable FoliaViewFrame cover) {
        if (closed) {
            return;
        }
        var key = key(position);
        var chunk = FoliaViewChunk.of(position);
        var batch = chunks.computeIfAbsent(chunk, ignored -> new Batch());
        var group = batch.groups.computeIfAbsent(key, ignored -> new Group(size.area()));
        int slot = key.slot(position, false);
        if (group.revisions[slot] > revision) {
            return;
        }
        group.revisions[slot] = revision;
        if (cover != null) {
            batch.covers.add(cover);
        }
        boolean wasEmpty = group.slots[slot].equals(FoliaGridModel.EMPTY);
        if (wasEmpty != (base == null)) {
            group.occupied += wasEmpty ? 1 : -1;
            if (merge != FoliaGridMerge.FIXED) {
                batch.layers.computeIfAbsent(position.y(), ignored -> new FoliaGridLayout())
                        .set(key, slot, wasEmpty);
            }
            if (wasEmpty && size != FoliaGridSize.ONE && batch.groups.size() > 1) {
                var origin = key.origin();
                var belowKey = new FoliaDisplayKey(new FoliaBlockPosition(position.worldId(),
                        origin.x(), origin.y() - 1, origin.z()), size, false);
                var below = batch.groups.get(belowKey);
                var layout = batch.layers.get(position.y() - 1);
                var light = batch.published.get(layout == null ? belowKey : layout.owner(belowKey));
                if (below != null && light != null && Math.floor(light.x()) == position.x()
                        && Math.floor(light.z()) == position.z() && occludes(block)) {
                    // 堆叠后只重选被新放置的实心载体盖住的取光点。下层槽位和动画保持原样。
                    batch.changed.put(belowKey, below);
                }
            }
        }
        var detail = upper.detail();
        group.slots[slot] = codeOf(base);
        group.slots[slot + size.area()] = swing ? FoliaGridModel.EMPTY : codeOf(detail);
        group.slots[slot + 2 * size.area()] = codeOf(upper.extraA());
        group.slots[slot + 3 * size.area()] = codeOf(upper.extraB());
        // 隐藏和恢复上层必须和独立展示在同一回调内提交，避免一格同时出现两株。
        if (swing || group.moving[slot]) {
            var overlay = new FoliaDisplayKey(position, FoliaGridSize.ONE, true);
            group.overlays.put(overlay, swing && detail != null ? detail.image() : null);
            group.moving[slot] = swing;
        }
        enqueue(block, chunk, batch, key, group);
    }

    /** 区块中第一个变化负责预约提交，之后更新只替换对应组。 */
    private void enqueue(Block block, FoliaViewChunk chunk, Batch batch, FoliaDisplayKey key, Group group) {
        batch.changed.put(key, group);
        if (batch.pending != null && !batch.pending.isDone()) {
            return;
        }
        var task = execution.runAtBlockLater(block, 1, current -> flush(current, chunk, batch));
        batch.pending = task.toCompletableFuture();
        if (closed) {
            batch.cancel();
        }
        task.whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.warn("方块渲染", "提交区块展示失败：" + chunk, TaskFuture.unwrapException(failure));
            }
        });
    }

    /** 先摘出本轮改动，实体生成事件中追加的变化属于下一轮，单组失败也不影响其他高度。 */
    private void flush(Block block, FoliaViewChunk chunk, Batch batch) {
        if (closed || chunks.get(chunk) != batch) {
            return;
        }
        batch.pending = null;
        var changes = batch.changed;
        batch.changed = new HashMap<>();
        var covers = List.copyOf(batch.covers);
        batch.covers.clear();
        var retire = new HashSet<FoliaDisplayKey>();
        var draw = new HashSet<FoliaDisplayKey>();
        var removals = new HashSet<FoliaDisplayKey>();
        var updates = new HashMap<FoliaDisplayKey, FoliaDisplayImage>();
        changes.forEach((key, group) -> {
            int y = key.origin().y();
            var layout = batch.layers.get(y);
            if (layout != null) {
                layout.arrange(merge, retire, draw);
                if (layout.empty()) {
                    batch.layers.remove(y);
                }
            }
            if (group.occupied == 0) {
                batch.groups.remove(key);
                retire.add(key);
            } else {
                draw.add(layout == null ? key : layout.owner(key));
            }
            group.overlays.forEach((target, image) -> {
                if (image == null) {
                    removals.add(target);
                } else {
                    updates.put(target, image);
                }
            });
            group.overlays.clear();
        });
        retire.removeAll(draw);
        for (var key : retire) {
            var previous = batch.published.remove(key);
            if (previous != null) {
                removals.add(previous);
            }
        }
        for (var key : draw) {
            try {
                var slots = compose(batch, key);
                var next = anchor(block, key, slots);
                var previous = batch.published.put(key, next);
                if (previous != null && !previous.equals(next)) {
                    removals.add(previous);
                }
                updates.put(next, FoliaDisplayImage.grid(key.size(), slots));
            } catch (RuntimeException failure) {
                logger.warn("方块渲染", "组合展示失败：" + key.origin(), failure);
            }
        }
        try {
            output.commit(block, chunk, removals, updates);
            var glass = output.glass();
            if (glass != null && !closed && chunks.get(chunk) == batch) {
                // 仅本轮成功提交的机身可以遮蔽玻璃。生成实体时重入的替换或拆除由新修订接管。
                for (var frame : covers) {
                    var position = frame.position();
                    var key = key(position);
                    var group = batch.groups.get(key);
                    if (group == null || group.revisions[key.slot(position, false)] != frame.revision()) {
                        continue;
                    }
                    var layout = batch.layers.get(position.y());
                    var published = batch.published.get(layout == null ? key : layout.owner(key));
                    if (published != null && updates.containsKey(published)) {
                        glass.update(position, frame.view().instance());
                    }
                }
            }
        } finally {
            if (batch.groups.isEmpty()) {
                chunks.remove(chunk, batch);
            }
        }
    }

    /** 合并组逐层按新行宽重排，基础组保留完整工作区，拆分时无需还原修订和摆动。 */
    private String[] compose(Batch batch, FoliaDisplayKey key) {
        var target = key.size();
        if (target == size) {
            return batch.groups.get(key).slots;
        }
        var slots = new String[FoliaGridSize.LAYERS * target.area()];
        var origin = key.origin();
        for (int z = 0; z < target.depth(); z += size.depth()) {
            for (int x = 0; x < target.width(); x += size.width()) {
                var corner = new FoliaBlockPosition(origin.worldId(), origin.x() + x, origin.y(), origin.z() + z);
                var source = batch.groups.get(new FoliaDisplayKey(corner, size, false)).slots;
                for (int layer = 0; layer < FoliaGridSize.LAYERS; layer++) {
                    for (int row = 0; row < size.depth(); row++) {
                        int from = size.slot(0, row, layer);
                        int to = target.slot(x, z + row, layer);
                        System.arraycopy(source, from, slots, to, size.width());
                    }
                }
            }
        }
        return slots;
    }

    /**
     * 原版客户端从展示所在方块取光。稀疏组优先在实际部件上方取光，避免空槽内的石柱遮黑整组。
     * 所有候选都在本组上方同一区块，只有中心不可用才继续查询，保留客户端的自然昼夜和局部光照。
     */
    private static FoliaDisplayKey anchor(Block block, FoliaDisplayKey key, String[] slots) {
        var size = key.size();
        if (size == FoliaGridSize.ONE || key.y() >= block.getWorld().getMaxHeight()) {
            return key;
        }
        var world = block.getWorld();
        var origin = key.origin();
        int y = (int) key.y();
        int middleX = size.width() / 2;
        int middleZ = size.depth() / 2;
        if (!slots[size.slot(middleX, middleZ, false)].equals(FoliaGridModel.EMPTY)
                && !occludes(world.getBlockAt(origin.x() + middleX, y, origin.z() + middleZ))) {
            return key;
        }
        float distance = Float.POSITIVE_INFINITY;
        float dx = 0;
        float dz = 0;
        for (int i = 0; i < size.area(); i++) {
            int x = i % size.width();
            int z = i / size.width();
            float ox = x + 0.5f - middleX;
            float oz = z + 0.5f - middleZ;
            float score = ox * ox + oz * oz;
            if (slots[i].equals(FoliaGridModel.EMPTY)) {
                score += size.area();
            }
            if (score < distance && !occludes(world.getBlockAt(origin.x() + x, y, origin.z() + z))) {
                distance = score;
                dx = ox;
                dz = oz;
            }
        }
        return Float.isFinite(distance) ? new FoliaDisplayKey(origin, size, false, dx, dz) : key;
    }

    /** 栅栏门等镂空载体也可能标为遮挡，完整的上表面才会截断从上方进入的光。 */
    private static boolean occludes(Block block) {
        var data = block.getBlockData();
        return data.isOccluding() && data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL);
    }

    void unload(FoliaViewChunk chunk) {
        var batch = chunks.remove(chunk);
        if (batch != null) {
            batch.cancel();
        }
    }

    /** 停止提交新组，避免关闭后迟到的任务重建展示。 */
    @Override
    public void close() {
        closed = true;
        chunks.values().forEach(Batch::cancel);
        chunks.clear();
    }

    /**
     * 区块内单一高度的网格。槽位是可复用工作区，只有提交时复制为不可变图像。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.3.2
     * @version MC-1.14.0
     */
    private static final class Group {
        private final String[] slots;
        private final long[] revisions;
        private final boolean[] moving;
        private final Map<FoliaDisplayKey, @Nullable FoliaDisplayImage> overlays = new HashMap<>();
        private int occupied;

        private Group(int area) {
            slots = new String[area * FoliaGridSize.LAYERS];
            Arrays.fill(slots, FoliaGridModel.EMPTY);
            revisions = new long[area];
            moving = new boolean[area];
        }
    }

    /**
     * 网格和变更只在区块所属 Region 读写，关闭线程只通过任务句柄撤销调度。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.3.2
     * @version MC-1.8.0
     */
    private static final class Batch {
        private final Map<FoliaDisplayKey, Group> groups = new HashMap<>();
        private final Map<FoliaDisplayKey, FoliaDisplayKey> published = new HashMap<>();
        private final Map<Integer, FoliaGridLayout> layers = new HashMap<>();
        private Map<FoliaDisplayKey, Group> changed = new HashMap<>();
        private final List<FoliaViewFrame> covers = new ArrayList<>();
        private volatile @Nullable CompletableFuture<Void> pending;

        private void cancel() {
            var task = pending;
            if (task != null) {
                task.cancel(false);
            }
        }
    }
}
