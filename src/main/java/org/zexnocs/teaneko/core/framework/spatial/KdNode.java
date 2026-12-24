package org.zexnocs.teaneko.core.framework.spatial;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.function.Consumer;

/**
 * 一个坐标占一个节点。同坐标的不同实例共享划分位置和包围盒，删除最后一个实例时可保留空的划分点。
 * 节点发布后不再修改，数组只在包内构造和读取，未变动的子树可以被多个查询快照共享。
 *
 * @param <T> 索引中的实例类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
final class KdNode<T extends ISpatialPoint> {
    // 按 3/4 比例逐层缩小，int 范围的平衡树最多 75 层。
    private static final int MAX_HEIGHT = 75;

    final Bucket<T> bucket;
    final @Nullable KdNode<T> left;
    final @Nullable KdNode<T> right;
    final double[] min;
    final double[] max;
    final int size;
    final boolean needsRebuild;

    private final int axis;
    private final int nodes;
    private final int deleted;
    private final int height;
    private final boolean unbalanced;

    /** 按坐标数判断结构失衡，按实际实例数回答查询。同一位置的实例数不影响树高。 */
    private KdNode(Bucket<T> bucket, int axis, @Nullable KdNode<T> left, @Nullable KdNode<T> right) {
        this.bucket = bucket;
        this.axis = axis;
        this.left = left;
        this.right = right;
        int leftCount = left == null ? 0 : left.nodes;
        int rightCount = right == null ? 0 : right.nodes;
        nodes = leftCount + rightCount + 1;
        height = 1 + Math.max(left == null ? 0 : left.height, right == null ? 0 : right.height);
        size = bucket.values.size() + (left == null ? 0 : left.size) + (right == null ? 0 : right.size);
        deleted = (bucket.values.isEmpty() ? 1 : 0)
                + (left == null ? 0 : left.deleted) + (right == null ? 0 : right.deleted);
        unbalanced = 4L * Math.max(leftCount, rightCount) > 3L * nodes || 10L * deleted > 3L * nodes;
        needsRebuild = unbalanced || left != null && left.needsRebuild || right != null && right.needsRebuild;

        if (left == null && right == null) {
            min = bucket.position;
            max = bucket.position;
        } else {
            min = bucket.position.clone();
            max = bucket.position.clone();
            // 空划分点只会扩大包围盒，重构时再将其移除。
            if (left != null) {
                include(left);
            }
            if (right != null) {
                include(right);
            }
        }
    }

    private void include(KdNode<T> child) {
        for (int i = 0; i < min.length; i++) {
            min[i] = Math.min(min[i], child.min[i]);
            max[i] = Math.max(max[i], child.max[i]);
        }
    }

    /**
     * 按跨度最大的轴取中位数。调用方交出已合并相同坐标的工作列表，允许在原区间内重新排列。
     */
    static <T extends ISpatialPoint> @Nullable KdNode<T> build(List<Bucket<T>> buckets) {
        int count = buckets.size();
        if (count == 0) {
            return null;
        }
        if (count == 1) {
            return new KdNode<>(buckets.getFirst(), 0, null, null);
        }
        double[] first = buckets.getFirst().position;
        int widest = 0;
        double span = -1;
        for (int i = 0; i < first.length; i++) {
            double low = first[i];
            double high = low;
            for (int j = 1; j < count; j++) {
                double value = buckets.get(j).position[i];
                low = Math.min(low, value);
                high = Math.max(high, value);
            }
            if (high - low > span) {
                widest = i;
                span = high - low;
            }
        }
        int middle = count / 2;
        selectMedian(buckets, widest, middle);
        return new KdNode<>(buckets.get(middle), widest, build(buckets.subList(0, middle)),
                build(buckets.subList(middle + 1, count)));
    }

    /** 只排定中位数，避免逐层完整排序。连续遇到偏斜划分时，改用排序处理剩余区间。 */
    private static <T extends ISpatialPoint> void selectMedian(List<Bucket<T>> buckets, int axis, int middle) {
        int low = 0;
        int high = buckets.size() - 1;
        long budget = 4L * buckets.size();
        while (low < high) {
            budget -= high - low + 1;
            if (budget < 0) {
                buckets.subList(low, high + 1).sort((a, b) -> a.compare(b, axis));
                return;
            }
            int pivotIndex = (low + high) >>> 1;
            var pivot = buckets.get(pivotIndex);
            Collections.swap(buckets, pivotIndex, high);
            int split = low;
            for (int i = low; i < high; i++) {
                if (buckets.get(i).compare(pivot, axis) < 0) {
                    if (split != i) {
                        Collections.swap(buckets, split, i);
                    }
                    split++;
                }
            }
            Collections.swap(buckets, split, high);
            if (split == middle) {
                return;
            }
            if (split < middle) {
                low = split + 1;
            } else {
                high = split - 1;
            }
        }
    }

    /**
     * 只复制从根到被改动坐标的路径。未命中删除或重复添加直接返回原节点。
     * 延后大子树重构时仍限制递归深度，避免连续有序插入在后台任务开始前耗尽栈。
     */
    static <T extends ISpatialPoint> @Nullable KdNode<T> edit(@Nullable KdNode<T> node, Bucket<T> change,
                                                              boolean add, int nextAxis, int rebuildLimit) {
        if (node == null) {
            return add ? new KdNode<>(change, nextAxis, null, null) : null;
        }
        var bucket = node.bucket;
        var left = node.left;
        var right = node.right;
        int order = change.compare(bucket, node.axis);
        int childAxis = (node.axis + 1) % change.position.length;
        if (order < 0) {
            left = edit(left, change, add, childAxis, rebuildLimit);
        } else if (order > 0) {
            right = edit(right, change, add, childAxis, rebuildLimit);
        } else {
            var values = new LinkedHashSet<>(bucket.values);
            for (var point : change.values) {
                if (add) {
                    values.add(point);
                } else {
                    values.remove(point);
                }
            }
            if (values.size() == bucket.values.size()) {
                return node;
            }
            bucket = new Bucket<>(bucket.position, List.copyOf(values));
        }
        if (bucket == node.bucket && left == node.left && right == node.right) {
            return node;
        }
        if (bucket.values.isEmpty() && (left == null || right == null)) {
            return left == null ? right : left;
        }
        var result = new KdNode<>(bucket, node.axis, left, right);
        if (result.height > MAX_HEIGHT || result.unbalanced && result.nodes <= rebuildLimit) {
            return result.rebuild();
        }
        return result;
    }

    /** 从最上层失衡节点重建，未受影响的分支继续共享原来的节点。 */
    @Nullable KdNode<T> rebuild() {
        if (unbalanced || height > MAX_HEIGHT) {
            var buckets = new ArrayList<Bucket<T>>(nodes - deleted);
            collect(buckets::add);
            return build(buckets);
        }
        if (!needsRebuild) {
            return this;
        }
        var repaired = new KdNode<>(bucket, axis, left == null ? null : left.rebuild(),
                right == null ? null : right.rebuild());
        // 清除子树中的空划分点后，另一侧占比可能首次超过阈值，本轮一并修正。
        return repaired.unbalanced ? repaired.rebuild() : repaired;
    }

    /** 按坐标组遍历有效实例，导出或重构时无需再次读取坐标和包围盒。 */
    void collect(Consumer<Bucket<T>> output) {
        if (!bucket.values.isEmpty()) {
            output.accept(bucket);
        }
        if (left != null) {
            left.collect(output);
        }
        if (right != null) {
            right.collect(output);
        }
    }

    /**
     * 同坐标实例按加入顺序保存。划分轴相等时按全部坐标比较，使建树和后续增删走相同的分支。
     *
     * @param <T> 索引中的实例类型
     * @param position 由索引持有的坐标副本
     * @param values 该位置的有效实例
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    record Bucket<T extends ISpatialPoint>(double[] position, List<T> values) {
        int compare(Bucket<T> other, int axis) {
            int order = Double.compare(position[axis], other.position[axis]);
            return order == 0 ? Arrays.compare(position, other.position) : order;
        }

        /** 最常见的单实例坐标直接加入结果，避免每个位置都为 addAll 创建临时数组。 */
        void appendTo(List<T> output) {
            if (values.size() == 1) {
                output.add(values.getFirst());
            } else if (!values.isEmpty()) {
                output.addAll(values);
            }
        }
    }
}
