package org.zexnocs.teaneko.client;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.BitSetDiscreteVoxelShape;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.joml.Intersectiond;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;

/**
 * 只供原版选框绘制的局部曲面。坐标范围用于查询外界，画线与选层均直接读模型，绝不交给碰撞系统。
 * 平移后的选框共享原面和边，保留斜杆、单面板与零厚度叶片。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class OutlineShape extends VoxelShape {
    private static final Comparator<Vec3> ORDER = Comparator.comparingDouble(Vec3::x)
            .thenComparingDouble(Vec3::y).thenComparingDouble(Vec3::z);

    private final List<Face> faces;
    private final List<Edge> edges;
    private final Vec3 offset;
    private final DoubleList x;
    private final DoubleList y;
    private final DoubleList z;

    OutlineShape(List<Face> faces, Collection<Edge> lines) {
        super(BitSetDiscreteVoxelShape.withFilledBounds(1, 1, 1, 0, 0, 0, 1, 1, 1));
        this.faces = faces;
        edges = Edge.merge(lines);
        offset = Vec3.ZERO;
        var first = edges.getFirst();
        var bounds = new AABB(first.from(), first.to());
        for (var edge : edges) {
            bounds = bounds.minmax(new AABB(edge.from(), edge.to()));
        }
        x = DoubleList.of(bounds.minX, bounds.maxX);
        y = DoubleList.of(bounds.minY, bounds.maxY);
        z = DoubleList.of(bounds.minZ, bounds.maxZ);
    }

    private OutlineShape(OutlineShape source, double dx, double dy, double dz) {
        super(source.shape);
        faces = source.faces;
        edges = source.edges;
        offset = source.offset.add(dx, dy, dz);
        x = DoubleList.of(source.x.getDouble(0) + dx, source.x.getDouble(1) + dx);
        y = DoubleList.of(source.y.getDouble(0) + dy, source.y.getDouble(1) + dy);
        z = DoubleList.of(source.z.getDouble(0) + dz, source.z.getDouble(1) + dz);
    }

    /** @return 该轴上全部可见轮廓线的最小及最大坐标 */
    @Override
    public DoubleList getCoords(Direction.Axis axis) {
        return switch (axis) {
            case X -> x;
            case Y -> y;
            case Z -> z;
        };
    }

    /** @return 保留真实绘制线段的平移副本 */
    @Override
    public VoxelShape move(double dx, double dy, double dz) {
        return new OutlineShape(this, dx, dy, dz);
    }

    /** 将已去重的轮廓交给原版线条通道，保持原有深度测试、高对比度和光影处理。 */
    @Override
    public void forAllEdges(Shapes.DoubleLineConsumer consumer) {
        for (var edge : edges) {
            var a = edge.from();
            var b = edge.to();
            consumer.consume(a.x + offset.x, a.y + offset.y, a.z + offset.z,
                    b.x + offset.x, b.y + offset.y, b.z + offset.z);
        }
    }

    /**
     * 在当前视觉层内寻找最近的双面交点，仅用于比较各层距离。
     *
     * @param start 世界坐标视点
     * @param end 视线终点
     * @param pos 本格原点
     * @return 最近的可见表面，穿过空隙时为空
     */
    @Override
    public @Nullable BlockHitResult clip(Vec3 start, Vec3 end, BlockPos pos) {
        var origin = start.subtract(pos.getX() + offset.x, pos.getY() + offset.y, pos.getZ() + offset.z);
        var ray = end.subtract(start);
        double nearest = Double.POSITIVE_INFINITY;
        Face hit = null;
        for (var face : faces) {
            double t = face.intersect(origin, ray);
            if (t >= 0 && t <= 1 && t < nearest) {
                nearest = t;
                hit = face;
            }
        }
        if (hit == null) {
            return null;
        }
        var normal = hit.b.subtract(hit.a).cross(hit.d.subtract(hit.a));
        var direction = Direction.getApproximateNearest(normal);
        return new BlockHitResult(start.lerp(end, nearest),
                normal.dot(ray) > 0 ? direction.getOpposite() : direction, pos, false);
    }

    /**
     * 顶点按面环绕排列的单个可见四边形。按原版对角线分为两个三角形，不推断对面的存在。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Face(Vec3 a, Vec3 b, Vec3 c, Vec3 d) {
        /** 双面绘制的薄片可以从任一侧命中。 */
        private double intersect(Vec3 p, Vec3 v) {
            double first = Intersectiond.intersectRayTriangle(p.x, p.y, p.z, v.x, v.y, v.z,
                    a.x, a.y, a.z, b.x, b.y, b.z, c.x, c.y, c.z, 1e-10);
            return first >= 0 ? first : Intersectiond.intersectRayTriangle(p.x, p.y, p.z, v.x, v.y, v.z,
                    a.x, a.y, a.z, c.x, c.y, c.z, d.x, d.y, d.z, 1e-10);
        }
    }

    /**
     * 同一条线的正反方向共用一个键，避免相邻面和双面叶片叠画。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Edge(Vec3 from, Vec3 to) {
        // 物品旋转和反向插值会产生浮点尾差。只比较线距，不移动端点或填补间隙。
        private static final double TOLERANCE = 1e-6;

        Edge {
            if (ORDER.compare(from, to) > 0) {
                var swap = from;
                from = to;
                to = swap;
            }
        }

        /** 沿 X 轴扫描仍可能重叠的边。同向重叠线只提交一次，端点保留原面精度。 */
        private static List<Edge> merge(Collection<Edge> lines) {
            var sorted = new ArrayList<>(lines);
            sorted.sort(Comparator.comparing(Edge::from, ORDER));
            var result = new ArrayList<Edge>(sorted.size());
            var active = new ArrayList<Edge>();
            for (var line : sorted) {
                for (int i = active.size() - 1; i >= 0; i--) {
                    var previous = active.get(i);
                    if (previous.to.x + TOLERANCE < line.from.x) {
                        result.add(previous);
                        active.remove(i);
                        continue;
                    }
                    var merged = previous.union(line);
                    if (merged != null) {
                        line = merged;
                        active.remove(i);
                    }
                }
                active.add(line);
            }
            result.addAll(active);
            return List.copyOf(result);
        }

        /** 只合并两端都在长线所在直线上的相交区间，避免把交叉支架或相邻细边连成一条线。 */
        private @Nullable Edge union(Edge other) {
            if (Math.max(from.y, to.y) + TOLERANCE < Math.min(other.from.y, other.to.y)
                    || Math.max(other.from.y, other.to.y) + TOLERANCE < Math.min(from.y, to.y)
                    || Math.max(from.z, to.z) + TOLERANCE < Math.min(other.from.z, other.to.z)
                    || Math.max(other.from.z, other.to.z) + TOLERANCE < Math.min(from.z, to.z)) {
                return null;
            }
            boolean longer = from.distanceToSqr(to) >= other.from.distanceToSqr(other.to);
            var axis = longer ? this : other;
            var segment = longer ? other : this;
            var delta = axis.to.subtract(axis.from);
            var a = segment.from.subtract(axis.from);
            var b = segment.to.subtract(axis.from);
            double lengthSquared = delta.lengthSqr();
            double limit = TOLERANCE * TOLERANCE * lengthSquared;
            if (a.cross(delta).lengthSqr() > limit || b.cross(delta).lengthSqr() > limit) {
                return null;
            }
            double start = a.dot(delta);
            double end = b.dot(delta);
            if (Math.max(start, end) <= 0 || Math.min(start, end) >= lengthSquared) {
                return null;
            }
            if (Math.min(start, end) >= 0 && Math.max(start, end) <= lengthSquared) {
                return axis;
            }
            var left = start < 0 ? segment.from : end < 0 ? segment.to : axis.from;
            var right = start > lengthSquared ? segment.from : end > lengthSquared ? segment.to : axis.to;
            return new Edge(left, right);
        }
    }
}
