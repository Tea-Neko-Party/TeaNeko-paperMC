package org.zexnocs.folia.mixin;

import net.minecraft.world.level.block.entity.BlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.FoliaContainerGuard;

/**
 * 阻止数据命令或其他原版写入口在持有期间整份覆盖原生方块实体。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = BlockEntity.class, remap = false)
abstract class FoliaContainerDataMixin {
    /** 已加载实物上不可用整份载入替换库存或封签，正常区块首次还原不受影响。 */
    @Inject(method = {"loadWithComponents", "loadCustomOnly"}, at = @At("HEAD"),
            cancellable = true, require = 2, allow = 2)
    private void teaneko$load(CallbackInfo callback) {
        var entity = (BlockEntity) (Object) this;
        if (FoliaContainerGuard.held(entity.getLevel(), entity.getBlockPos())) {
            callback.cancel();
        }
    }
}
