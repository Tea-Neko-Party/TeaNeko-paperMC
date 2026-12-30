package org.zexnocs.folia.mixin;

import io.papermc.paper.threadedregions.RegionizedWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import org.bukkit.TreeType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.spongepowered.asm.mixin.injection.callback.LocalCapture;
import org.zexnocs.folia.placement.FoliaBlockPlacement;
import org.zexnocs.folia.placement.FoliaPlacementSequence;

import java.util.List;

/**
 * 在 #31 原栈即将调用真实事件工厂时辨认这一次使用，避免按玩家和位置误认同步嵌套的放置。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
@Mixin(value = ItemStack.class, remap = false)
abstract class FoliaPlacementStackMixin {
    @Inject(method = "useOn", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/craftbukkit/event/CraftEventFactory;callBlockPlaceEvent("
                    + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/player/Player;"
                    + "Lnet/minecraft/world/InteractionHand;Lorg/bukkit/block/BlockState;"
                    + "Lnet/minecraft/core/BlockPos;)Lorg/bukkit/event/block/BlockPlaceEvent;"),
            locals = LocalCapture.CAPTURE_FAILHARD, require = 1, allow = 1)
    private void teaneko$single(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback,
                                Player player, BlockPos pos, ItemStack before, Item item, DataComponentPatch previous,
                                int count, ServerLevel level, RegionizedWorldData data, boolean bonemeal,
                                List<?> previousDrops, List<?> states, List<?> entities, List<?> drops, TreeType tree,
                                InteractionResult result, DataComponentPatch patch, int after,
                                InteractionResult.Success success) {
        FoliaBlockPlacement.expectEvent(context);
        FoliaPlacementSequence.expectCost(context, after, patch, success);
    }

    /** 第一次回写恢复事件前原栈，第二次是骨粉。只接管第三次普通放置成功时的数量提交。 */
    @Redirect(method = "useOn", at = @At(value = "INVOKE", ordinal = 2,
            target = "Lnet/minecraft/world/item/ItemStack;setCount(I)V"), require = 1, allow = 1)
    private void teaneko$commitCount(ItemStack stack, int count, UseOnContext context) {
        FoliaPlacementSequence.commitCount(stack, context, count);
    }

    @Inject(method = "useOn", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/craftbukkit/event/CraftEventFactory;callBlockMultiPlaceEvent("
                    + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/player/Player;"
                    + "Lnet/minecraft/world/InteractionHand;Ljava/util/List;"
                    + "Lnet/minecraft/core/BlockPos;)Lorg/bukkit/event/block/BlockMultiPlaceEvent;"),
            require = 1, allow = 1)
    private void teaneko$multiple(UseOnContext context, CallbackInfoReturnable<InteractionResult> callback) {
        FoliaBlockPlacement.expectEvent(context);
    }
}
