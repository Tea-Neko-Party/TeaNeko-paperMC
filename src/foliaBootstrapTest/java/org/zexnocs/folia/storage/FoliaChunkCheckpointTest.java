package org.zexnocs.folia.storage;

import ca.spottedleaf.moonrise.common.util.TickThread;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController;
import ca.spottedleaf.moonrise.patches.chunk_system.io.MoonriseRegionFileIO.RegionDataController.WriteData;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkHolderManager;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.ChunkTaskScheduler;
import ca.spottedleaf.moonrise.patches.chunk_system.scheduling.NewChunkHolder;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.RegionBitmap;
import net.minecraft.world.level.chunk.storage.RegionFileStorage;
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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

/**
 * 以可控的 Region 和队列回调驱动实际检查点及交付保存，全程使用真实位置登记、区域日志和冷读。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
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
                Map.of(KEY, "原文"), Set.of(OLD));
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

    /** 对同一笔票逐项破坏应核验的字段，未发布的失败票可归还，故障区块不再开放普通写入。 */
    @ParameterizedTest
    @ValueSource(strings = {"承载", "原文", "类型", "残留"})
    void mismatchNeverPublishes(String error) throws Exception {
        try (var ignored = mockStatic(TickThread.class); var files = mockStatic(FoliaStorageFiles.class)) {
            var check = request(error.equals("承载") ? "minecraft:stone" : "");
            var future = FoliaChunkStorage.checkpoint(level, address.unit(), check).toCompletableFuture();
            var root = snapshot(1);
            var fields = root.getCompoundOrEmpty("ChunkBukkitValues");
            switch (error) {
                case "原文" -> fields.putString(KEY, "原文 ");
                case "类型" -> fields.putInt(KEY, 42);
                case "残留" -> fields.putInt(OLD, 1);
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
