package org.zexnocs.folia.mixin;

import ca.spottedleaf.moonrise.patches.chunk_system.io.ChunkSystemRegionFileStorage;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData;
import ca.spottedleaf.moonrise.patches.chunk_system.io.datacontroller.ChunkDataController;
import net.minecraft.nbt.CompoundTag;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;

import java.io.IOException;

/**
 * 在 #31 的 Moonrise 吞掉压缩或终写异常之前完成对应等待者。实体和兴趣点使用独立控制器。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = ChunkDataController.class, remap = false)
abstract class FoliaChunkControllerMixin {
    @Redirect(method = "startWrite", at = @At(value = "INVOKE",
            target = "Lca/spottedleaf/moonrise/patches/chunk_system/io/ChunkSystemRegionFileStorage;"
                    + "moonrise$startWrite(IILnet/minecraft/nbt/CompoundTag;)"
                    + "Lca/spottedleaf/moonrise/patches/chunk_system/io/MoonriseRegionFileIO$RegionDataController$WriteData;"),
            require = 1, allow = 1)
    private WriteData teaneko$compress(ChunkSystemRegionFileStorage storage, int x, int z, CompoundTag root)
            throws IOException {
        return FoliaChunkStorage.startWrite(storage, x, z, root);
    }

    @Redirect(method = "finishWrite", at = @At(value = "INVOKE",
            target = "Lca/spottedleaf/moonrise/patches/chunk_system/io/ChunkSystemRegionFileStorage;"
                    + "moonrise$finishWrite(IILca/spottedleaf/moonrise/patches/chunk_system/io/"
                    + "MoonriseRegionFileIO$RegionDataController$WriteData;)V"), require = 1, allow = 1)
    private void teaneko$publish(ChunkSystemRegionFileStorage storage, int x, int z, WriteData data)
            throws IOException {
        FoliaChunkStorage.finishWrite(storage, x, z, data);
    }
}
