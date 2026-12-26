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
    private int lastBase = -1;
    private int lastDetail = -1;
    private VoxelShape combined = Shapes.empty();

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
        var detail = cell.detail() < 0 ? Shapes.empty() : models.apply(cell.detail());
        var selected = base;
        var vanilla = original.shape();
        // 田面一类薄覆盖层下仍能看见原版方块侧面，保留完整的底座。
        if (!vanilla.isEmpty() && base.bounds().minY >= vanilla.bounds().maxY) {
            selected = Shapes.create(vanilla.bounds().minmax(base.bounds()));
        }
        var detailHit = detail.clip(eye, target, pos);
        if (detailHit != null) {
            selected = detail;
        } else if (!detail.isEmpty() && !vanilla.isEmpty() && detail.bounds().minY < vanilla.bounds().maxY) {
            // 不可见的整格载体会先于内缩模型被击中，合并其中的部件，避免截去盆内植株和机内读数。
            if (lastBase != cell.base() || lastDetail != cell.detail()) {
                combined = Shapes.or(base, detail);
                lastBase = cell.base();
                lastDetail = cell.detail();
            }
            selected = combined;
        }
        var above = pos.above();
        var upper = cell(above);
        if (upper != null && passThrough.test(above)) {
            var rack = models.apply(upper.base());
            var upperHit = rack.clip(eye, target, above);
            if (upperHit != null && (detailHit == null
                    || eye.distanceToSqr(upperHit.getLocation()) < eye.distanceToSqr(detailHit.getLocation()))) {
                selected = rack.move(0, 1, 0);
            }
        }
        return new BlockOutlineRenderState(pos, original.isTranslucent(), original.highContrast(), selected,
                original.collisionShape(), original.occlusionShape(), original.interactionShape());
    }

    /** 只按精确高度和区块内的位置查找，不消费网格的变更队列。 */
    private @Nullable ViewCell cell(BlockPos pos) {
        var row = state.row(new ViewState.Key(pos.getX() >> 4, pos.getY(), pos.getZ() >> 4));
        return row == null ? null : row.cells().get((pos.getZ() & 15) * 16 + (pos.getX() & 15));
    }
}
