package org.zexnocs.folia.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.FoliaStorageRuntime;

/**
 * 停服线程在末次玩家保存与 Moonrise 区域写者停止后核对原生保存结果。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = MinecraftServer.class, remap = false)
abstract class FoliaFinalSaveMixin {
    /** 必须在 onServerExit 之前运行，主入口返回和插件停用都早于这里。 */
    @Inject(method = "stopPart2()V", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lca/spottedleaf/moonrise/patches/chunk_system/io/MoonriseRegionFileIO;"
                    + "flush(Lnet/minecraft/server/MinecraftServer;)V"), require = 1, allow = 1)
    private void teaneko$finalSave(CallbackInfo callback) {
        FoliaStorageRuntime.shutdown();
    }
}
