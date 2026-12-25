package org.zexnocs.folia.mixin;

import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BaseContainerBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 封住原版单箱和桶的打开、取放与清空入口，不让其他路径就地修改原物品。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = BaseContainerBlockEntity.class, remap = false)
abstract class FoliaContainerMixin {
    /** 实际展示菜单之前拒绝打开，已有浏览者的容器不会取得保护票。 */
    @Inject(method = "canOpen", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$menu(CallbackInfoReturnable<Boolean> callback) {
        if (FoliaContainerGuard.held((BaseContainerBlockEntity) (Object) this)) {
            callback.setReturnValue(false);
        }
    }

    /** 未经授权只能取回副本，不能原地分割实际堆。 */
    @Inject(method = "getItem", at = @At("RETURN"), cancellable = true, require = 1, allow = 1)
    private void teaneko$copy(CallbackInfoReturnable<ItemStack> callback) {
        if (FoliaContainerGuard.held((BaseContainerBlockEntity) (Object) this)) {
            callback.setReturnValue(callback.getReturnValue().copy());
        }
    }

    /** 取出失败返回空堆，不能让接收者得到物品。 */
    @Inject(method = {"removeItem", "removeItemNoUpdate"}, at = @At("HEAD"),
            cancellable = true, require = 2, allow = 2)
    private void teaneko$remove(CallbackInfoReturnable<ItemStack> callback) {
        if (FoliaContainerGuard.held((BaseContainerBlockEntity) (Object) this)) {
            callback.setReturnValue(ItemStack.EMPTY);
        }
    }

    /** 交付窗口通过 CraftInventory 的精确槽许可，其他原生写入保持原库存。 */
    @Inject(method = {"setItem", "clearContent"}, at = @At("HEAD"), cancellable = true, require = 2, allow = 2)
    private void teaneko$write(CallbackInfo callback) {
        if (FoliaContainerGuard.held((BaseContainerBlockEntity) (Object) this)) {
            callback.cancel();
        }
    }
}
