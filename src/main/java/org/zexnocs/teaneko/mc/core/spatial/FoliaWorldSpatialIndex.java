package org.zexnocs.teaneko.mc.core.spatial;

import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.framework.spatial.DynamicKdTree;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 单个世界的一棵树。区块成员表只由各自的 Region 读写，跨区查询只读树发布的不可变根。
 * 后台维护不接触成员表或世界，版本冲突时由树放弃过期结果。
 *
 * @param <T> 条目值类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
final class FoliaWorldSpatialIndex<T> implements AutoCloseable {
    // 日常维护最多同步重建一个区块水平截面大小的子树。
    private static final int LOCAL_REBUILD_LIMIT = 16 * 16;
    private final DynamicKdTree<FoliaSpatialEntry<T>> tree =
            new DynamicKdTree<>(3, List.of(), LOCAL_REBUILD_LIMIT);
    private final ConcurrentMap<Long, Set<FoliaSpatialEntry<T>>> chunks = new ConcurrentHashMap<>();
    private final AtomicBoolean maintaining = new AtomicBoolean();
    private final StageScope maintenance = new StageScope();
    private final UUID worldId;
    private final FoliaExecutionService execution;
    private final ILogger logger;

    FoliaWorldSpatialIndex(UUID worldId, FoliaExecutionService execution, ILogger logger) {
        this.worldId = worldId;
        this.execution = execution;
        this.logger = logger;
    }

    FoliaSpatialSnapshot<T> snapshot() {
        return new FoliaSpatialSnapshot<>(worldId, tree.snapshot());
    }

    boolean hasEntries(long chunk) {
        return chunks.containsKey(chunk);
    }

    /**
     * 所属 Region 一次性替换区块视图。非空的工作集合由本世界接管，后续差量直接修改该集合。
     * 重复加载无需发布新版本，卸载只移除该区块已知的条目。
     */
    void replace(long chunk, Set<FoliaSpatialEntry<T>> next) {
        var previous = chunks.getOrDefault(chunk, Set.of());
        if (previous.equals(next) || maintenance.isClosed()) {
            return;
        }
        if (previous.isEmpty() || next.isEmpty()) {
            tree.update(previous, next);
        } else {
            var removals = new HashSet<>(previous);
            removals.removeAll(next);
            var additions = new HashSet<>(next);
            additions.removeAll(previous);
            tree.update(removals, additions);
        }
        if (next.isEmpty()) {
            chunks.remove(chunk);
        } else {
            chunks.put(chunk, next);
        }
        maintain();
    }

    /** 所属 Region 对已恢复的区块提交差量，单点增删不遍历同区块的其他条目。 */
    void update(long chunk, Collection<FoliaSpatialEntry<T>> removals, Collection<FoliaSpatialEntry<T>> additions) {
        var members = chunks.get(chunk);
        if (members == null || maintenance.isClosed() || !tree.update(removals, additions)) {
            return;
        }
        for (var entry : removals) {
            members.remove(entry);
        }
        members.addAll(additions);
        if (members.isEmpty()) {
            chunks.remove(chunk);
        }
        maintain();
    }

    /** 每个世界最多排队一次。维护时若发生并发写入，释放调度权后复查最新根，避免遗漏最后一次变更。 */
    private void maintain() {
        if (!tree.needsRebuild() || maintenance.isClosed() || !maintaining.compareAndSet(false, true)) {
            return;
        }
        try {
            maintenance.track(execution.runAsync(tree::rebuild)).whenComplete((ignored, failure) -> {
                maintaining.set(false);
                if (maintenance.isClosed()) {
                    return;
                }
                if (failure != null) {
                    logger.warn("空间索引", "异步重建世界空间索引失败：" + worldId, failure);
                } else {
                    maintain();
                }
            });
        } catch (RuntimeException failure) {
            maintaining.set(false);
            if (!maintenance.isClosed()) {
                logger.warn("空间索引", "提交世界空间索引维护任务失败：" + worldId, failure);
            }
        }
    }

    /** 撤销本世界的维护任务。外部已取得的旧快照继续有效。 */
    @Override
    public void close() {
        maintenance.close();
        tree.clear();
        chunks.clear();
    }
}
