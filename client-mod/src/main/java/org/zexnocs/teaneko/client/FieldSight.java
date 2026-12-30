package org.zexnocs.teaneko.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.function.IntFunction;
import java.util.function.Predicate;

/**
 * 一条有限视线上的农业可见层。每根田柱只接收属于自己的视线段，所有层都按原视点的距离比较。
 * 先查真实曲面，矩形选框只在确定归属之后生成。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.1
 * @version MC-1.14.0
 */
final class FieldSight {
    static final String FIELD = "teaneko:crops/breeding_field";
    private static final String RACK = "teaneko:crops/rack_single";

    /**
     * 可见交点及其快照。田面和植株锚定在同一格，架子的几何以正上方一格为原点。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.1
     * @version MC-1.8.1
     */
    record Layer(BlockPos pos, ViewCell cell, @Nullable ViewCell above, int model, Vec3 point) {
        boolean current(ViewState state) {
            return state.cell(pos) == cell && state.cell(pos.above()) == above;
        }

        int height() {
            return model == cell.base() || model == cell.detail() ? 0 : 1;
        }
    }

    private final ViewState state;
    private final IntFunction<VoxelShape> models;
    private final Vec3 eye;
    private final Vec3 end;
    private final Vec3 ray;
    private final Predicate<BlockPos> passThrough;
    private double nearest = Double.POSITIVE_INFINITY;
    private @Nullable Layer selected;

    FieldSight(ViewState state, IntFunction<VoxelShape> models, Vec3 eye, Vec3 end, Predicate<BlockPos> passThrough) {
        this.state = state;
        this.models = models;
        this.eye = eye;
        this.end = end;
        this.ray = end.subtract(eye);
        this.passThrough = passThrough;
    }

    /** 单架和按邻接生成的连架共用稳定形态键，其他上层实物不属于本田。 */
    static boolean isRack(String form) {
        return RACK.equals(form) || form.startsWith(RACK + "/joined_");
    }

    /** 只裁水平边界，不压低植株。先比较田面，同深时保留先命中的层。 */
    void visit(BlockPos pos, ViewCell cell) {
        double x = pos.getX() - eye.x;
        double z = pos.getZ() - eye.z;
        double first = Math.max(0, Math.max(enter(x, ray.x), enter(z, ray.z)));
        double last = Math.min(1, Math.min(-enter(-1 - x, ray.x), -enter(-1 - z, ray.z)));
        if (first >= last) {
            return;
        }
        var from = first == 0 ? eye : eye.lerp(end, first);
        var to = last == 1 ? end : eye.lerp(end, last);
        var above = pos.above();
        var upper = state.cell(above);
        var model = cell.base();
        var hit = models.apply(model).clip(from, to, pos);
        double distance = hit == null ? Double.POSITIVE_INFINITY : eye.distanceToSqr(hit.getLocation());
        if (FIELD.equals(state.model(model).key().form())) {
            if (cell.detail() >= 0 && state.model(cell.detail()).role() == ViewCatalog.Role.NORMAL) {
                var plant = models.apply(cell.detail()).clip(from, to, pos);
                if (plant != null && eye.distanceToSqr(plant.getLocation()) < distance) {
                    hit = plant;
                    distance = eye.distanceToSqr(plant.getLocation());
                    model = cell.detail();
                }
            }
            if (upper != null && isRack(state.model(upper.base()).key().form()) && passThrough.test(above)) {
                var rack = models.apply(upper.base()).clip(from, to, above);
                if (rack != null && eye.distanceToSqr(rack.getLocation()) < distance) {
                    hit = rack;
                    distance = eye.distanceToSqr(rack.getLocation());
                    model = upper.base();
                }
            }
        }
        if (hit != null && distance < nearest) {
            nearest = distance;
            selected = new Layer(pos.immutable(), cell, upper, model, hit.getLocation());
        }
    }

    /** 轴向平行时，只有视点在这一列内才有可用视线段。 */
    private static double enter(double lower, double direction) {
        if (direction == 0) {
            return lower <= 0 && lower >= -1 ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
        }
        return (direction > 0 ? lower : lower + 1) / direction;
    }

    @Nullable Layer selected() {
        return selected;
    }
}
