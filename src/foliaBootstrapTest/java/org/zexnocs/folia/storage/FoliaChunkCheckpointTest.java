package org.zexnocs.folia.storage;

import ca.spottedleaf.moonrise.common.util.TickThread;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.RegionBitmap;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
import net.minecraft.world.level.chunk.storage.SerializableChunkData;
import net.minecraft.world.level.material.Fluids;
import org.bukkit.craftbukkit.CraftServer;
import org.bukkit.craftbukkit.CraftWorld;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.folia.storage.chunk.IFoliaChunkFolder;
import org.zexnocs.folia.storage.region.FoliaRegionJournal;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageRecovery;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaChunkCheckpoint;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * 以可控的 Region 和队列回调驱动实际检查点及交付保存，全程使用真实位置登记、区域日志和冷读。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Isolated
final class FoliaChunkCheckpointTest {
    private static final int X = -33;
    private static final int Z = 31;
    private static final String KEY = "teaneko:site";
    private static final String OLD = "teaneko:old";
    private final FoliaStorageAddress address = new FoliaStorageAddress(UUID.randomUUID(), "minecraft:overworld", X, Z,
            "world/dimensions/minecraft/overworld/region/r.-2.0.mca");
    private final UUID run = UUID.randomUUID();
    private final ByteBuffer header = ByteBuffer.allocateDirect(8192);
    private final RegionBitmap sectors = new RegionBitmap();
    @TempDir
    Path server;
    private Path file;
    private FoliaStorageFiles catalog;
    private ServerLevel level;
    private NewChunkHolder holder;
    private RegionFileStorage storage;

    /** 真实 holder 构造器会启动调度依赖，只为替身填入原生入口直接读取的公开只读字段。 */
    @BeforeEach
    void prepare() throws Exception {
        assertNotNull(FoliaTestRegistries.REGISTRIES);
        FoliaStorageRecovery.initialize(server);
        file = address.file(server);
        Files.createDirectories(file.getParent());
        Files.createDirectories(address.metadata(file).getParent());
        var metadata = new CompoundTag();
        var data = new CompoundTag();
        data.putIntArray("uuid", UUIDUtil.uuidToIntArray(address.id()));
        metadata.putInt("DataVersion", 5023);
        metadata.put("data", data);
        NbtIo.writeCompressed(metadata, address.metadata(file));
        catalog = FoliaStorageCatalog.start(server);
        sectors.force(0, 2);
        storage = mock(RegionFileStorage.class, withSettings().extraInterfaces(IFoliaChunkFolder.class));
        when(((IFoliaChunkFolder) storage).teaneko$folder()).thenReturn(file.getParent());
        var controller = mock(RegionDataController.class);
        when(controller.getCache()).thenReturn(storage);
        level = mock(ServerLevel.class);
        when(level.moonrise$getChunkDataController()).thenReturn(controller);
        var chunk = mock(LevelChunk.class);
        when(level.getChunkIfLoaded(X, Z)).thenReturn(chunk);
        holder = mock(NewChunkHolder.class);
        when(chunk.moonrise$getChunkHolder()).thenReturn(holder);
        when(holder.getCurrentChunk()).thenReturn(chunk);
        when(holder.isFullChunkReady()).thenReturn(true);
        var scheduler = mock(ChunkTaskScheduler.class);
        var manager = mock(ChunkHolderManager.class);
        when(level.moonrise$getChunkTaskScheduler()).thenReturn(scheduler);
        when(manager.addTicketAtLevel(any(), eq(X), eq(Z), anyInt(), any(UUID.class))).thenReturn(true);
        when(manager.removeTicketAtLevel(any(), eq(X), eq(Z), anyInt(), any(UUID.class))).thenReturn(true);
        for (var entry : Map.of("world", level, "chunkX", X, "chunkZ", Z, "scheduler", scheduler,
                "chunkHolderManager", manager).entrySet()) {
            boolean onScheduler = entry.getValue() == manager;
            var owner = onScheduler ? ChunkTaskScheduler.class : NewChunkHolder.class;
            var field = owner.getField(entry.getKey());
            field.setAccessible(true);
            field.set(onScheduler ? scheduler : holder, entry.getValue());
        }
        var stat = mock(NewChunkHolder.SaveStat.class);
        when(stat.savedChunk()).thenReturn(true);
        when(holder.save(false)).thenAnswer(call -> {
            assertFalse(FoliaChunkStorage.defer(holder));
            FoliaChunkStorage.scheduled(holder);
            assertTrue(FoliaChunkStorage.defer(holder));
            return stat;
        });
        doAnswer(call -> {
            WriteData write = call.getArgument(2);
            FoliaChunkStorage.checkWrite(file.getParent(), X, Z, write);
            commit(write.input());
            return null;
        }).when(storage).moonrise$finishWrite(eq(X), eq(Z), any());
    }

    /** 清标后只唤醒所属区域相邻的真实流体。漂移到新方块后重复通知不能再唤醒。 */
    @Test
    void releaseSchedulesSourceAndFlowingWaterOnlyForAnEmptyOwnedSite() {
        var game = mock(MinecraftServer.class);
        game.server = mock(CraftServer.class);
        var world = mock(CraftWorld.class);
        when(game.server.getWorld(address.id())).thenReturn(world);
        when(world.getHandle()).thenReturn(level);
        var origin = new BlockPos(X << 4, 64, Z << 4);
        when(level.getBlockStateIfLoaded(origin)).thenReturn(Blocks.AIR.defaultBlockState(), Blocks.STONE.defaultBlockState());
        when(level.getFluidIfLoaded(origin.above())).thenReturn(Fluids.WATER.defaultFluidState());
        when(level.getFluidIfLoaded(origin.east())).thenReturn(Fluids.FLOWING_WATER.getFlowing(5, false));
        try (var servers = mockStatic(MinecraftServer.class); var threads = mockStatic(TickThread.class)) {
            servers.when(MinecraftServer::getServer).thenReturn(game);
            for (var pos : List.of(origin, origin.above(), origin.below(), origin.east(), origin.south())) {
                threads.when(() -> TickThread.isTickThreadFor(level, pos)).thenReturn(true);
            }
            var bridge = new FoliaStorageRuntime();
            bridge.resumeFluids(address.id(), origin.getX(), origin.getY(), origin.getZ());
            bridge.resumeFluids(address.id(), origin.getX(), origin.getY(), origin.getZ());
            verify(level).scheduleTick(origin.above(), Fluids.WATER, 5);
            verify(level).scheduleTick(origin.east(), Fluids.FLOWING_WATER, 5);
            verify(level, never()).getFluidIfLoaded(origin.west());
            verify(level, never()).getFluidIfLoaded(origin.below());
        }
    }

    /** 在无 Mixin 的进程中按原版无压缩格式交给实际区域日志。 */
    private void commit(CompoundTag root) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(bytes)) {
            NbtIo.write(root, output);
        }
        var payload = ByteBuffer.allocate(bytes.size() + 5).putInt(bytes.size() + 1).put((byte) 3)
                .put(bytes.toByteArray()).flip();
        var journal = FoliaRegionJournal.open(this, file, file.getParent(), header, new OpenOption[]{CREATE, READ, WRITE});
        try (var channel = journal.channel()) {
            journal.ready();
            assertTrue(journal.write(X, Z, sectors, payload));
            assertTrue(channel.isOpen());
        } finally {
            journal.detach();
        }
    }

    private FoliaChunkCheckpoint request(String carrier) {
        return new FoliaChunkCheckpoint(run, UUID.randomUUID(), address.id(), -527, -15, 497, carrier,
                Map.of(KEY, "原文"), Set.of(OLD), null);
    }

    /** 目标和单箱位于同一负高度区段的相邻两格，其他位置保留空气。 */
    private static CompoundTag snapshot(long generation) {
        var root = new CompoundTag();
        root.putInt("DataVersion", 5023);
        root.putString("Status", "minecraft:full");
        root.putInt("xPos", X);
        root.putInt("zPos", Z);
        root.putLong("teaneko:chunk_generation", generation);
        var pdc = new CompoundTag();
        pdc.putString(KEY, "原文");
        root.put("ChunkBukkitValues", pdc);
        var states = new CompoundTag();
        var palette = new ListTag();
        palette.add(StringTag.valueOf("minecraft:air"));
        var carrier = new CompoundTag();
        carrier.putString("id", "minecraft:glass");
        palette.add(carrier);
        palette.add(StringTag.valueOf("minecraft:chest"));
        states.put("palette", palette);
        var indices = new long[256];
        indices[17] = 0x210;
        states.putLongArray("data", indices);
        var section = new CompoundTag();
        section.putByte("Y", (byte) -1);
        section.put("block_states", states);
        var sections = new ListTag();
        sections.add(section);
        root.put("sections", sections);
        return root;
    }

    private void finish(CompoundTag root) throws IOException {
        FoliaChunkStorage.finishWrite(storage, X, Z, new WriteData(root, WriteData.WriteResult.WRITE, null, null));
    }

    /** 方块区段先于区块持久字段复制，期间若反向重入移块，同一快照会拼出两个时刻的内容。 */
    @Test
    void captureRejectsRemovalBeforeReadingPersistentData() throws Exception {
        var pos = new BlockPos(-527, -15, 497);
        var chunk = level.getChunkIfLoaded(X, Z);
        when(chunk.getPos()).thenReturn(new ChunkPos(X, Z));
        FoliaRegionJournal.protect(file);
        commit(snapshot(1));
        FoliaChunkStorage.recover(file, X, Z, false);
        try (var tick = mockStatic(TickThread.class);
             var runtime = mockStatic(FoliaStorageRuntime.class);
             var copy = mockStatic(SerializableChunkData.class)) {
            tick.when(() -> TickThread.isTickThreadFor(level, pos)).thenReturn(true);
            runtime.when(() -> FoliaStorageRuntime.permitsRemoval(level, pos)).thenReturn(true);
            var failure = new IllegalStateException("原生快照捕获中断。");
            copy.when(() -> SerializableChunkData.copyOf(level, chunk)).thenAnswer(call -> {
                assertFalse(FoliaChunkStorage.beginRemoval(level, pos));
                throw failure;
            });
            assertEquals(failure, assertThrows(IllegalStateException.class,
                    () -> FoliaChunkStorage.capture(level, chunk)));
            runtime.verify(() -> FoliaStorageRuntime.fail(failure));
        }
    }

    /** 同一原格只能发布完整前后像。结果不明时连卸载与最终保存也要保留原票和旧文件。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void removalKeepsPartialStateOutOfSnapshots(boolean uncertain) throws Exception {
        var pos = new BlockPos(-527, -15, 497);
        var chunk = level.getChunkIfLoaded(X, Z);
        when(chunk.getPos()).thenReturn(new ChunkPos(X, Z));
        var previous = snapshot(1);
        try (var tick = mockStatic(TickThread.class);
             var runtime = mockStatic(FoliaStorageRuntime.class);
             var files = mockStatic(FoliaStorageFiles.class, call ->
                     call.getMethod().getName().equals("running") ? catalog : call.callRealMethod())) {
            tick.when(() -> TickThread.isTickThreadFor(level, pos)).thenReturn(true);
            runtime.when(() -> FoliaStorageRuntime.permitsRemoval(level, pos)).thenReturn(true);
            var first = request("minecraft:glass");
            var published = FoliaChunkStorage.checkpoint(level, address.unit(), first);
            finish(previous);
            published.toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertFalse(FoliaChunkStorage.beginRemoval(level, pos));
            FoliaChunkStorage.release(level, X, Z, first.token());

            var original = Files.readAllBytes(file);
            assertTrue(FoliaChunkStorage.beginRemoval(level, pos));
            assertFalse(FoliaChunkStorage.beginRemoval(level, pos));
            assertTrue(FoliaChunkStorage.defer(holder));
            assertThrows(IllegalStateException.class, () -> FoliaChunkStorage.capture(level, chunk));
            var next = request("minecraft:air");
            assertThrows(IllegalStateException.class, () -> FoliaChunkStorage.checkpoint(level, address.unit(), next));
            if (uncertain) {
                var failure = new IllegalStateException("移块后未完成交接。");
                FoliaChunkStorage.endRemoval(level, pos, failure);
                runtime.verify(() -> FoliaStorageRuntime.fail(failure));
                assertTrue(FoliaChunkStorage.defer(holder));
                assertFalse(FoliaChunkStorage.beginRemoval(level, pos));
                assertThrows(IOException.class, () -> finish(snapshot(2)));
                assertArrayEquals(original, Files.readAllBytes(file));
                return;
            }
            FoliaChunkStorage.endRemoval(level, pos, null);
            assertFalse(FoliaChunkStorage.defer(holder));
            var removed = snapshot(2);
            var section = removed.getListOrEmpty("sections").getCompoundOrEmpty(0);
            var states = section.getCompoundOrEmpty("block_states");
            var blocks = states.getLongArray("data").orElseThrow();
            blocks[17] = 0x200;
            states.putLongArray("data", blocks);
            var saved = FoliaChunkStorage.checkpoint(level, address.unit(), next);
            finish(removed);
            saved.toCompletableFuture().get(5, TimeUnit.SECONDS);
            FoliaChunkStorage.release(level, X, Z, next.token());
            assertEquals(removed, FoliaChunkStorage.read(file, X, Z).orElseThrow());
        }
    }

    /** 只有实际发过代次的位置由在线写者接管，冷读不改文件也不安装内存占用。 */
    @Test
    void pureLocationResumesAtPublishedGenerationAndRejectsMissingProtection() throws Exception {
        try (var files = mockStatic(FoliaStorageFiles.class, call ->
                call.getMethod().getName().equals("running") ? catalog : call.callRealMethod())) {
            FoliaStorageFiles.prepare(address.unit());
        }
        FoliaRegionJournal.protect(file);
        var vanilla = snapshot(1);
        vanilla.remove("teaneko:chunk_generation");
        commit(vanilla);
        assertTrue(FoliaStorageCatalog.start(server).units().isEmpty());
        FoliaChunkStorage.checkWrite(file.getParent(), X, Z, null);
        var current = snapshot(7);
        commit(current);
        var marker = file.resolveSibling(file.getFileName() + ".teaneko");
        var retained = Files.move(marker, server.resolve("retained.marker"));
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(server, false));
        assertThrows(IOException.class, () -> FoliaStorageCatalog.start(server));
        Files.move(retained, marker);
        assertTrue(FoliaStorageRecovery.open(server, false).inspect(address.unit()).isEmpty());
        FoliaChunkStorage.checkWrite(file.getParent(), X, Z, null);
        assertTrue(FoliaStorageCatalog.start(server).units().isEmpty());
        assertThrows(IOException.class, () -> FoliaChunkStorage.checkWrite(file.getParent(), X, Z, null));
        FoliaChunkStorage.checkWrite(file.getParent(), X - 1, Z, null);
        finish(snapshot(6));
        finish(vanilla);
        assertEquals(current, FoliaChunkStorage.read(file, X, Z).orElseThrow());
        try (var ignored = mockStatic(TickThread.class)) {
            var request = request("");
            var saved = FoliaChunkStorage.checkpoint(level, address.unit(), request);
            var removed = snapshot(8);
            removed.remove("sections");
            finish(removed);
            assertEquals(8, saved.toCompletableFuture().get(5, TimeUnit.SECONDS).generation());
            FoliaChunkStorage.release(level, X, Z, request.token());
            assertEquals(removed, FoliaChunkStorage.read(file, X, Z).orElseThrow());
        }
    }

    /** 仅替换进程级存档来源，各轮使用隔离的真实目录和生产登记逻辑。 */
    @Test
    void checkpointBeforeAndAfterFirstDeliveryRetainsChangedInventory() throws Exception {
        try (var ignored = mockStatic(TickThread.class);
             var files = mockStatic(FoliaStorageFiles.class, call ->
                     call.getMethod().getName().equals("running") ? catalog : call.callRealMethod())) {
            var unit = address.unit();
            var request = request("minecraft:glass");
            var first = FoliaChunkStorage.checkpoint(level, unit, request).toCompletableFuture();
            assertFalse(first.isDone());
            assertThrows(IllegalStateException.class, () -> FoliaChunkStorage.release(level, X, Z, request.token()));
            finish(snapshot(1));
            assertEquals(new FoliaChunkCheckpoint.Published(run, request.token(), unit, 1),
                    first.get(5, TimeUnit.SECONDS));
            FoliaChunkStorage.release(level, X, Z, request.token());
            var cold = FoliaStorageRecovery.open(server, false);
            assertTrue(cold.units().isEmpty());
            assertTrue(cold.inspect(unit).isEmpty());
            assertEquals(Set.of(unit), catalog.locations());
            assertTrue(FoliaStorageCatalog.start(server).units().isEmpty());

            var point = new FoliaStorageAddress.Point(address, -526, -15, 497, "minecraft:chest",
                    "teaneko:seal", UUID.randomUUID().toString(), "teaneko:receipt");
            var sample = new CompoundTag();
            sample.putInt("DataVersion", 5023);
            sample.putString("id", "minecraft:wheat");
            sample.putInt("count", 1);
            var bytes = new ByteArrayOutputStream();
            NbtIo.writeCompressed(sample, bytes);
            var delivery = new FoliaStorageRequest(catalog.archive(), run, UUID.randomUUID(), UUID.randomUUID(),
                    1, 0, point.target(), "container:" + point.seal(), "", "[1]",
                    Base64.getEncoder().encodeToString(bytes.toByteArray()),
                    List.of(new FoliaStorageRequest.Slot(0, 0, 1)));
            var before = FoliaNativeProof.before(delivery);
            var chest = new CompoundTag();
            chest.putString("id", point.type());
            chest.putInt("x", point.x());
            chest.putInt("y", point.y());
            chest.putInt("z", point.z());
            var pdc = new CompoundTag();
            pdc.putString(point.sealKey(), point.seal());
            chest.put("PublicBukkitValues", pdc);
            var items = new ListTag();
            chest.put("Items", items);
            var entities = new ListTag();
            entities.add(chest);
            var root = snapshot(2);
            root.put("block_entities", entities);
            var capture = FoliaChunkStorage.save(level, X, Z, before);
            FoliaNativeProof.stamp(root, before);
            finish(root);
            capture.toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(Set.of(unit), FoliaStorageRecovery.open(server, false).units());
            var after = FoliaNativeProof.after(before);
            sample.remove("DataVersion");
            sample.putByte("Slot", (byte) 0);
            items.add(sample);
            pdc.putLongArray(point.receiptKey(), new long[]{1});
            var apply = FoliaChunkStorage.save(level, X, Z, after);
            root.putLong("teaneko:chunk_generation", 3);
            FoliaNativeProof.stamp(root, after);
            finish(root);
            apply.toCompletableFuture().get(5, TimeUnit.SECONDS);
            FoliaChunkStorage.release(level, X, Z, after.token());
            assertEquals(after, FoliaStorageRecovery.open(server, false).inspect(unit).orElseThrow());

            items.clear();
            var next = request("minecraft:glass");
            var saved = FoliaChunkStorage.checkpoint(level, unit, next);
            FoliaChunkStorage.release(level, X, Z, request.token());
            assertTrue(FoliaChunkStorage.defer(holder));
            root.putLong("teaneko:chunk_generation", 4);
            finish(root);
            assertEquals(4, saved.toCompletableFuture().get(5, TimeUnit.SECONDS).generation());
            FoliaChunkStorage.release(level, X, Z, next.token());
            FoliaChunkStorage.release(level, X, Z, next.token());
            assertFalse(FoliaChunkStorage.defer(holder));
            var moved = FoliaStorageRecovery.open(server, false).inspect(unit).orElseThrow();
            assertEquals(after.watermark(), moved.watermark());
            assertFalse(moved.exact());
            assertEquals(root, FoliaChunkStorage.read(file, X, Z).orElseThrow());
            try (var entries = Files.list(server.resolve("teaneko-storage/units"))) {
                var registered = entries.filter(path -> path.toString().endsWith(".unit")).findFirst().orElseThrow();
                Files.move(registered, server.resolve("retained.unit"));
            }
            assertThrows(IOException.class, () -> FoliaStorageRecovery.open(server, false));
            assertThrows(IOException.class, () -> FoliaStorageCatalog.start(server));
        }
    }

    /** 同一张票跨过负高度区段边界，正式文件必须能分别证明有架待办和拆回清标。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pairChecksBothSectionsAndRawStateBeforeReleasing(boolean installed) throws Exception {
        try (var ignored = mockStatic(TickThread.class);
             var files = mockStatic(FoliaStorageFiles.class, call ->
                     call.getMethod().getName().equals("running") ? catalog : call.callRealMethod())) {
            var root = snapshot(1);
            var sections = root.getListOrEmpty("sections");
            var lower = sections.getCompoundOrEmpty(0).getCompoundOrEmpty("block_states");
            lower.getListOrEmpty("palette").add(StringTag.valueOf("minecraft:farmland"));
            var indices = lower.getLongArray("data").orElseThrow();
            indices[241] = 0x30;
            lower.putLongArray("data", indices);
            var upper = new CompoundTag();
            upper.putByte("Y", (byte) 0);
            var states = new CompoundTag();
            var palette = new ListTag();
            palette.add(StringTag.valueOf("minecraft:air"));
            palette.add(StringTag.valueOf("minecraft:light"));
            states.put("palette", palette);
            var blocks = new long[256];
            blocks[1] = installed ? 0x10 : 0;
            states.putLongArray("data", blocks);
            upper.put("block_states", states);
            sections.add(upper);
            var fields = root.getCompoundOrEmpty("ChunkBukkitValues");
            fields.putByteArray("teaneko:state", new byte[]{-1, 0, 7});
            if (installed) {
                fields.putString("teaneko:upper", "架");
                fields.putString("teaneko:pending", "待办");
            }
            var bytes = ByteBuffer.wrap(new byte[]{-1, 0, 7});
            var pair = new FoliaChunkCheckpoint.Pair(installed ? "minecraft:light" : "minecraft:air",
                    "teaneko:state", bytes);
            var request = new FoliaChunkCheckpoint(run, UUID.randomUUID(), address.id(), -527, -1, 497,
                    "minecraft:farmland", installed ? Map.of(KEY, "原文", "teaneko:upper", "架", "teaneko:pending", "待办")
                    : Map.of(KEY, "原文"), installed ? Set.of() : Set.of("teaneko:upper", "teaneko:pending"), pair);
            var saved = FoliaChunkStorage.checkpoint(level, address.unit(), request).toCompletableFuture();
            bytes.put(0, (byte) 42);
            pair.state().get();
            finish(root);
            assertEquals(1, saved.get(5, TimeUnit.SECONDS).generation());
            FoliaChunkStorage.release(level, X, Z, request.token());
            assertEquals(root, FoliaChunkStorage.read(file, X, Z).orElseThrow());
        }
    }

    /** 桥接请求不能借用邻区块同名键、重复核验同一位置或将同一份状态冒充两份。 */
    @Test
    void rejectsOverlappingOrConflictingColumns() {
        var pair = new FoliaChunkCheckpoint.Pair("minecraft:air", "teaneko:first", ByteBuffer.wrap(new byte[]{1}));
        var other = new FoliaChunkCheckpoint.Pair("minecraft:air", "teaneko:second", ByteBuffer.wrap(new byte[]{2}));
        for (var invalid : List.of(
                new FoliaChunkCheckpoint.Second(-511, -15, 497, "minecraft:glass", other),
                new FoliaChunkCheckpoint.Second(-527, -14, 497, "minecraft:air", other),
                new FoliaChunkCheckpoint.Second(-526, -15, 497, "minecraft:chest", pair))) {
            assertThrows(IllegalArgumentException.class, () -> new FoliaChunkCheckpoint(run, UUID.randomUUID(),
                    address.id(), -527, -15, 497, "minecraft:glass", Map.of(KEY, "原文"), Set.of(), pair, invalid));
        }
    }

    /** 同一代保存两处状态，第二处现场或正式回读与原票不符时不能签发整票。 */
    @ParameterizedTest
    @ValueSource(strings = {"成功", "下格", "上格", "状态", "回读"})
    void twoColumnsRequireBothImagesInOneOfficialChunk(String scenario) throws Exception {
        try (var ignored = mockStatic(TickThread.class);
             var files = mockStatic(FoliaStorageFiles.class, call -> switch (call.getMethod().getName()) {
                 case "running" -> catalog;
                 case "fail" -> null;
                 default -> call.callRealMethod();
             })) {
            var first = new FoliaChunkCheckpoint.Pair("minecraft:air", "teaneko:first",
                    ByteBuffer.wrap(new byte[]{1}));
            var second = new FoliaChunkCheckpoint.Second(-526, -15, 497,
                    scenario.equals("下格") ? "minecraft:stone" : "minecraft:chest",
                    new FoliaChunkCheckpoint.Pair(scenario.equals("上格") ? "minecraft:light" : "minecraft:air",
                            "teaneko:second", ByteBuffer.wrap(new byte[]{2})));
            var request = new FoliaChunkCheckpoint(run, UUID.randomUUID(), address.id(), -527, -15, 497,
                    "minecraft:glass", Map.of(KEY, "原文"), Set.of(OLD), first, second);
            var root = snapshot(1);
            var fields = root.getCompoundOrEmpty("ChunkBukkitValues");
            fields.putByteArray("teaneko:first", new byte[]{1});
            fields.putByteArray("teaneko:second", scenario.equals("状态") ? new byte[]{1} : new byte[]{2});
            if (scenario.equals("回读")) {
                doAnswer(call -> {
                    var wrong = root.copy();
                    wrong.getCompoundOrEmpty("ChunkBukkitValues").putByteArray("teaneko:second", new byte[]{1});
                    commit(wrong);
                    return null;
                }).when(storage).moonrise$finishWrite(eq(X), eq(Z), any());
            }
            var saved = FoliaChunkStorage.checkpoint(level, address.unit(), request).toCompletableFuture();
            if (scenario.equals("成功")) {
                finish(root);
                assertEquals(1, saved.get(5, TimeUnit.SECONDS).generation());
                assertEquals(root, FoliaChunkStorage.read(file, X, Z).orElseThrow());
            } else {
                var cause = assertThrows(IOException.class, () -> finish(root));
                assertEquals(cause, assertThrows(ExecutionException.class,
                        () -> saved.get(5, TimeUnit.SECONDS)).getCause());
                files.verify(() -> FoliaStorageFiles.fail(cause));
                assertEquals(scenario.equals("回读"), Files.exists(file));
            }
            FoliaChunkStorage.release(level, X, Z, request.token());
            assertEquals(!scenario.equals("成功"), FoliaChunkStorage.defer(holder));
            verify(holder).save(false);
            verify(holder.scheduler.chunkHolderManager).removeTicketAtLevel(any(), eq(X), eq(Z), anyInt(),
                    eq(request.token()));
        }
    }

    /** 对同一笔票逐项破坏应核验的字段，未发布的失败票可归还，故障区块不再开放普通写入。 */
    @ParameterizedTest
    @ValueSource(strings = {"承载", "原文", "类型", "残留", "上格载体", "状态原字节", "状态类型"})
    void mismatchNeverPublishes(String error) throws Exception {
        try (var ignored = mockStatic(TickThread.class); var files = mockStatic(FoliaStorageFiles.class)) {
            var pair = new FoliaChunkCheckpoint.Pair(error.equals("上格载体") ? "minecraft:light" : "minecraft:air",
                    "teaneko:state", ByteBuffer.wrap(new byte[]{7, -1}));
            var check = new FoliaChunkCheckpoint(run, UUID.randomUUID(), address.id(), -527, -15, 497,
                    error.equals("承载") ? "minecraft:stone" : "minecraft:glass", Map.of(KEY, "原文"), Set.of(OLD), pair);
            var future = FoliaChunkStorage.checkpoint(level, address.unit(), check).toCompletableFuture();
            var root = snapshot(1);
            var fields = root.getCompoundOrEmpty("ChunkBukkitValues");
            fields.putByteArray("teaneko:state", new byte[]{7, -1});
            switch (error) {
                case "原文" -> fields.putString(KEY, "原文 ");
                case "类型" -> fields.putInt(KEY, 42);
                case "残留" -> fields.putInt(OLD, 1);
                case "状态原字节" -> fields.putByteArray("teaneko:state", new byte[]{7, 0});
                case "状态类型" -> fields.putIntArray("teaneko:state", new int[]{7, -1});
            }
            var cause = assertThrows(IOException.class, () -> finish(root));
            assertEquals(cause, assertThrows(ExecutionException.class,
                    () -> future.get(5, TimeUnit.SECONDS)).getCause());
            files.verify(() -> FoliaStorageFiles.fail(cause));
            FoliaChunkStorage.release(level, X, Z, check.token());
            verify(holder.scheduler.chunkHolderManager).removeTicketAtLevel(any(), eq(X), eq(Z), anyInt(),
                    eq(check.token()));
            assertTrue(FoliaChunkStorage.defer(holder));
            assertTrue(Files.notExists(file));
        }
    }

    /** holder 同步拒绝时调用方还没有接到阶段，引导必须自己归还本次保留的区块。 */
    @Test
    void skippedSaveReturnsOnlyItsPinBeforeThrowing() {
        try (var ignored = mockStatic(TickThread.class); var files = mockStatic(FoliaStorageFiles.class)) {
            doReturn(null).when(holder).save(false);
            var check = request("minecraft:glass");
            var cause = assertThrows(IllegalStateException.class,
                    () -> FoliaChunkStorage.checkpoint(level, address.unit(), check));
            files.verify(() -> FoliaStorageFiles.fail(cause));
            verify(holder.scheduler.chunkHolderManager).removeTicketAtLevel(any(), eq(X), eq(Z), anyInt(),
                    eq(check.token()));
            assertTrue(FoliaChunkStorage.defer(holder));
            assertTrue(Files.notExists(file));
        }
    }

    /** 模拟正确的待写快照被底层错误替换，正式路径未复读一致时不得签发成功凭据。 */
    @Test
    void rejectsDifferentOfficialPayload() throws Exception {
        try (var ignored = mockStatic(TickThread.class);
             var files = mockStatic(FoliaStorageFiles.class, call -> switch (call.getMethod().getName()) {
                 case "running" -> catalog;
                 case "fail" -> null;
                 default -> call.callRealMethod();
             })) {
            doAnswer(call -> {
                var wrong = snapshot(1);
                wrong.getCompoundOrEmpty("ChunkBukkitValues").putString(KEY, "未发布的旧值");
                commit(wrong);
                return null;
            }).when(storage).moonrise$finishWrite(eq(X), eq(Z), any());
            var check = request("minecraft:glass");
            var future = FoliaChunkStorage.checkpoint(level, address.unit(), check).toCompletableFuture();
            var cause = assertThrows(IOException.class, () -> finish(snapshot(1)));
            assertEquals(cause, assertThrows(ExecutionException.class,
                    () -> future.get(5, TimeUnit.SECONDS)).getCause());
            files.verify(() -> FoliaStorageFiles.fail(cause));
            FoliaChunkStorage.release(level, X, Z, check.token());
            FoliaRegionJournal.verify(file);
        }
    }
}
