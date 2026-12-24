package org.zexnocs.teaneko.core.framework.spatial;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.spatial.KdNode.Bucket;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 适合低维、读多写少场景的并发动态 KD 树。坐标相同且相等的实例只登记一次。
 * 增删沿路径复制不可变节点，并发写入冲突时在新版本上重算，查询不等待写入或重构。
 * 可从持久实例批量建树，也可按批次替换部分数据。调用方负责存档和后台调度。
 *
 * @param <T> 坐标、相等性及散列值稳定的实例类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public final class DynamicKdTree<T extends ISpatialPoint> extends KdTreeView<T> {
    private final AtomicReference<Snapshot<T>> current;
    private final int rebuildLimit;

    /**
     * @param dimensions 空间维数
     * @throws IllegalArgumentException 维数不是正整数
     */
    public DynamicKdTree(int dimensions) {
        this(dimensions, List.of());
    }

    /**
     * 按中位数批量建树，后续增删自动重构失衡子树。
     *
     * @param dimensions 空间维数
     * @param points 初始实例，允许重复
     * @throws IllegalArgumentException 维数或坐标无效
     */
    public DynamicKdTree(int dimensions, Collection<? extends T> points) {
        this(dimensions, points, Integer.MAX_VALUE);
    }

    /**
     * 允许将大子树的维护移出写入线程。调用方应在 {@link #needsRebuild()} 时安排 {@link #rebuild()}。
     * 此阈值只控制日常平衡，过深的路径仍会就地重构以限制递归深度。
     *
     * @param dimensions 空间维数
     * @param points 初始实例，允许重复
     * @param rebuildLimit 允许在增删过程中直接重构的最大坐标节点数，零表示延后常规重构
     * @throws IllegalArgumentException 维数或坐标无效，或重构阈值为负数
     */
    public DynamicKdTree(int dimensions, Collection<? extends T> points, int rebuildLimit) {
        super(dimensions);
        if (rebuildLimit < 0) {
            throw new IllegalArgumentException("同步重构的节点数上限不能为负数。");
        }
        this.rebuildLimit = rebuildLimit;
        current = new AtomicReference<>(new Snapshot<>(dimensions, KdNode.build(group(points))));
    }

    @Override
    @Nullable KdNode<T> root() {
        return current.get().root();
    }

    /** @return 本次读取的固定版本，后续增删和清空不影响此视图 */
    public KdTreeView<T> snapshot() {
        return current.get();
    }

    /**
     * @param point 待登记的实例
     * @return 是否新增了实例
     * @throws IllegalArgumentException 维数不匹配或坐标无效
     */
    public boolean add(T point) {
        return apply(List.of(), List.of(new Bucket<>(coordinates(point), List.of(point))));
    }

    /**
     * @param point 原坐标和相等性均匹配的实例
     * @return 是否移除了实例
     * @throws IllegalArgumentException 维数不匹配或坐标无效
     */
    public boolean remove(T point) {
        return apply(List.of(new Bucket<>(coordinates(point), List.of(point))), List.of());
    }

    /**
     * 在同一版本内先删除再添加。任一集合可为空，重复恢复和重复卸载均不会生成多余实例。
     * 两批数据在写入前完成校验，失败时不发布部分结果。
     *
     * @param removals 需要卸载或替换的旧实例
     * @param additions 需要恢复或新增的实例
     * @return 是否实际执行了至少一次删除或添加
     * @throws IllegalArgumentException 维数不匹配或坐标无效
     */
    public boolean update(Collection<? extends T> removals, Collection<? extends T> additions) {
        return apply(group(removals), group(additions));
    }

    /**
     * 以指定版本为起点批量恢复全部实例。可在后台用旧快照准备新集合，期间有其他写入则放弃发布。
     *
     * @param expected 开始准备数据前取得的本树快照
     * @param points 新版本的全部实例
     * @return 是否成功替换，失败时保留当前版本
     * @throws IllegalArgumentException 维数不匹配或坐标无效
     */
    public boolean replaceIfUnchanged(KdTreeView<T> expected, Collection<? extends T> points) {
        var previous = current.get();
        if (previous != expected) {
            return false;
        }
        var next = new Snapshot<>(dimensions, KdNode.build(group(points)));
        return current.compareAndSet(previous, next);
    }

    /** @return 当前是否有等待重构的失衡子树 */
    public boolean needsRebuild() {
        var root = root();
        return root != null && root.needsRebuild;
    }

    /**
     * 在调用线程重构积压的失衡子树。并发变更会使此次结果失效，调用方可检查新版本是否仍需维护。
     *
     * @return 是否发布了重构后的版本
     */
    public boolean rebuild() {
        var previous = current.get();
        var root = previous.root();
        if (root == null || !root.needsRebuild) {
            return false;
        }
        return current.compareAndSet(previous, new Snapshot<>(dimensions, root.rebuild()));
    }

    /** 清空运行期数据，正在构建的旧版本不能覆盖清空结果。 */
    public void clear() {
        current.set(new Snapshot<>(dimensions, null));
    }

    /** 失败重算只读已捕获的坐标，不再次遍历调用方的集合。空树恢复直接批量建树。 */
    private boolean apply(List<Bucket<T>> removals, List<Bucket<T>> additions) {
        while (true) {
            var previous = current.get();
            var next = previous.root();
            for (var removal : removals) {
                next = KdNode.edit(next, removal, false, 0, rebuildLimit);
            }
            if (next == null && additions.size() > 1) {
                next = KdNode.build(additions);
            } else {
                for (var addition : additions) {
                    next = KdNode.edit(next, addition, true, 0, rebuildLimit);
                }
            }
            if (next == previous.root()) {
                return false;
            }
            if (current.compareAndSet(previous, new Snapshot<>(dimensions, next))) {
                return true;
            }
        }
    }

    /** 按坐标合并同一批中的实例，防止中位数切分时把相同位置拆到不同分支。 */
    private List<Bucket<T>> group(Collection<? extends T> points) {
        var result = new ArrayList<Bucket<T>>(points.size());
        for (var point : points) {
            result.add(new Bucket<>(coordinates(point), List.of(point)));
        }
        result.sort((a, b) -> Arrays.compare(a.position(), b.position()));
        int stored = 0;
        for (int first = 0; first < result.size();) {
            var bucket = result.get(first);
            int end = first + 1;
            while (end < result.size() && Arrays.equals(bucket.position(), result.get(end).position())) {
                end++;
            }
            if (end > first + 1) {
                var values = new LinkedHashSet<T>();
                for (int i = first; i < end; i++) {
                    values.add(result.get(i).values().getFirst());
                }
                bucket = new Bucket<>(bucket.position(), List.copyOf(values));
            }
            result.set(stored++, bucket);
            first = end;
        }
        result.subList(stored, result.size()).clear();
        return result;
    }
}
