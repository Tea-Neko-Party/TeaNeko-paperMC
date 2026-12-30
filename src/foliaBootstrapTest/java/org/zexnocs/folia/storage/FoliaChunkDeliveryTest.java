package org.zexnocs.folia.storage;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.LongArrayTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 单箱收货、漏斗取货各自经过原版方块实体、区段和 Moonrise 写者，关闭原生缓存再验正式路径。
 * #31 物品依赖静态组件绑定，初始化期间不并发执行其他原生测试。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Isolated
final class FoliaChunkDeliveryTest {
    @Test
    void actualChestPersistsBothPhasesAndLaterRemovalIsNotProof(@TempDir Path server) throws IOException {
        var registries = FoliaTestRegistries.REGISTRIES;

        var address = new FoliaStorageAddress(UUID.randomUUID(), "minecraft:overworld", -33, 31,
                "world/dimensions/minecraft/overworld/region/r.-2.0.mca");
        var seal = UUID.randomUUID();
        var point = new FoliaStorageAddress.Point(address, -527, -15, 497, "minecraft:chest",
                "teaneko:workshop/container", seal.toString(), "teaneko:workshop/receipt");
        var chest = new ChestBlockEntity(new BlockPos(point.x(), point.y(), point.z()), Blocks.CHEST.defaultBlockState());
        chest.persistentDataContainer.put(point.sealKey(), StringTag.valueOf(point.seal()));
        var wheat = new ItemStack(Items.WHEAT);
        var sample = (CompoundTag) ItemStack.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE),
                wheat).getOrThrow();
        sample.putInt("DataVersion", 5023);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(sample, bytes);
        var operation = UUID.randomUUID();
        long[] receipt = {1, seal.getMostSignificantBits(), seal.getLeastSignificantBits(), 1,
                operation.getMostSignificantBits(), operation.getLeastSignificantBits(), 2, 3, 4, 5, 6};
        var ticket = new FoliaStorageRequest(UUID.randomUUID(), UUID.randomUUID(), operation, UUID.randomUUID(),
                1, 0, point.target(), "container:" + seal, "", Arrays.toString(receipt),
                Base64.getEncoder().encodeToString(bytes.toByteArray()), List.of(new FoliaStorageRequest.Slot(0, 0, 1)));

        var file = address.file(server);
        var before = FoliaNativeProof.before(ticket);
        var first = publish(file, registries, chest, before, 1);
        FoliaNativeProof.verify(first, before);
        chest.setItem(0, wheat);
        chest.persistentDataContainer.put(point.receiptKey(), new LongArrayTag(receipt));
        var after = FoliaNativeProof.after(before);
        var second = publish(file, registries, chest, after, 2);
        FoliaNativeProof.verify(second, after);
        assertThrows(IOException.class, () -> FoliaNativeProof.verify(second, before));

        chest.setItem(0, ItemStack.EMPTY);
        var later = publish(file, registries, chest, after, 3);
        FoliaChunkStorage.recover(file, address.chunkX(), address.chunkZ(), false);
        assertEquals(later, FoliaChunkStorage.read(file, address.chunkX(), address.chunkZ()).orElseThrow());
        var latest = FoliaNativeProof.read(later).orElseThrow();
        assertEquals(after.watermark(), latest.watermark());
        assertFalse(latest.exact());
        assertThrows(IOException.class, () -> FoliaNativeProof.verify(later, after));

        // 同一物理代次换成另一份摘要正确的前像，也不能让持久成交水位回退。
        var replaced = later.copy();
        FoliaNativeProof.stamp(replaced, before);
        var info = new RegionStorageInfo("world", Level.OVERWORLD, "chunk");
        try (var storage = new RegionFileStorage(info, file.getParent(), false)) {
            int x = address.chunkX();
            int z = address.chunkZ();
            storage.moonrise$finishWrite(x, z, storage.moonrise$startWrite(x, z, replaced));
            assertThrows(IOException.class, () -> FoliaChunkStorage.read(file, x, z));
            assertThrows(IOException.class, () -> FoliaChunkStorage.recover(file, x, z, false));
        }
    }

    /** 漏斗的最后一槽取走原弓后应为空，改向后不能继续证明原目标有效。 */
    @Test
    void hopperPersistsOneOriginalBowAndRejectsWrongDirection(@TempDir Path server) throws IOException {
        var registries = FoliaTestRegistries.REGISTRIES;
        var address = new FoliaStorageAddress(UUID.randomUUID(), "minecraft:overworld", -33, 31,
                "world/dimensions/minecraft/overworld/region/r.-2.0.mca");
        var seal = UUID.randomUUID();
        var point = new FoliaStorageAddress.Point(address, -527, -15, 497, "minecraft:hopper",
                "teaneko:workshop/container", seal.toString(), "teaneko:workshop/receipt");
        var pos = new BlockPos(point.x(), point.y(), point.z());
        var hopper = new HopperBlockEntity(pos, Blocks.HOPPER.defaultBlockState());
        hopper.persistentDataContainer.put(point.sealKey(), StringTag.valueOf(point.seal()));
        var bow = new ItemStack(Items.BOW);
        bow.set(DataComponents.CUSTOM_NAME, Component.literal("留看"));
        bow.setDamageValue(17);
        hopper.getContents().set(4, bow);
        var sample = (CompoundTag) ItemStack.CODEC.encodeStart(registries.createSerializationContext(NbtOps.INSTANCE),
                bow).getOrThrow();
        sample.putInt("DataVersion", 5023);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(sample, bytes);
        var operation = UUID.randomUUID();
        long[] receipt = {1, seal.getMostSignificantBits(), seal.getLeastSignificantBits(), 1,
                operation.getMostSignificantBits(), operation.getLeastSignificantBits(), 2, 3, 4, 5, 6};
        var encoded = Base64.getEncoder().encodeToString(bytes.toByteArray());
        var ticket = new FoliaStorageRequest(UUID.randomUUID(), UUID.randomUUID(), operation, UUID.randomUUID(),
                1, 0, point.target(), "container:" + seal, "", Arrays.toString(receipt),
                encoded, List.of(new FoliaStorageRequest.Slot(4, 1, 0)));
        assertTrue(point.accepts(ticket));
        for (var invalid : List.of(new FoliaStorageRequest.Slot(5, 1, 0), new FoliaStorageRequest.Slot(4, 0, 1),
                new FoliaStorageRequest.Slot(4, 2, 0))) {
            assertFalse(point.accepts(new FoliaStorageRequest(ticket.archive(), ticket.run(), operation, ticket.token(),
                    1, 0, point.target(), ticket.endpoint(), "", ticket.afterReceipt(), encoded, List.of(invalid))));
        }
        var file = address.file(server);
        var before = FoliaNativeProof.before(ticket);
        FoliaNativeProof.verify(publish(file, registries, hopper, before, 1), before);
        hopper.getContents().set(4, ItemStack.EMPTY);
        hopper.persistentDataContainer.put(point.receiptKey(), new LongArrayTag(receipt));
        var after = FoliaNativeProof.after(before);
        FoliaNativeProof.verify(publish(file, registries, hopper, after, 2), after);
        hopper.setBlockState(Blocks.HOPPER.defaultBlockState().setValue(HopperBlock.FACING, Direction.EAST));
        var later = publish(file, registries, hopper, after, 3);
        assertFalse(FoliaNativeProof.read(later).orElseThrow().exact());
    }

    /** 在相同路径写入完整目标区段及原生容器，不在读回时复用已编码对象。 */
    private static CompoundTag publish(Path file, HolderLookup.Provider registries, BlockEntity container,
                                       FoliaStorageFact fact, long generation) throws IOException {
        var pos = container.getBlockPos();
        var strategy = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
        var air = Blocks.AIR.defaultBlockState();
        var states = new PalettedContainer<>(air, strategy, null);
        states.set(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15, container.getBlockState());
        var section = new CompoundTag();
        section.putByte("Y", (byte) (pos.getY() >> 4));
        section.put("block_states", PalettedContainer.codecRW(BlockState.CODEC, strategy, air, null)
                .encodeStart(NbtOps.INSTANCE, states).getOrThrow());
        var sections = new ListTag();
        sections.add(section);
        var entities = new ListTag();
        entities.add(container.saveWithFullMetadata(registries));
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        var root = new CompoundTag();
        root.putInt("DataVersion", 5023);
        root.putString("Status", "minecraft:full");
        root.putInt("xPos", x);
        root.putInt("zPos", z);
        root.putLong("teaneko:chunk_generation", generation);
        root.put("sections", sections);
        root.put("block_entities", entities);
        FoliaNativeProof.stamp(root, fact);
        var info = new RegionStorageInfo("world", Level.OVERWORLD, "chunk");
        try (var storage = new RegionFileStorage(info, file.getParent(), false)) {
            storage.moonrise$finishWrite(x, z, storage.moonrise$startWrite(x, z, root));
        }
        return FoliaChunkStorage.read(file, x, z).orElseThrow();
    }
}
