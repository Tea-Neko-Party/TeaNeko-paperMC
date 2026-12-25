package org.zexnocs.folia.mixin;

import net.minecraft.server.commands.EnchantCommand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 在附魔命令的实体回调触碰主手前返回，避免直接修改原堆组件。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = EnchantCommand.class, remap = false)
abstract class FoliaPlayerEnchantMixin {
    /** 主手由指令原地修改。返回空堆让原版自行完成多目标命令计数和失败回执。 */
    @Redirect(method = "lambda$enchant$0", require = 1, allow = 1,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/LivingEntity;"
                    + "getMainHandItem()Lnet/minecraft/world/item/ItemStack;"))
    private static ItemStack teaneko$enchant(LivingEntity entity) {
        return entity instanceof Player player && FoliaPlayerStorage.held(player)
                ? ItemStack.EMPTY : entity.getMainHandItem();
    }
}
