package org.zexnocs.folia.mixin;

import ca.spottedleaf.concurrentutil.completable.Completable;
import ca.spottedleaf.concurrentutil.executor.PrioritisedExecutor;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.folia.storage.chunk.IFoliaChunkSnapshot;

/**
 * #31 的自动保存、卸载和最终保存均经同一持有者。认领期间保留脏位，防止普通任务折叠关键帧。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = NewChunkHolder.class, remap = false)
abstract class FoliaChunkHolderMixin {
    @Inject(method = "saveChunk", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$pause(ChunkAccess chunk, boolean unloading, Completable<CompoundTag>[] tasks,
                               CallbackInfoReturnable<Boolean> callback) {
        if (FoliaChunkStorage.defer((NewChunkHolder) (Object) this)) {
            callback.setReturnValue(false);
        }
    }

    @Redirect(method = "saveChunk", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;copyOf("
                    + "Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/level/chunk/ChunkAccess;)"
                    + "Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;"), require = 1, allow = 1)
    private SerializableChunkData teaneko$capture(ServerLevel level, ChunkAccess chunk) {
        return FoliaChunkStorage.capture(level, chunk);
    }

    /** #31 丢弃 queue 的返回值。若编码任务已取消，不要让原版文件队列永久等候其结果。 */
    @Redirect(method = "saveChunk", at = @At(value = "INVOKE",
            target = "Lca/spottedleaf/concurrentutil/executor/PrioritisedExecutor$PrioritisedTask;queue()Z"),
            require = 1, allow = 1)
    private boolean teaneko$queue(PrioritisedExecutor.PrioritisedTask task) {
        if (task.queue()) {
            return true;
        }
        FoliaChunkStorage.cancelled((NewChunkHolder) (Object) this);
        return false;
    }

    @Inject(method = "saveChunk", at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lca/spottedleaf/moonrise/patches/chunk_system/io/MoonriseRegionFileIO;scheduleSave("
                    + "Lnet/minecraft/server/level/ServerLevel;IILca/spottedleaf/concurrentutil/completable/Completable;"
                    + "Lca/spottedleaf/concurrentutil/executor/PrioritisedExecutor$PrioritisedTask;"
                    + "Lca/spottedleaf/moonrise/patches/chunk_system/io/MoonriseRegionFileIO$RegionFileType;"
                    + "Lca/spottedleaf/concurrentutil/util/Priority;)V"), require = 1, allow = 1)
    private void teaneko$scheduled(CallbackInfoReturnable<Boolean> callback) {
        FoliaChunkStorage.scheduled((NewChunkHolder) (Object) this);
    }

    @Redirect(method = "lambda$saveChunk$0", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/chunk/storage/SerializableChunkData;write()"
                    + "Lnet/minecraft/nbt/CompoundTag;"), require = 1, allow = 1)
    private CompoundTag teaneko$encode(SerializableChunkData data) {
        return ((IFoliaChunkSnapshot) (Object) data).teaneko$encode();
    }
}
