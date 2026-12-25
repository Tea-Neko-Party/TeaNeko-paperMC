package org.zexnocs.folia.storage.player;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.server.players.NameAndId;
import net.minecraft.world.level.storage.PlayerDataStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.folia.storage.FoliaNativeProof;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 在可控的原生磁盘队列中穿插自动保存、断线和旧操作，核对正式文件与两个阶段的实际发布顺序。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaPlayerWriterTest {
    // 第 2 槽空堆与单件石头的固定原生槽表，独立于当前编码器生成。
    private static final String EMPTY = "AQECAAAAAA==";
    private static final String STONE = "AQECAAAAAQoAAAABAAJpZAgAD21pbmVjcmFmdDpzdG9uZQ==";
    private static final String RECEIPT = "teaneko:workshop/player_receipt";
    private final UUID player = UUID.randomUUID();
    private final UUID archive = UUID.randomUUID();
    private final UUID run = UUID.randomUUID();
    private final UUID op = UUID.randomUUID();
    private final UUID token = UUID.randomUUID();
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    @TempDir
    Path directory;

    @Test
    void ordinaryAndDisconnectCapturesCannotOvertakeEitherCheckpoint() throws Exception {
        var path = directory.resolve(player + ".dat");
        var previous = fact(false, 1, 0, UUID.randomUUID());
        var before = fact(false, 2, 0, token);
        var after = fact(true, 2, 0, token);
        var initial = snapshot(false);
        initial.putLong(FoliaPlayerStorage.GENERATION, 1);
        FoliaNativeProof.stamp(initial, previous);
        NbtIo.writeCompressed(initial, path);

        var writer = new FoliaPlayerWriter(path, player, 1, previous, tasks::addLast);
        writer.entity = 7;
        var priorAuto = writer.enqueue(snapshot(false), null);
        writer.reserve(7, before);
        var baseline = writer.enqueue(snapshot(false), before);
        assertThrows(IllegalStateException.class, () -> writer.begin(7, token, new int[]{2}));
        assertEquals(1, tasks.size());
        tasks.removeFirst().run();
        priorAuto.get(3, TimeUnit.SECONDS);
        assertFalse(baseline.isDone());
        FoliaNativeProof.verify(FoliaPlayerStorage.read(path, false).orElseThrow(), previous);
        tasks.removeFirst().run();
        baseline.get(3, TimeUnit.SECONDS);
        FoliaNativeProof.verify(FoliaPlayerStorage.read(path, true).orElseThrow(), before);

        assertThrows(IllegalStateException.class, () -> writer.begin(8, token, new int[]{2}));
        assertThrows(IllegalStateException.class, () -> writer.begin(7, UUID.randomUUID(), new int[]{2}));
        writer.begin(7, token, new int[]{2});
        writer.mutated = writer.mutation.execute(() -> {
            writer.mutation.claim(2);
            return true;
        });
        writer.mutation = null;
        assertThrows(IllegalStateException.class, () -> writer.begin(7, token, new int[]{2}));
        assertThrows(IllegalStateException.class, () -> writer.reserve(7, fact(true, 3, 0, token)));
        assertThrows(IllegalStateException.class, () -> writer.reserve(7, fact(true, 2, 0, UUID.randomUUID())));
        writer.reserve(7, after);
        var applied = writer.enqueue(snapshot(true), after);
        var disconnect = writer.enqueue(snapshot(true), null);
        writer.entity = 0;
        assertThrows(IllegalStateException.class, () -> writer.checkLogin(path));
        tasks.removeFirst().run();
        applied.get(3, TimeUnit.SECONDS);
        writer.token = null;
        assertThrows(IllegalStateException.class, () -> writer.checkLogin(path));
        tasks.removeFirst().run();
        disconnect.get(3, TimeUnit.SECONDS);
        assertDoesNotThrow(() -> writer.checkLogin(path));
        var saved = FoliaPlayerStorage.read(path, true).orElseThrow();
        assertEquals(5, FoliaPlayerStorage.generation(saved));
        FoliaNativeProof.verify(saved, after);
        var earlier = saved.copy();
        earlier.putLong(FoliaPlayerStorage.GENERATION, 4);
        assertThrows(IOException.class, () -> writer.checkLoaded(path, Optional.of(earlier)));
    }

    @Test
    void ordinarySaveAfterDeathKeepsTheCommitButDoesNotRestoreDroppedItems() throws Exception {
        var path = directory.resolve(player + ".dat");
        var after = fact(true, 1, 0, token);
        var inventory = snapshot(true);
        inventory.putLong(FoliaPlayerStorage.GENERATION, 2);
        FoliaNativeProof.stamp(inventory, after);
        NbtIo.writeCompressed(inventory, path);
        var writer = new FoliaPlayerWriter(path, player, 2, after, tasks::addLast);
        writer.entity = 7;
        var actions = new FoliaPlayerActions();
        var drops = new ArrayList<CompoundTag>();
        inventory.putFloat("Health", 0);
        actions.defer(FoliaPlayerActions.Kind.DEATH, () -> {
            var items = inventory.getList("Inventory").orElseThrow();
            drops.add(items.getCompound(0).orElseThrow());
            items.clear();
        });
        assertTrue(actions.dying());
        FoliaNativeProof.verify(FoliaPlayerStorage.read(path, false).orElseThrow(), after);
        actions.resume(() -> writer.enqueue(inventory.copy(), null));
        writer.entity = 0;
        assertThrows(IllegalStateException.class, () -> writer.checkLogin(path));
        tasks.removeFirst().run();
        writer.completion().get(3, TimeUnit.SECONDS);
        var saved = FoliaPlayerStorage.read(path, false).orElseThrow();
        assertEquals(3, FoliaPlayerStorage.generation(saved));
        writer.checkLoaded(path, Optional.of(saved));
        var proof = FoliaNativeProof.read(saved).orElseThrow();
        assertEquals(after.opId(), proof.opId());
        assertEquals(after.watermark(), proof.watermark());
        assertFalse(proof.exact());
        assertEquals(0F, saved.getFloatOr("Health", -1));
        assertTrue(saved.getList("Inventory").orElseThrow().isEmpty());
        assertEquals(1, drops.size());
        assertEquals("minecraft:stone", drops.getFirst().getStringOr("id", ""));
    }

    @Test
    void refusesReplayedSequenceStaleWatermarkAndWrongEntityBeforeCapture() {
        var path = directory.resolve(player + ".dat");
        var previous = fact(true, 3, 2, UUID.randomUUID());
        var writer = new FoliaPlayerWriter(path, player, 5, previous, tasks::addLast);
        writer.entity = 12;
        assertThrows(IllegalStateException.class, () -> writer.reserve(12, fact(false, 3, 2, token)));
        assertThrows(IllegalStateException.class, () -> writer.reserve(12, fact(false, 4, 2, token)));
        assertThrows(IllegalStateException.class, () -> writer.reserve(11, fact(false, 4, 3, token)));
        writer.reserve(12, fact(false, 4, 3, token));
        assertThrows(IllegalStateException.class, () -> writer.reserve(12, fact(false, 5, 3, UUID.randomUUID())));
    }

    @Test
    void offlineReadPreservesLegacyAndRequiresBothGenerationAndProof() throws IOException {
        var path = directory.resolve(player + ".dat");
        var legacy = snapshot(false);
        NbtIo.writeCompressed(legacy, path);
        assertEquals(legacy, FoliaPlayerStorage.read(path, false).orElseThrow());
        var checkpoint = fact(false, 1, 0, token);
        FoliaNativeProof.stamp(legacy, checkpoint);
        NbtIo.writeCompressed(legacy, path);
        assertThrows(IOException.class, () -> FoliaPlayerStorage.read(path, true));
        legacy.putLong(FoliaPlayerStorage.GENERATION, 1);
        NbtIo.writeCompressed(legacy, path);
        assertEquals(legacy, FoliaPlayerStorage.read(path, false).orElseThrow());
        assertFalse(FoliaPlayerStorage.managed(player));
        FoliaPlayerStorage.recover(path, false);
        assertTrue(FoliaPlayerStorage.managed(player));
    }

    @Test
    void firstRegistrationWithoutAFileDoesNotLoadBackupOrInheritAnOfflineName() throws IOException {
        var path = directory.resolve(player + ".dat");
        var storage = mock(PlayerDataStorage.class);
        when(storage.getPlayerDir()).thenReturn(directory.toFile());
        var loads = new ArrayList<Optional<CompoundTag>>();
        var profile = new NameAndId(player, "TeaNeko");
        FoliaPlayerStorage.recover(path, false);
        NbtIo.writeCompressed(snapshot(false), directory.resolve(player + ".dat_old"));
        FoliaPlayerStorage.login(storage, profile, loads::add);
        assertEquals(1, loads.size());
        assertTrue(loads.getFirst().isEmpty());
        var offline = UUIDUtil.createOfflinePlayerUUID("OtherPlayer");
        FoliaPlayerStorage.recover(directory.resolve(offline + ".dat"), false);
        var renamed = new NameAndId(UUID.randomUUID(), "OtherPlayer");
        assertThrows(UncheckedIOException.class, () -> FoliaPlayerStorage.login(storage, renamed, loads::add));
        assertEquals(1, loads.size());
    }

    /** 两份可独立解码、代次相同的原生文件也不能交换已持有的独占票。 */
    @Test
    void protectedLoginRejectsAnotherCheckpointAtTheSameGeneration() throws IOException {
        var path = directory.resolve(player + ".dat");
        var storage = mock(PlayerDataStorage.class);
        when(storage.getPlayerDir()).thenReturn(directory.toFile());
        var profile = new NameAndId(player, "TeaNeko");
        var original = snapshot(false);
        original.putLong(FoliaPlayerStorage.GENERATION, 5);
        FoliaNativeProof.stamp(original, fact(false, 2, 0, token));
        NbtIo.writeCompressed(original, path);
        FoliaPlayerStorage.recover(path, false);
        var swapped = original.copy();
        FoliaNativeProof.stamp(swapped, fact(false, 2, 0, UUID.randomUUID()));
        NbtIo.writeCompressed(swapped, path);
        var loads = new ArrayList<Optional<CompoundTag>>();
        assertThrows(UncheckedIOException.class, () -> FoliaPlayerStorage.login(storage, profile, loads::add));
        assertTrue(loads.isEmpty());
        var next = original.copy();
        next.putLong(FoliaPlayerStorage.GENERATION, 6);
        var disk = new FoliaPlayerDisk(directory, player);
        assertThrows(IOException.class, () -> disk.publish(next, 5, fact(false, 2, 0, token)));
        assertTrue(Files.notExists(directory.resolve(player + ".dat_old")));
        assertEquals(swapped, FoliaPlayerStorage.read(path, false).orElseThrow());
    }

    @Test
    void protectedLoginRejectsMissingOrOlderPrimaryEvenWhenBackupIsReadable() throws IOException {
        var path = directory.resolve(player + ".dat");
        var storage = mock(PlayerDataStorage.class);
        when(storage.getPlayerDir()).thenReturn(directory.toFile());
        var profile = new NameAndId(player, "TeaNeko");
        var loads = new ArrayList<Optional<CompoundTag>>();
        var original = snapshot(false);
        original.putLong(FoliaPlayerStorage.GENERATION, 5);
        FoliaNativeProof.stamp(original, fact(false, 2, 0, token));
        NbtIo.writeCompressed(original, path);
        FoliaPlayerStorage.recover(path, false);
        FoliaPlayerStorage.login(storage, profile, loads::add);
        assertEquals(original, loads.getFirst().orElseThrow());
        Files.move(path, directory.resolve(player + ".dat_old"));
        assertThrows(UncheckedIOException.class, () -> FoliaPlayerStorage.login(storage, profile, loads::add));
        original.putLong(FoliaPlayerStorage.GENERATION, 4);
        NbtIo.writeCompressed(original, path);
        assertThrows(UncheckedIOException.class, () -> FoliaPlayerStorage.login(storage, profile, loads::add));
        assertEquals(1, loads.size());
    }

    private FoliaStorageFact fact(boolean applied, long sequence, long previous, UUID ticket) {
        var unit = "p1|" + player + "|world/players/data/" + player + ".dat";
        return new FoliaStorageFact(archive, run, op, ticket, sequence, previous, unit, "player:" + player,
                unit + "#" + RECEIPT, "", op.toString(), applied, sequence * 2 + (applied ? 1 : 0),
                EMPTY, STONE, true);
    }

    private CompoundTag snapshot(boolean delivered) {
        var root = new CompoundTag();
        root.putInt("DataVersion", 5023);
        root.store("UUID", UUIDUtil.CODEC, player);
        var inventory = new ListTag();
        if (delivered) {
            var item = new CompoundTag();
            item.putByte("Slot", (byte) 2);
            item.putString("id", "minecraft:stone");
            item.putInt("count", 1);
            inventory.add(item);
            var pdc = new CompoundTag();
            pdc.putString(RECEIPT, op.toString());
            root.put("BukkitValues", pdc);
        }
        root.put("Inventory", inventory);
        return root;
    }
}
