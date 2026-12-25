package org.zexnocs.folia.mixin;

import org.bukkit.craftbukkit.inventory.CraftInventoryPlayer;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 仅改写本次获得授权的原生储物槽，整笔结案后再同步客户端。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = CraftInventoryPlayer.class, remap = false)
abstract class FoliaPlayerCraftInventoryMixin {
    /** 原版在写入一槽后立即发包，必须在写入和发包两者之前接管。 */
    @Inject(method = "setItem(ILorg/bukkit/inventory/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$setSlot(int slot, @Nullable ItemStack item, CallbackInfo callback) {
        var inventory = ((CraftInventoryPlayer) (Object) this).getInventory();
        if (FoliaPlayerStorage.setSlot(inventory.player, slot, item)) {
            callback.cancel();
        }
    }
}
