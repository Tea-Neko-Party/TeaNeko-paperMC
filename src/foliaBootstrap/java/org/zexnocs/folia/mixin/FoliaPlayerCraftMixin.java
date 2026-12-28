package org.zexnocs.folia.mixin;

import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.teaneko.mc.core.npc.bridge.IFoliaNpcGesture;

/**
 * 在真实玩家上保护异步存档队列，并为已验证的角色点击隔离方块交互缓存。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.10.0
 */
@Mixin(value = CraftPlayer.class, remap = false)
abstract class FoliaPlayerCraftMixin implements IFoliaNpcGesture {
    /**
     * #31 拨杆成功后可能留下已放行的判定，下一次同手同物用在原方块时会跳过事件。
     * 保留原有拒绝，不接管用物包的限流、预测确认和背包同步。
     */
    @Override
    public void teaneko$beginNpcGesture() {
        var mode = ((CraftPlayer) (Object) this).getHandle().gameMode;
        if (!mode.interactResult) {
            mode.firedInteract = false;
        }
    }

    /** 同步强制读写没有异步完成回执，不能将排队谎报为已保存。 */
    @Inject(method = {"loadData()V", "saveData()V"}, at = @At("HEAD"), require = 2, allow = 2)
    private void teaneko$requireUnmanaged(CallbackInfo callback) {
        if (FoliaPlayerStorage.managed(((CraftPlayer) (Object) this).getUniqueId())) {
            throw new IllegalStateException("受管玩家文件不能执行同步强制读写");
        }
    }
}
