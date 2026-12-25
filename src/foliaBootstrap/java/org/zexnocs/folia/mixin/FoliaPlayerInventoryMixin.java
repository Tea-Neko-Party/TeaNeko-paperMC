package org.zexnocs.folia.mixin;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 在原生背包入口拒绝交付期间的直接写入和原地增减，覆盖自动拾取、命令清空和跨菜单返还。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = Inventory.class, remap = false)
abstract class FoliaPlayerInventoryMixin {
    /** #31 主手装备经此读取，原生 Inventory.save 和工坊验槽则直接读储物槽，不受影响。 */
    @Inject(method = "getSelectedItem", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$hand(CallbackInfoReturnable<ItemStack> callback) {
        if (FoliaPlayerStorage.unpublishedHand(((Inventory) (Object) this).player)) {
            callback.setReturnValue(ItemStack.EMPTY);
        }
    }

    /** 不允许在原生物品 tick 时消耗或修改正在核验的组件。 */
    @Inject(method = {"tick()V", "clearContent()V", "dropAll()V", "setSelectedSlot(I)V", "pickSlot(II)V",
            "addAndPickItem(Lnet/minecraft/world/item/ItemStack;I)V", "setItem(ILnet/minecraft/world/item/ItemStack;)V",
            "replaceWith(Lnet/minecraft/world/entity/player/Inventory;)V", "removeItem(Lnet/minecraft/world/item/ItemStack;)V",
            "placeItemBackInInventory(Lnet/minecraft/world/item/ItemStack;ZLnet/minecraft/util/Prediction;)V"},
            at = @At("HEAD"), cancellable = true, require = 10, allow = 10)
    private void teaneko$block(CallbackInfo callback) {
        if (FoliaPlayerStorage.held(((Inventory) (Object) this).player)) {
            callback.cancel();
        }
    }

    /** 返回空堆，调用方没有取得任何可转出的物品。 */
    @Inject(method = {"removeItem(II)Lnet/minecraft/world/item/ItemStack;", "removeItemNoUpdate",
            "removeFromSelected", "setSelectedItem"}, at = @At("HEAD"), cancellable = true, require = 4, allow = 4)
    private void teaneko$remove(CallbackInfoReturnable<ItemStack> callback) {
        if (FoliaPlayerStorage.held(((Inventory) (Object) this).player)) {
            callback.setReturnValue(ItemStack.EMPTY);
        }
    }

    /** 清除指令和容量试算均应在触碰已有物品之前报告零。 */
    @Inject(method = {"clearOrCountMatchingItems", "canHold"}, at = @At("HEAD"),
            cancellable = true, require = 2, allow = 2)
    private void teaneko$count(CallbackInfoReturnable<Integer> callback) {
        if (FoliaPlayerStorage.held(((Inventory) (Object) this).player)) {
            callback.setReturnValue(0);
        }
    }

    /** 不合并现有堆，也不扣调用方的物品。 */
    @Inject(method = "add(ILnet/minecraft/world/item/ItemStack;)Z",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$add(CallbackInfoReturnable<Boolean> callback) {
        if (FoliaPlayerStorage.held(((Inventory) (Object) this).player)) {
            callback.setReturnValue(false);
        }
    }
}
