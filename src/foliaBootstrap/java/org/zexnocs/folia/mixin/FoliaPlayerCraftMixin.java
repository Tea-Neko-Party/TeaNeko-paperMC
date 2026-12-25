package org.zexnocs.folia.mixin;

import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;

/**
 * 拒绝通过要求立即完成的 Bukkit 接口绕过受保护玩家的异步磁盘队列。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = CraftPlayer.class, remap = false)
abstract class FoliaPlayerCraftMixin {
    /** 同步强制读写没有异步完成回执，不能将排队谎报为已保存。 */
    @Inject(method = {"loadData()V", "saveData()V"}, at = @At("HEAD"), require = 2, allow = 2)
    private void teaneko$requireUnmanaged(CallbackInfo callback) {
        if (FoliaPlayerStorage.managed(((CraftPlayer) (Object) this).getUniqueId())) {
            throw new IllegalStateException("受管玩家文件不能执行同步强制读写");
        }
    }
}
