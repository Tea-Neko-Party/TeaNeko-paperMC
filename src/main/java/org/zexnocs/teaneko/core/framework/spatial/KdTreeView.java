package org.zexnocs.teaneko.core.framework.spatial;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * 动态树和固定快照共用的无锁查询。每次查询只取一次根，多个查询要求同一版本时使用
 * {@link DynamicKdTree#snapshot()}。边界均包含在内，结果列表不可修改，遍历顺序不作保证。
 *
 * @param <T> 索引中的实例类型
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public abstract class KdTreeView<T extends ISpatialPoint> {
    final int dimensions;

    KdTreeView(int dimensions) {
        if (dimensions <= 0) {
            throw new IllegalArgumentException("空间索引维数必须为正整数。");
        }
        this.dimensions = dimensions;
    }

    abstract @Nullable KdNode<T> root();

    /** @return 当前版本的有效实例数，同坐标的不同实例分别计数 */
    public final int size() {
        var root = root();
        return root == null ? 0 : root.size;
    }

    /**
     * @param target 查询位置，可以是索引内的实例
     * @return 最近的有效实例，等距时任选其一，空树返回空值
     * @throws IllegalArgumentException 查询点维数不匹配或包含非有限坐标
     */
    public final Optional<T> nearest(ISpatialPoint target) {
        var search = new Search<T>(coordinates(target), Double.POSITIVE_INFINITY, true, null);
        search.visit(root());
        return search.hit == null ? Optional.empty() : Optional.of(search.hit.values().getFirst());
    }

    /**
     * 找到第一个满足条件的实例即结束。
     *
     * @param target 球心
     * @param radius 有限的非负半径
     * @return 闭球内是否至少存在一个实例
     * @throws IllegalArgumentException 查询点不合法或半径无效
     */
    public final boolean anyWithin(ISpatialPoint target, double radius) {
        var search = new Search<T>(coordinates(target), radius, false, null);
        return search.visit(root());
    }

    /**
     * @param target 球心
     * @param radius 有限的非负半径
     * @return 闭球内的全部实例
     * @throws IllegalArgumentException 查询点不合法或半径无效
     */
    public final List<T> within(ISpatialPoint target, double radius) {
        var matches = new ArrayList<T>();
        new Search<>(coordinates(target), radius, false, matches).visit(root());
        return List.copyOf(matches);
    }

    /**
     * @param min 各轴下界
     * @param max 各轴上界
     * @return 轴对齐闭包围盒内的全部实例
     * @throws IllegalArgumentException 维数不匹配、边界不是有限数或下界高于上界
     */
    public final List<T> range(double[] min, double[] max) {
        if (min.length != dimensions || max.length != dimensions) {
            throw new IllegalArgumentException("查询边界与索引维数不一致。");
        }
        for (int axis = 0; axis < dimensions; axis++) {
            if (!Double.isFinite(min[axis]) || !Double.isFinite(max[axis]) || min[axis] > max[axis]) {
                throw new IllegalArgumentException("查询边界必须为有限数且下界不能高于上界。");
            }
        }
        var matches = new ArrayList<T>();
        range(root(), min, max, matches);
        return List.copyOf(matches);
    }

    /** @return 可用于批量重建的全体有效实例，调用方负责实例的持久化 */
    public final List<T> points() {
        var root = root();
        if (root == null) {
            return List.of();
        }
        var result = new ArrayList<T>(root.size);
        root.collect(bucket -> bucket.appendTo(result));
        return List.copyOf(result);
    }

    /** 统一正负零的排序，防止相同坐标落入不同分支。 */
    final double[] coordinates(ISpatialPoint point) {
        Objects.requireNonNull(point, "空间点不能为空。");
        if (point.dimensions() != dimensions) {
            throw new IllegalArgumentException("空间点与索引维数不一致。");
        }
        double[] result = new double[dimensions];
        for (int i = 0; i < dimensions; i++) {
            double value = point.coordinate(i);
            if (!Double.isFinite(value)) {
                throw new IllegalArgumentException("空间坐标必须为有限数。");
            }
            result[i] = value == 0 ? 0 : value;
        }
        return result;
    }

    /** 只访问包围盒与查询区域相交的子树。 */
    private static <T extends ISpatialPoint> void range(@Nullable KdNode<T> node, double[] min, double[] max,
                                                        List<T> result) {
        if (node == null) {
            return;
        }
        boolean inside = true;
        double[] position = node.bucket.position();
        for (int i = 0; i < min.length; i++) {
            if (max[i] < node.min[i] || min[i] > node.max[i]) {
                return;
            }
            if (position[i] < min[i] || position[i] > max[i]) {
                inside = false;
            }
        }
        if (inside) {
            node.bucket.appendTo(result);
        }
        range(node.left, min, max, result);
        range(node.right, min, max, result);
    }

    /**
     * 一次查询持有的距离上界。优先遍历包围盒更近的子树，返回后用更新过的上界判断另一侧。
     *
     * @param <T> 索引中的实例类型
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private static final class Search<T extends ISpatialPoint> {
        private final double[] target;
        private final double radius;
        private final boolean nearest;
        private final @Nullable List<T> matches;
        private double limit;
        private KdNode.@Nullable Bucket<T> hit;

        private Search(double[] target, double radius, boolean nearest, @Nullable List<T> matches) {
            if (!nearest && (!Double.isFinite(radius) || radius < 0)) {
                throw new IllegalArgumentException("查询半径必须为有限的非负数。");
            }
            this.target = target;
            this.radius = radius;
            this.nearest = nearest;
            this.matches = matches;
            limit = radius * radius;
            // 例如 sqrt(3) 的平方略小于 3，闭球仍应包含坐标差为 (1, 1, 1) 的点。
            if (radius > 0 && limit < Double.MIN_NORMAL) {
                // 次正规数的平方和可能丢失多个有效位，保留这一整段候选并用实际距离判断。
                limit = Math.nextDown(Double.MIN_NORMAL);
            } else if (!nearest && Math.sqrt(Math.nextUp(limit)) <= radius) {
                limit = Math.nextUp(limit);
            }
        }

        /** @return 已有最终答案，调用方可以停止遍历 */
        private boolean visit(@Nullable KdNode<T> node) {
            if (node == null) {
                return false;
            }
            var bucket = node.bucket;
            if (!bucket.values().isEmpty()) {
                double distance = 0;
                for (int i = 0; i < target.length; i++) {
                    double delta = target[i] - bucket.position()[i];
                    distance += delta * delta;
                }
                if (distance <= limit && accepts(bucket.position(), distance)) {
                    if (matches != null) {
                        bucket.appendTo(matches);
                    } else if (nearest) {
                        hit = bucket;
                        limit = distance < Double.MIN_NORMAL ? Math.nextDown(Double.MIN_NORMAL) : distance;
                        if (distance == 0 && Arrays.equals(target, bucket.position())) {
                            return true;
                        }
                    } else {
                        return true;
                    }
                }
            }
            double left = lowerBound(node.left);
            double right = lowerBound(node.right);
            if (left <= right) {
                return (left <= limit && visit(node.left)) || (right <= limit && visit(node.right));
            }
            return (right <= limit && visit(node.right)) || (left <= limit && visit(node.left));
        }

        /** 平方溢出或下溢时，与公开测距使用相同的逐轴 hypot，避免半径边界的二次舍入。 */
        private boolean accepts(double[] position, double distance) {
            if (Double.isFinite(distance) && limit >= Double.MIN_NORMAL) {
                return true;
            }
            if (radius == 0) {
                return Arrays.equals(target, position);
            }
            if (hit == null) {
                return nearest || norm(position, 1) <= radius;
            }
            // 两个候选的真实距离都可能超过 double 上限，先等比缩小再比较远近。
            double scale = Double.isInfinite(distance) ? 0x1p-32 : 1;
            return norm(position, scale) < norm(hit.position(), scale);
        }

        private double norm(double[] position, double scale) {
            double norm = 0;
            for (int i = 0; i < target.length; i++) {
                norm = Math.hypot(norm, target[i] * scale - position[i] * scale);
            }
            return norm;
        }

        /** 查询点到子树包围盒的最小平方距离。 */
        private double lowerBound(@Nullable KdNode<T> node) {
            if (node == null) {
                return Double.POSITIVE_INFINITY;
            }
            double sum = 0;
            for (int i = 0; i < target.length; i++) {
                double delta = target[i] - Math.clamp(target[i], node.min[i], node.max[i]);
                sum += delta * delta;
            }
            return sum;
        }
    }

    /**
     * 只固定根节点，不复制整棵树。释放最后一份快照后，旧版本独占的路径即可回收。
     *
     * @param <T> 索引中的实例类型
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    static final class Snapshot<T extends ISpatialPoint> extends KdTreeView<T> {
        private final @Nullable KdNode<T> root;

        Snapshot(int dimensions, @Nullable KdNode<T> root) {
            super(dimensions);
            this.root = root;
        }

        @Override
        @Nullable KdNode<T> root() {
            return root;
        }
    }
}
