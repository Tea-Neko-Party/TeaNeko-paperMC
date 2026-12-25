package org.zexnocs.folia.mixin;

import net.minecraft.server.commands.CommandResponseTracker;
import net.minecraft.server.commands.LootCommand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

import java.util.List;

/**
 * 阻止战利品命令绕过玩家背包入口直接写入装备或储物槽。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = LootCommand.class, remap = false)
abstract class FoliaPlayerLootMixin {
    /** 直接向玩家发放走 Inventory.add，指定槽位的替换另在这里阻断。 */
    @Inject(method = "setSlots", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private static void teaneko$loot(Entity entity, List<ItemStack> items, int slot, int count,
                                     CommandResponseTracker<ItemStack> response, CallbackInfo callback) {
        if (entity instanceof Player player && FoliaPlayerStorage.held(player)) {
            callback.cancel();
        }
    }
}
