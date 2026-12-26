package org.zexnocs.teaneko.client;

import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;

import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * 一轮外观订阅的选框。只在客户端提取绘制状态时读取当前格和正上方的穿透部件。
 * 不保存世界、实体或命中结果，连接失效时随外观目录一并释放。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class SelectionOutline {
    private final ViewState state;
    private final IntFunction<VoxelShape> models;
    private int lastUpper = -1;
    private VoxelShape raised = Shapes.empty();

    SelectionOutline(ViewState state, IntFunction<VoxelShape> models) {
        this.state = state;
        this.models = models;
    }

    /**
     * 原版判定实物命中后才在同一条视线内区分田面、植株和架子。独立堆叠的实心机器不参与下层选择。
     *
     * @param original 原版选框，含高对比度及调试形状
     * @param eye 原视线起点
     * @param target 原版方块命中点
     * @param passThrough 上方载体是否允许视线穿过
     * @return 未订阅时原样返回，否则仅替换绘制形状
     */
    public BlockOutlineRenderState select(BlockOutlineRenderState original, Vec3 eye, Vec3 target,
                                          Predicate<BlockPos> passThrough) {
        var pos = original.pos();
        var cell = cell(pos);
        if (cell == null) {
            return original;
        }
        var base = models.apply(cell.base());
        if (base.isEmpty()) {
            return original;
        }
        var vanilla = original.shape();
        boolean overlay = !vanilla.isEmpty() && base.bounds().minY >= vanilla.bounds().maxY;
        var above = pos.above();
        var upper = cell(above);
        var selected = base;
        if (overlay || cell.detail() >= 0 || upper != null) {
            // 整格载体可能先于内缩的盆口命中。只向格内延长，田面下可见的原版土块仍会遮挡。
            var end = overlay ? target : farEdge(eye, target, pos);
            var baseHit = base.clip(eye, end, pos);
            double nearest = baseHit == null ? Double.POSITIVE_INFINITY : eye.distanceToSqr(baseHit.getLocation());
            if (overlay && baseHit == null) {
                selected = vanilla;
            }
            if (cell.detail() >= 0) {
                var detail = models.apply(cell.detail());
                var hit = detail.clip(eye, end, pos);
                if (hit != null && eye.distanceToSqr(hit.getLocation()) < nearest) {
                    nearest = eye.distanceToSqr(hit.getLocation());
                    selected = detail;
                }
            }
            if (upper != null && passThrough.test(above)) {
                var rack = models.apply(upper.base());
                var hit = rack.clip(eye, target, above);
                if (hit != null && eye.distanceToSqr(hit.getLocation()) < nearest) {
                    if (lastUpper != upper.base()) {
                        raised = rack.move(0, 1, 0);
                        lastUpper = upper.base();
                    }
                    selected = raised;
                }
            }
        }
        if (selected == vanilla) {
            return original;
        }
        return new BlockOutlineRenderState(pos, original.isTranslucent(), original.highContrast(), selected,
                original.collisionShape(), original.occlusionShape(), original.interactionShape());
    }

    /** 沿原视线找到离开本格的第一个平面，不能误选伸到相邻格内的部件。 */
    private static Vec3 farEdge(Vec3 eye, Vec3 target, BlockPos pos) {
        var ray = target.subtract(eye);
        double t = Math.min(exit(target.x - pos.getX(), ray.x),
                Math.min(exit(target.y - pos.getY(), ray.y), exit(target.z - pos.getZ(), ray.z)));
        return t > 0 && Double.isFinite(t) ? target.add(ray.scale(t)) : target;
    }

    /** 平行时不限制其他轴的可见区间。 */
    private static double exit(double local, double direction) {
        if (direction == 0) {
            return Double.POSITIVE_INFINITY;
        }
        return ((direction > 0 ? 1 : 0) - local) / direction;
    }

    /** 只按精确高度和区块内的位置查找，不消费网格的变更队列。 */
    private @Nullable ViewCell cell(BlockPos pos) {
        var row = state.row(new ViewState.Key(pos.getX() >> 4, pos.getY(), pos.getZ() >> 4));
        return row == null ? null : row.cells().get((pos.getZ() & 15) * 16 + (pos.getX() & 15));
    }
}
