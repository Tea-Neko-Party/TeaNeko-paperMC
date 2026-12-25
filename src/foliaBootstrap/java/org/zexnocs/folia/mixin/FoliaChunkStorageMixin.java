package org.zexnocs.folia.mixin;

import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.folia.storage.chunk.IFoliaChunkFolder;

import java.io.IOException;
import java.nio.file.Path;

/**
 * #31 压缩超限会把非空输入转成 DELETE。在进入 clear 前拦截，并禁止旁路写者改动受保护坐标。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = RegionFileStorage.class, remap = false)
abstract class FoliaChunkStorageMixin implements IFoliaChunkFolder {
    @Shadow
    @Final
    private Path folder;

    @Override
    public Path teaneko$folder() {
        return folder;
    }

    @Inject(method = "moonrise$finishWrite", at = @At("HEAD"), require = 1, allow = 1)
    private void teaneko$check(int x, int z, WriteData data, CallbackInfo callback) throws IOException {
        FoliaChunkStorage.checkWrite(folder, x, z, data);
    }

    @Inject(method = "write", at = @At("HEAD"), require = 1, allow = 1)
    private void teaneko$direct(ChunkPos pos, CompoundTag root, CallbackInfo callback) throws IOException {
        FoliaChunkStorage.checkWrite(folder, pos.x(), pos.z(), null);
    }
}
