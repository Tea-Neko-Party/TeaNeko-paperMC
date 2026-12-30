package org.zexnocs.folia.mixin;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * #31 在普通背包之外逐件更新装备，只暂停本票覆盖的副手物品，其他装备仍按原版更新。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
@Mixin(value = EntityEquipment.class, remap = false)
abstract class FoliaPlayerEquipmentMixin {
    /** 在物品更新其自身组件之前检查玩家原票。 */
    @Redirect(method = "tick(Lnet/minecraft/world/entity/Entity;)V", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;inventoryTick("
                    + "Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/Entity;"
                    + "Lnet/minecraft/world/entity/EquipmentSlot;)V"))
    private void teaneko$tickOffhand(ItemStack stack, Level level, Entity entity, EquipmentSlot slot) {
        if (slot != EquipmentSlot.OFFHAND || !(entity instanceof Player player)
                || !FoliaPlayerStorage.holdsOffhand(player)) {
            stack.inventoryTick(level, entity, slot);
        }
    }
}
