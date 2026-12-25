package org.zexnocs.folia.mixin;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionBitmap;
import net.minecraft.world.level.chunk.storage.RegionFile;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.zexnocs.folia.storage.region.FoliaRegionJournal;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.OpenOption;
import java.nio.file.Path;

/**
 * 在 Folia 26.3 #31 的原生 RegionFile 监视器内接管受保护文件的写入和邻块删除。
 * 保留原有压缩、读写调度、扇区表及通道所有权。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = RegionFile.class, remap = false)
abstract class FoliaRegionFileMixin {
    @Shadow @Final private ByteBuffer header;
    @Shadow @Final private Path externalFileDir;
    @Shadow @Final protected RegionBitmap usedSectors;
    @Unique private FoliaRegionJournal teaneko$region;

    /** 两条分支分别使用普通通道和 DSYNC 通道，均在首次读头前恢复。 */
    @Redirect(method = "<init>(Lnet/minecraft/world/level/chunk/storage/RegionStorageInfo;Ljava/nio/file/Path;"
            + "Ljava/nio/file/Path;Lnet/minecraft/world/level/chunk/storage/RegionFileVersion;Z)V",
            at = @At(value = "INVOKE", target = "Ljava/nio/channels/FileChannel;open(Ljava/nio/file/Path;"
                    + "[Ljava/nio/file/OpenOption;)Ljava/nio/channels/FileChannel;"), require = 2, allow = 2)
    private FileChannel teaneko$open(Path path, OpenOption[] options) throws IOException {
        teaneko$region = FoliaRegionJournal.open(this, path, externalFileDir, header, options);
        return teaneko$region.channel();
    }

    @Inject(method = "<init>(Lnet/minecraft/world/level/chunk/storage/RegionStorageInfo;Ljava/nio/file/Path;"
            + "Ljava/nio/file/Path;Lnet/minecraft/world/level/chunk/storage/RegionFileVersion;Z)V",
            at = @At("RETURN"), require = 1, allow = 1)
    private void teaneko$ready(CallbackInfo callback) {
        teaneko$region.ready();
    }

    @Inject(method = "write(Lnet/minecraft/world/level/ChunkPos;Ljava/nio/ByteBuffer;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$write(ChunkPos pos, ByteBuffer data, CallbackInfo callback) throws IOException {
        if (teaneko$region.write(pos.x(), pos.z(), usedSectors, data)) {
            callback.cancel();
        }
    }

    @Inject(method = "clear(Lnet/minecraft/world/level/ChunkPos;)V",
            at = @At("HEAD"), cancellable = true, require = 1, allow = 1)
    private void teaneko$clear(ChunkPos pos, CallbackInfo callback) throws IOException {
        if (teaneko$region.write(pos.x(), pos.z(), usedSectors, null)) {
            callback.cancel();
        }
    }

    /** 原版在第一次修改重算计数前取得监视器，不能在锁外提前判断保护状态。 */
    @Inject(method = "moonrise$recalculateHeader()Z",
            at = @At(value = "INVOKE", target = "Ljava/util/concurrent/atomic/AtomicInteger;getAndIncrement()I"),
            require = 1, allow = 1)
    private void teaneko$repair(CallbackInfoReturnable<Boolean> callback) throws IOException {
        teaneko$region.checkNativeRepair();
    }

    @Inject(method = "writeHeader()V", at = @At("HEAD"), require = 1, allow = 1)
    private void teaneko$header(CallbackInfo callback) throws IOException {
        teaneko$region.checkNativeRepair();
    }

    @Inject(method = "getChunkDataInputStream(Lnet/minecraft/world/level/ChunkPos;)Ljava/io/DataInputStream;",
            at = @At("HEAD"), require = 1, allow = 1)
    private void teaneko$read(CallbackInfoReturnable<DataInputStream> callback) throws IOException {
        teaneko$region.checkReadable();
    }

    /** 覆盖构造时重算失败，以及正常退出、同步失败和补齐扇区失败时的四个关闭点。 */
    @Redirect(method = {"close()V", "<init>(Lnet/minecraft/world/level/chunk/storage/RegionStorageInfo;"
            + "Ljava/nio/file/Path;Ljava/nio/file/Path;Lnet/minecraft/world/level/chunk/storage/RegionFileVersion;Z)V"},
            at = @At(value = "INVOKE", target = "Ljava/nio/channels/FileChannel;close()V"), require = 5, allow = 5)
    private void teaneko$close(FileChannel channel) throws IOException {
        try {
            channel.close();
        } finally {
            teaneko$region.detach();
        }
    }
}
