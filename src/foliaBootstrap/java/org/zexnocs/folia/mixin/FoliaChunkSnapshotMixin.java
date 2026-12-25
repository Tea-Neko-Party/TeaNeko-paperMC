package org.zexnocs.folia.mixin;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.zexnocs.folia.storage.chunk.IFoliaChunkSnapshot;

import java.util.function.Supplier;

/**
 * 由保存任务本身持有捕获依据。Moonrise 合并普通保存时，未采用的快照随原任务一起释放。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Mixin(value = SerializableChunkData.class, remap = false)
abstract class FoliaChunkSnapshotMixin implements IFoliaChunkSnapshot {
    @Unique
    private Supplier<CompoundTag> teaneko$encoder;

    @Shadow
    public abstract CompoundTag write();

    @Override
    public void teaneko$bind(Supplier<CompoundTag> encoder) {
        teaneko$encoder = encoder;
    }

    @Override
    public CompoundTag teaneko$encode() {
        return teaneko$encoder == null ? write() : teaneko$encoder.get();
    }
}
