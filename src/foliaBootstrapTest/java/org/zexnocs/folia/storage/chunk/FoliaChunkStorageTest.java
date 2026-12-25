package org.zexnocs.folia.storage.chunk;

import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData;
import net.minecraft.SharedConstants;
import net.minecraft.core.Direction;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.folia.storage.FoliaStorageFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mockStatic;

/**
 * 使用 #31 的实际区段编码、Moonrise 压缩与区域文件写入，核对独立冷读、代次和删除边界。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaChunkStorageTest {
    private static final int X = -33;
    private static final int Z = 31;

    @TempDir
    Path folder;

    @BeforeAll
    static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void readsActualPaletteAcrossNegativeSectionsAndDetectsMergedChest() throws IOException {
        var strategy = Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY);
        var air = Blocks.AIR.defaultBlockState();
        var states = new PalettedContainer<>(air, strategy, null);
        states.set(1, 3, 7, Blocks.CHEST.defaultBlockState());
        states.set(2, 3, 7, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.TYPE, ChestType.RIGHT));
        states.set(3, 3, 7, Blocks.BARREL.defaultBlockState());
        states.set(4, 3, 7, Blocks.CHEST.defaultBlockState().setValue(ChestBlock.FACING, Direction.EAST));
        var section = new CompoundTag();
        section.putByte("Y", (byte) -1);
        section.put("block_states", PalettedContainer.codecRW(BlockState.CODEC, strategy, air, null)
                .encodeStart(NbtOps.INSTANCE, states).getOrThrow());
        var sections = new ListTag();
        sections.add(section);
        var root = root(1);
        root.put("sections", sections);
        try (var storage = new Storage(folder)) {
            storage.moonrise$finishWrite(X, Z, storage.moonrise$startWrite(X, Z, root));
        }
        var disk = FoliaChunkStorage.read(file(), X, Z).orElseThrow();
        int x = X << 4;
        int z = (Z << 4) + 7;
        assertTrue(FoliaChunkStorage.matchesBlock(disk, x + 1, -13, z, "minecraft:chest"));
        assertFalse(FoliaChunkStorage.matchesBlock(disk, x + 2, -13, z, "minecraft:chest"));
        assertTrue(FoliaChunkStorage.matchesBlock(disk, x + 3, -13, z, "minecraft:barrel"));
        assertTrue(FoliaChunkStorage.matchesBlock(disk, x + 4, -13, z, "minecraft:chest"));
        assertFalse(FoliaChunkStorage.matchesBlock(disk, x + 3, -13, z, "minecraft:chest"));
        assertFalse(FoliaChunkStorage.matchesBlock(disk, x, -13, z, "minecraft:barrel"));
        sections.add(section);
        assertThrows(IOException.class, () -> FoliaChunkStorage.matchesBlock(root, x + 1, -13, z, "minecraft:chest"));
    }

    @Test
    void readsNativeExternalChunkAndDoesNotFallBackWhenMissing() throws IOException {
        var root = root(3);
        var bytes = new byte[1_100_000];
        new Random(22).nextBytes(bytes);
        root.putByteArray("payload", bytes);
        try (var storage = new Storage(folder)) {
            storage.moonrise$finishWrite(X, Z, storage.moonrise$startWrite(X, Z, root));
        }
        assertEquals(root, FoliaChunkStorage.read(file(), X, Z).orElseThrow());
        Files.move(folder.resolve("c.-33.31.mcc"), folder.resolve("retained.mcc"));
        assertThrows(IOException.class, () -> FoliaChunkStorage.read(file(), X, Z));
    }

    @Test
    void retainedGenerationRejectsOlderSnapshotsIncludingPreRegistrationQueue() throws IOException {
        var current = root(4);
        try (var storage = new Storage(folder)) {
            var slow = root(3);
            slow.remove("teaneko:chunk_generation");
            var queued = FoliaChunkStorage.startWrite(storage, X, Z, slow);
            storage.moonrise$finishWrite(X, Z, storage.moonrise$startWrite(X, Z, current));
            FoliaChunkStorage.recover(file(), X, Z, false);
            var old = root(3);
            FoliaChunkStorage.finishWrite(storage, X, Z, FoliaChunkStorage.startWrite(storage, X, Z, old));
            FoliaChunkStorage.finishWrite(storage, X, Z, queued);
            assertEquals(current, FoliaChunkStorage.read(file(), X, Z).orElseThrow());
        }
    }

    /** 分别模拟读盘失败、解析失败退回空区块，以及旧代次重载。故障后只读正式路径，禁止覆盖。 */
    @ParameterizedTest
    @ValueSource(strings = {"读取异常", "空区块", "旧代次"})
    void reloadFailurePreservesPublishedChunkAndDoesNotBlockNewNeighbours(String scenario) throws IOException {
        var saved = root(4);
        try (var storage = new Storage(folder); var faults = mockStatic(FoliaStorageFiles.class)) {
            storage.moonrise$finishWrite(X, Z, storage.moonrise$startWrite(X, Z, saved));
            FoliaChunkStorage.recover(file(), X, Z, false);
            assertNull(FoliaChunkStorage.loadFailure(storage, X, Z, saved.copy(), null));
            assertNull(FoliaChunkStorage.loadFailure(storage, X - 1, Z, null, null));
            FoliaChunkStorage.recover(file(), X - 2, Z, false);
            assertNull(FoliaChunkStorage.loadFailure(storage, X - 2, Z, null, null));

            var failure = scenario.equals("读取异常") ? new IOException("临时读盘失败。") : null;
            var loaded = scenario.equals("旧代次") ? root(3) : null;
            var error = FoliaChunkStorage.loadFailure(storage, X, Z, loaded, failure);
            assertNotNull(error);
            assertSame(failure, error.getCause());
            faults.verify(() -> FoliaStorageFiles.fail(error));
            assertThrows(IOException.class, () -> FoliaChunkStorage.read(file(), X, Z));
            var blank = FoliaChunkStorage.startWrite(storage, X, Z, root(5));
            assertThrows(IOException.class, () -> FoliaChunkStorage.finishWrite(storage, X, Z, blank));
            assertEquals(saved, new FoliaChunkFile(folder, X, Z).read());
            assertNull(FoliaChunkStorage.loadFailure(storage, X - 1, Z, null, null));
        }
    }

    @Test
    void neverClearsOnEncodingOverflowButAllowsExplicitNeighbourDelete() throws IOException {
        var overflow = new WriteData(root(1), WriteData.WriteResult.DELETE, null, null);
        assertThrows(IOException.class, () -> FoliaChunkStorage.checkWrite(folder, X, Z, overflow));
        var deletion = new WriteData(null, WriteData.WriteResult.DELETE, null, null);
        FoliaChunkStorage.recover(file(), X, Z, false);
        assertThrows(IOException.class, () -> FoliaChunkStorage.checkWrite(folder, X, Z, deletion));
        assertThrows(IOException.class, () -> FoliaChunkStorage.checkWrite(folder, X, Z, null));
        assertDoesNotThrow(() -> FoliaChunkStorage.checkWrite(folder, X - 1, Z, deletion));
    }

    @Test
    void missingAndUnreadableDataAreDistinct() throws IOException {
        assertTrue(FoliaChunkStorage.read(file(), X, Z).isEmpty());
        assertThrows(IOException.class, () -> FoliaChunkStorage.read(file(), X + 1, Z));
        Files.write(file(), new byte[4096]);
        assertThrows(IOException.class, () -> FoliaChunkStorage.read(file(), X, Z));
    }

    private Path file() {
        return folder.resolve("r.-2.0.mca");
    }

    private static CompoundTag root(long generation) {
        var root = new CompoundTag();
        root.putInt("xPos", X);
        root.putInt("zPos", Z);
        root.putInt("DataVersion", 5023);
        root.putString("Status", "minecraft:full");
        root.putLong("teaneko:chunk_generation", generation);
        return root;
    }

    /**
     * 单测进程没有启动独立引导，补足原版目录访问契约，仍使用原生文件写者。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Storage extends RegionFileStorage implements IFoliaChunkFolder {
        private final Path folder;

        Storage(Path folder) {
            super(new RegionStorageInfo("test", Level.OVERWORLD, "chunk"), folder, false);
            this.folder = folder;
        }

        @Override
        public Path teaneko$folder() {
            return folder;
        }
    }
}
