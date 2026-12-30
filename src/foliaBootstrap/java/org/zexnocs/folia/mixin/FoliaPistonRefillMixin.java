package org.zexnocs.folia.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonStructureResolver;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.folia.placement.FoliaNativeRemoval;

/**
 * 活塞不会检查每一次写块的返回值。在原生事件放行后、开始破坏或搬运前核对整次运动。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.12.0
 * @version MC-1.13.0
 */
@Mixin(value = PistonBaseBlock.class, remap = false)
abstract class FoliaPistonRefillMixin {
    /** #31 偏移 419 开始遍历待毁列表。双格标记还约束即将掉落或被搬离的源格。 */
    @Inject(method = "moveBlocks", at = @At(value = "INVOKE", target = "Ljava/util/List;size()I", ordinal = 2),
            locals = LocalCapture.CAPTURE_FAILHARD, cancellable = true, require = 1, allow = 1)
    private void teaneko$destinations(Level level, BlockPos base, Direction face, boolean extending,
                                       CallbackInfoReturnable<Boolean> callback, BlockPos head,
                                       PistonStructureResolver structure) {
        if (extending && FoliaNativeRemoval.protectedAt(level, head, null)) {
            callback.setReturnValue(false);
            return;
        }
        for (var source : structure.getToDestroy()) {
            if (FoliaNativeRemoval.protectedAir(level, source)) {
                callback.setReturnValue(false);
                return;
            }
        }
        var direction = extending ? face : face.getOpposite();
        for (var source : structure.getToPush()) {
            if (FoliaNativeRemoval.protectedAir(level, source)
                    || FoliaNativeRemoval.protectedAt(level, source.relative(direction), null)) {
                callback.setReturnValue(false);
                return;
            }
        }
    }
}
