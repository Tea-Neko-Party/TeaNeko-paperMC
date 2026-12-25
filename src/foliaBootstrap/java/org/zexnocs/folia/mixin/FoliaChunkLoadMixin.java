package org.zexnocs.folia.mixin;

import ca.spottedleaf.concurrentutil.util.Priority;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionFileType;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.GenericDataLoadTask;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.ChunkAccess;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;

/**
 * #31 在读盘、解析或区块构造失败后会退回空白区块。受保护单元沿 Moonrise 自己的任务结果
 * 传回失败，避免异步加载线程抛出后留下未结束的回调。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(targets = "ca.spottedleaf.moonrise.patches.chunk_system.scheduling.task.ChunkLoadTask$ChunkDataLoadTask",
        remap = false)
abstract class FoliaChunkLoadMixin extends GenericDataLoadTask<Object, ChunkAccess> {
    protected FoliaChunkLoadMixin(ChunkTaskScheduler scheduler, ServerLevel world, int x, int z,
                                  RegionFileType type, Priority priority) {
        super(scheduler, world, x, z, type, priority);
    }

    /** 在原版丢失读盘异常、剥离原始 NBT 之前核对本次加载来源。 */
    @Inject(method = "runOffMain", at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$read(@Nullable CompoundTag root, @Nullable Throwable failure,
                              CallbackInfoReturnable<TaskResult<Object, Throwable>> callback) {
        var error = FoliaChunkStorage.loadFailure(world.moonrise$getChunkDataController().getCache(),
                chunkX, chunkZ, root, failure);
        if (error != null) {
            callback.setReturnValue(new TaskResult<>(null, error));
        }
    }

    /** 解析失败也会在这个非桥接方法走入 getEmptyChunk，必须覆盖 NBT 已通过初检的情况。 */
    @Inject(method = "completeOnMainOffMain(Lca/spottedleaf/moonrise/patches/chunk_system/scheduling/task/"
            + "ChunkLoadTask$ReadChunk;Ljava/lang/Throwable;)"
            + "Lca/spottedleaf/moonrise/patches/chunk_system/scheduling/task/GenericDataLoadTask$TaskResult;",
            at = @At(value = "INVOKE", target = "Lca/spottedleaf/moonrise/patches/chunk_system/scheduling/task/"
                    + "ChunkLoadTask$ChunkDataLoadTask;getEmptyChunk()Lnet/minecraft/world/level/chunk/ProtoChunk;"),
            cancellable = true, require = 1, allow = 1)
    private void teaneko$empty(CallbackInfoReturnable<TaskResult<ChunkAccess, Throwable>> callback) {
        var error = FoliaChunkStorage.loadFailure(world.moonrise$getChunkDataController().getCache(),
                chunkX, chunkZ, null, null);
        if (error != null) {
            callback.setReturnValue(new TaskResult<>(null, error));
        }
    }
}
