package org.zexnocs.folia.mixin;

import org.bukkit.craftbukkit.event.CraftEventFactory;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.placement.FoliaBlockPlacement;

/**
 * 在原生单格和多格放置事件首次分发前校验实际占格，保留同一个事件与原生回滚入口。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Mixin(value = CraftEventFactory.class, remap = false)
abstract class FoliaPlacementEventMixin {
    @Redirect(method = "callBlockPlaceEvent", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/event/block/BlockPlaceEvent;callEvent()Z"), require = 1, allow = 1)
    private static boolean teaneko$single(BlockPlaceEvent event) {
        return FoliaBlockPlacement.dispatch(event);
    }

    @Redirect(method = "callBlockMultiPlaceEvent", at = @At(value = "INVOKE",
            target = "Lorg/bukkit/event/block/BlockMultiPlaceEvent;callEvent()Z"), require = 1, allow = 1)
    private static boolean teaneko$multiple(BlockMultiPlaceEvent event) {
        return FoliaBlockPlacement.dispatch(event);
    }
}
