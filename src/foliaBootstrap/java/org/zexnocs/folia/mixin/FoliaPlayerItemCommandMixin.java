package org.zexnocs.folia.mixin;

import net.minecraft.server.commands.item.EntityItemAccessor;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.slot.SlotCollection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 拒绝命令将受保护的背包用作物品来源或写入目标，包括复制到另一实体或方块。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = EntityItemAccessor.class, remap = false)
abstract class FoliaPlayerItemCommandMixin {
    /** 来源和目标共用同一实体集合，任何受保护的参与者都必须先退出本次取槽。 */
    @Unique
    private boolean teaneko$held() {
        for (var entity : ((EntityItemAccessor) (Object) this).entities()) {
            if (entity instanceof Player player && FoliaPlayerStorage.held(player)) {
                return true;
            }
        }
        return false;
    }

    /** 未取得来源，不能从冻结的后像创建副本。 */
    @Inject(method = "getSlots", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$source(CallbackInfoReturnable<SlotCollection> callback) {
        if (teaneko$held()) {
            callback.setReturnValue(SlotCollection.EMPTY);
        }
    }

    /** 设置回调可能原地修改物品，在创建任何目标槽之前拒绝。 */
    @Inject(method = "setItems", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$target(CallbackInfo callback) {
        if (teaneko$held()) {
            callback.cancel();
        }
    }
}
