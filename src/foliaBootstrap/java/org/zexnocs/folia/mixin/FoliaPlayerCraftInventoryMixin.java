package org.zexnocs.folia.mixin;

import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import org.bukkit.craftbukkit.inventory.CraftInventoryPlayer;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 仅改写本次获得授权的原生储物槽，整笔结案后再同步客户端。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Mixin(value = CraftInventoryPlayer.class, remap = false)
abstract class FoliaPlayerCraftInventoryMixin {
    /** 原版在写入一槽后立即发包，必须在写入和发包两者之前接管。 */
    @Inject(method = "setItem(ILorg/bukkit/inventory/ItemStack;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$setSlot(int slot, org.bukkit.inventory.@Nullable ItemStack item, CallbackInfo callback) {
        var inventory = ((CraftInventoryPlayer) (Object) this).getInventory();
        if (FoliaPlayerStorage.setSlot(inventory.player, slot, item)) {
            callback.cancel();
        }
    }

    /** #31 两个装备入口绕开按序号写槽的许可。副手被占用期间只允许上面的原票路径提交和回滚。 */
    @Redirect(method = {"setItemInOffHand(Lorg/bukkit/inventory/ItemStack;)V",
            "setItem(Lorg/bukkit/inventory/EquipmentSlot;Lorg/bukkit/inventory/ItemStack;)V"},
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/EntityEquipment;set("
                    + "Lnet/minecraft/world/entity/EquipmentSlot;Lnet/minecraft/world/item/ItemStack;)"
                    + "Lnet/minecraft/world/item/ItemStack;"), require = 2, allow = 2)
    private ItemStack teaneko$equipment(EntityEquipment equipment, EquipmentSlot slot, ItemStack stack) {
        if (slot == EquipmentSlot.OFFHAND
                && FoliaPlayerStorage.holdsOffhand(((CraftInventoryPlayer) (Object) this).getInventory().player)) {
            throw new IllegalStateException("玩家副手正在保存，不能写入其他物品");
        }
        return equipment.set(slot, stack);
    }
}
