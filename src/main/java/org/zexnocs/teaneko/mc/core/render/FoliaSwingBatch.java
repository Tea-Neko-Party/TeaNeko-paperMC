package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 同一区块内同时开始且时长相同的摆动共用插值调度。角度、旋转轴原点和修订仍由各部件独立持有。
 * Region 只遍历本次需要播放的部件，关闭时通过任务句柄撤销剩余阶段。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.5.0
 */
final class FoliaSwingBatch implements AutoCloseable {
    private final ConcurrentMap<FoliaViewChunk, Map<Timing, Group>> chunks = new ConcurrentHashMap<>();
    private final ConcurrentMap<FoliaBlockPosition, Group> active = new ConcurrentHashMap<>();
    private final @Nullable FoliaGridBatch grids;
    private final IFoliaDisplayOutput output;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private volatile boolean closed;

    FoliaSwingBatch(@Nullable FoliaGridBatch grids, IFoliaDisplayOutput output, FoliaExecutionService execution,
                    ILogger logger) {
        this.grids = grids;
        this.output = output;
        this.execution = execution;
        this.logger = logger;
    }

    /** 同一修订的重复发布保留动画，其他修订只撤销该格。移除时不传保留的修订。 */
    boolean interrupt(FoliaBlockPosition position, @Nullable FoliaViewFrame current) {
        var group = active.get(position);
        if (group == null) {
            return true;
        }
        if (current != null && group.members.get(position).frame().revision() == current.revision()
                && !group.tasks.getLast().isCompletedExceptionally()) {
            return false;
        }
        active.remove(position);
        group.members.remove(position);
        if (group.members.isEmpty()) {
            removeGroup(FoliaViewChunk.of(position), group);
            group.cancel();
        }
        return true;
    }

    /** 在所属 Region 按实际起始刻合并，禁止迟到的新动画加入已经播放到一半的调度。 */
    void start(Block block, FoliaViewFrame frame, FoliaDisplayAtlas.Entry detail, FoliaViewSwing swing) {
        var position = frame.position();
        var chunk = FoliaViewChunk.of(position);
        var timing = new Timing(Bukkit.getCurrentTick(), swing.ticks());
        var groups = chunks.computeIfAbsent(chunk, ignored -> new ConcurrentHashMap<>());
        var group = groups.computeIfAbsent(timing, Group::new);
        group.members.put(position, new Motion(frame, detail, swing.radians()));
        active.put(position, group);
        if (!group.tasks.isEmpty()) {
            return;
        }
        boolean scheduled = false;
        try {
            // 先隐藏网格内的部件，再播放三段插值。组合模式另等最后一次插值结束后再合回网格。
            int first = grids == null ? 1 : 2;
            int last = grids == null ? 2 : 3;
            for (int step = 0; step <= last; step++) {
                int index = step;
                long delay = first + (long) index * timing.ticks();
                var task = execution.runAtBlockLater(block, delay, current ->
                        play(current, chunk, group, index, index == last));
                var pending = task.toCompletableFuture();
                group.tasks.add(pending);
                task.whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.warn("方块渲染", "区块摆动调度失败：" + chunk, TaskFuture.unwrapException(failure));
                    }
                });
                if (pending.isCompletedExceptionally()) {
                    // 调度器可直接返回失败的阶段。仍在当前 Region 时立即撤销临时部件。
                    return;
                }
            }
            scheduled = true;
        } finally {
            if (closed) {
                group.cancel();
                active.remove(position, group);
                removeGroup(chunk, group);
            } else if (!scheduled) {
                interrupt(position, null);
                if (grids != null) {
                    grids.finish(block, frame, detail);
                }
            }
        }
    }

    /**
     * 同一段插值按区块一次发布，避免每株分别复制区块快照并通知观看者。
     * 已出队的旧组回调仍逐个核对当前部件，归位只写回仍然匹配的修订。
     */
    private void play(Block block, FoliaViewChunk chunk, Group group, int step, boolean last) {
        if (closed) {
            return;
        }
        if (last) {
            removeGroup(chunk, group);
        }
        var updates = new HashMap<FoliaDisplayKey, FoliaDisplayImage>();
        for (var motion : List.copyOf(group.members.values())) {
            var frame = motion.frame();
            var position = frame.position();
            if (active.get(position) != group || group.members.get(position) != motion) {
                continue;
            }
            if (last) {
                active.remove(position);
            }
            try {
                if (last && grids != null) {
                    grids.finish(block, frame, motion.detail());
                    continue;
                }
                float angle = switch (step) {
                    case 0 -> -motion.angle();
                    case 1 -> motion.angle();
                    default -> 0;
                };
                var image = motion.detail().image();
                var key = new FoliaDisplayKey(position, FoliaGridSize.ONE, true);
                updates.put(key, new FoliaDisplayImage(image.model(), image.material(), image.lift(),
                        image.rotation(), angle, group.timing.ticks(), List.of()));
            } catch (RuntimeException failure) {
                logger.warn("方块渲染", "更新部件摆动失败：" + position, failure);
            }
        }
        if (!updates.isEmpty()) {
            output.commit(block, chunk, Set.of(), updates);
        }
    }

    /** 按组身份回收，区块快速重载时保留同一时刻重新创建的调度。 */
    private void removeGroup(FoliaViewChunk chunk, Group group) {
        var groups = chunks.get(chunk);
        if (groups != null && groups.remove(group.timing, group) && groups.isEmpty()) {
            chunks.remove(chunk, groups);
        }
    }

    /** 只遍历当前卸载区块内正在摆动的部件。 */
    void unload(FoliaViewChunk chunk) {
        var groups = chunks.remove(chunk);
        if (groups != null) {
            for (var group : groups.values()) {
                group.members.keySet().forEach(position -> active.remove(position, group));
                group.cancel();
            }
        }
    }

    /** 全局关闭不读取仅能由 Region 修改的成员集合。 */
    @Override
    public void close() {
        closed = true;
        chunks.values().forEach(groups -> groups.values().forEach(Group::cancel));
        chunks.clear();
        active.clear();
    }

    /**
     * 区域内的起始刻与每段插值时长。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.5.0
     */
    private record Timing(int start, int ticks) {
    }

    /**
     * 摆动结束时恢复的静态外观，保留原修订以拒绝过期回调。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.5.0
     */
    private record Motion(FoliaViewFrame frame, FoliaDisplayAtlas.Entry detail, float angle) {
    }

    /**
     * 同步插值的部件集合。最后一个部件退出时才取消共享调度。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.5.0
     */
    private static final class Group {
        private final Timing timing;
        private final Map<FoliaBlockPosition, Motion> members = new HashMap<>();
        private final List<CompletableFuture<Void>> tasks = new CopyOnWriteArrayList<>();

        private Group(Timing timing) {
            this.timing = timing;
        }

        private void cancel() {
            tasks.forEach(task -> task.cancel(false));
        }
    }
}
