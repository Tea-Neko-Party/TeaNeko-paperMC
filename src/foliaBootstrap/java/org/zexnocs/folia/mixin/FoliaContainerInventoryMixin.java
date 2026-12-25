package org.zexnocs.folia.mixin;

import org.bukkit.craftbukkit.inventory.CraftInventory;
import org.bukkit.inventory.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 在 Bukkit 物品转换前认领真实容器的单槽写入，包含失败槽在内逆序恢复。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = CraftInventory.class, remap = false)
abstract class FoliaContainerInventoryMixin {
    /** 其他库存交给原版照常处理。 */
    @Inject(method = "setItem(ILorg/bukkit/inventory/ItemStack;)V", at = @At("HEAD"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$slot(int slot, ItemStack item, CallbackInfo callback) {
        if (FoliaContainerGuard.setSlot(((CraftInventory) (Object) this).getInventory(), slot, item)) {
            callback.cancel();
        }
    }
}
