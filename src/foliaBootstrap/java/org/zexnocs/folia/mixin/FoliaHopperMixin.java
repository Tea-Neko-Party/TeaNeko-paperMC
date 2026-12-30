package org.zexnocs.folia.mixin;

import net.minecraft.core.Direction;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.Hopper;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 在原版漏斗、漏斗矿车和其他容器的转移源扣物之前检查实际两端。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Mixin(value = HopperBlockEntity.class, remap = false)
abstract class FoliaHopperMixin {
    /** 推送在发事件、拆分来源物品之前终止。 */
    @Inject(method = "hopperPush", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private static void teaneko$push(Level level, Container target, Direction side, HopperBlockEntity hopper,
                                     CallbackInfoReturnable<Boolean> callback) {
        if (FoliaContainerGuard.held(hopper) || FoliaContainerGuard.held(target)) {
            callback.setReturnValue(false);
        }
    }

    /** 拉取在读取来源物品和扣除之前终止，覆盖 HopperMinecart 共用的入口。 */
    @Inject(method = "tryTakeInItemFromSlot", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private static void teaneko$pull(Hopper hopper, Container source, int slot, Direction direction, Level level,
                                     CallbackInfoReturnable<Boolean> callback) {
        if (FoliaContainerGuard.held(hopper) || FoliaContainerGuard.held(source)) {
            callback.setReturnValue(false);
        }
    }

    /** 原版其他自动转移路径收到完整余量，不能算作已接受。 */
    @Inject(method = "addItem(Lnet/minecraft/world/Container;Lnet/minecraft/world/Container;"
            + "Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/core/Direction;)Lnet/minecraft/world/item/ItemStack;",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private static void teaneko$both(Container source, Container target, ItemStack stack, Direction side,
                                     CallbackInfoReturnable<ItemStack> callback) {
        if (FoliaContainerGuard.held(source) || FoliaContainerGuard.held(target)) {
            callback.setReturnValue(stack);
        }
    }
}
