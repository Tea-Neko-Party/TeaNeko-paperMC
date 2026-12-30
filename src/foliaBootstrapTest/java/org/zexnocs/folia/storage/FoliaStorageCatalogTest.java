package org.zexnocs.folia.storage;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.ItemStackWithSlot;
import net.minecraft.world.entity.EntityEquipment;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerEquipment;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.storage.TagValueOutput;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageRecovery;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 从停写工具的服务发现入口验证世代、冷读、物理重做准入和不可覆盖的绑定凭据。
 * 使用独立目录，不安装运行中的原版写者。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class FoliaStorageCatalogTest {
    @Test
    void probeAndUnregisteredLaunchDoNotCreateAGeneration(@TempDir Path root) throws IOException {
        var fresh = FoliaStorageRecovery.probe(root);
        assertNull(fresh.archive());
        assertFalse(fresh.redo());
        assertThrows(IOException.class, () -> FoliaStorageCatalog.start(root));
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, true));
        assertFalse(Files.exists(root.resolve("teaneko-storage")));
        var id = FoliaStorageRecovery.initialize(root);
        assertEquals(id, FoliaStorageRecovery.initialize(root));
        assertEquals(id, FoliaStorageCatalog.start(root).archive());
        assertEquals(id, FoliaStorageRecovery.open(root, false).archive());
        var registered = FoliaStorageRecovery.probe(root);
        assertEquals(id, registered.archive());
        assertNotEquals(fresh.digest(), registered.digest());
        assertEquals(registered, FoliaStorageRecovery.probe(root));
        var units = root.resolve("teaneko-storage/units");
        var partial = Files.writeString(units.resolve(".pending-1.tmp"), "未发布的登记");
        assertTrue(FoliaStorageRecovery.open(root, false).units().isEmpty());
        assertNotEquals(registered.digest(), FoliaStorageRecovery.probe(root).digest());
        var inconsistent = Files.move(partial, units.resolve("unexpected.unit"));
        assertThrows(IOException.class, () -> FoliaStorageRecovery.initialize(root));
        assertThrows(IOException.class, () -> FoliaStorageCatalog.start(root));
        assertEquals("未发布的登记", Files.readString(inconsistent));
    }

    /** 同时竞争相同和不同的原文，胜出的一方可重复发布，另一方必须保留原件。 */
    @Test
    void concurrentCredentialsCanOnlyPublishOneOriginal(@TempDir Path root) throws Exception {
        var folder = Files.createDirectories(root.resolve("plugins/TeaNekoMC")).toRealPath();
        var target = folder.resolve("workshop-initial-v2.json");
        var start = new CountDownLatch(1);
        var bodies = List.of("{\"ticket\":1}", "{\"ticket\":2}");
        var results = new ArrayList<Future<IOException>>();
        var failures = new ArrayList<IOException>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 16; i++) {
                var content = bodies.get(i % 2).getBytes(StandardCharsets.UTF_8);
                results.add(executor.submit(() -> {
                    assertTrue(start.await(5, TimeUnit.SECONDS));
                    try {
                        FoliaStorageRecovery.publishOnce(target, content);
                        return null;
                    } catch (IOException failure) {
                        return failure;
                    }
                }));
            }
            start.countDown();
            for (var result : results) {
                failures.add(result.get(10, TimeUnit.SECONDS));
            }
        }
        var winner = Files.readString(target);
        assertTrue(bodies.contains(winner));
        for (int i = 0; i < failures.size(); i++) {
            var failure = failures.get(i);
            if (bodies.get(i % 2).equals(winner)) {
                if (failure != null) {
                    throw failure;
                }
            } else if (failure == null || !"持久登记内容冲突，保留原有凭据。".equals(failure.getMessage())) {
                throw new AssertionError("不同原文须明确报内容冲突，不能把其他存储异常计为拒绝。", failure);
            }
        }
        var original = Files.readAllBytes(target);
        FoliaStorageRecovery.publishOnce(target, original);
        assertThrows(IOException.class, () -> FoliaStorageRecovery.publishOnce(target, new byte[]{1}));
        assertArrayEquals(original, Files.readAllBytes(target));
        try (var items = Files.list(folder)) {
            assertEquals(List.of(target), items.toList());
        }
    }

    @Test
    void refusesForeignDirectoryUnexpectedFileTypeAndNonFile(@TempDir Path root) throws IOException {
        var folder = Files.createDirectories(root.resolve("plugins/TeaNekoMC")).toRealPath();
        var bytes = "{}".getBytes(StandardCharsets.UTF_8);
        var occupied = Files.createDirectory(folder.resolve("workshop-bound-v2.json"));
        for (var path : List.of(folder.resolve("application-prod.properties"), folder.getParent().resolve("other.json"),
                folder.resolve("nested/name.json"), occupied)) {
            assertThrows(IOException.class, () -> FoliaStorageRecovery.publishOnce(path, bytes));
        }
        assertThrows(IOException.class, () -> FoliaStorageFiles.credential(root.resolve("other"),
                folder.resolve("workshop-initial-v2.json"), bytes));
        assertTrue(Files.isDirectory(occupied));
    }

    /** 按持久格式独立制作一份单元登记，避免在停写进程中初始化服务器写者。 */
    private static void register(Path root, UUID archive, String unit, String suffix) throws Exception {
        var bytes = (archive + "\n" + unit + "\n").getBytes(StandardCharsets.UTF_8);
        var name = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        Files.write(root.resolve("teaneko-storage/units").resolve(name + suffix), bytes);
    }

    @Test
    void playerColdReadChecksTypedComponentsInventoryAndPhysicalGeneration(@TempDir Path root) throws Exception {
        var archive = FoliaStorageRecovery.initialize(root);
        var player = UUID.randomUUID();
        var address = new FoliaStorageAddress(player, "", 0, 0, "world/players/data/" + player + ".dat");
        var point = new FoliaStorageAddress.Point(address, 0, 0, 0, "", "", "", "teaneko:workshop/player_receipt");
        var file = address.file(root);
        Files.createDirectories(file.getParent());
        register(root, archive, address.unit(), ".unit");
        assertThrows(IOException.class, () -> FoliaStorageRecovery.initialize(root));
        var snapshot = FoliaStorageRecovery.open(root, false);
        assertTrue(snapshot.inspect(address.unit()).isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> snapshot.units().clear());

        var op = UUID.randomUUID();
        var item = new CompoundTag();
        item.putInt("DataVersion", 5023);
        item.putString("id", "minecraft:wheat");
        item.putInt("count", 1);
        var components = new CompoundTag();
        components.putInt("minecraft:max_damage", 2);
        item.put("components", components);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(item, bytes);
        var request = new FoliaStorageRequest(archive, UUID.randomUUID(), op, UUID.randomUUID(), 9, 7,
                point.target(), "player:" + player, "", op.toString(),
                Base64.getEncoder().encodeToString(bytes.toByteArray()),
                List.of(new FoliaStorageRequest.Slot(1, 0, 64), new FoliaStorageRequest.Slot(35, 0, 7)));
        var before = FoliaNativeProof.before(request);
        var tag = new CompoundTag();
        tag.putInt("DataVersion", 5023);
        tag.putIntArray("UUID", UUIDUtil.uuidToIntArray(player));
        tag.putLong("TeaNekoPlayerGeneration", 30);
        var inventory = new ListTag();
        tag.put("Inventory", inventory);
        FoliaNativeProof.stamp(tag, before);
        NbtIo.writeCompressed(tag, file);
        var original = FoliaStorageRecovery.probe(root);
        var proof = FoliaStorageRecovery.open(root, false).inspect(address.unit()).orElseThrow();
        assertEquals(before, proof);
        assertEquals(7, proof.watermark());

        var after = FoliaNativeProof.after(before);
        tag.putLong("TeaNekoPlayerGeneration", 31);
        item.remove("DataVersion");
        var receipt = new CompoundTag();
        receipt.putString(point.receiptKey(), op.toString());
        tag.put("BukkitValues", receipt);
        for (var slot : request.slots().reversed()) {
            var placed = item.copy();
            placed.putByte("Slot", (byte) slot.index());
            placed.putInt("count", slot.after());
            inventory.add(placed);
        }
        FoliaNativeProof.stamp(tag, after);
        NbtIo.writeCompressed(tag, file);
        var committed = FoliaStorageRecovery.probe(root);
        assertNotEquals(original.digest(), committed.digest());
        assertEquals(after, FoliaStorageRecovery.open(root, true).inspect(address.unit()).orElseThrow());
        assertEquals(committed, FoliaStorageRecovery.probe(root));

        var changed = (CompoundTag) inventory.getFirst();
        changed.getCompoundOrEmpty("components").putByte("minecraft:max_damage", (byte) 2);
        tag.putLong("TeaNekoPlayerGeneration", 32);
        NbtIo.writeCompressed(tag, file);
        var moved = FoliaStorageRecovery.open(root, false).inspect(address.unit()).orElseThrow();
        assertFalse(moved.exact());
        assertEquals(9, moved.watermark());
        tag.remove("TeaNekoPlayerGeneration");
        NbtIo.writeCompressed(tag, file);
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, false));
        tag.putLong("TeaNekoPlayerGeneration", 32);
        tag.getCompoundOrEmpty("teaneko:storage").putByteArray("sha256", new byte[32]);
        NbtIo.writeCompressed(tag, file);
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, true));
    }

    /** 单件原位换品既要核对组件，也要证明另一储物槽确实按计划交付或扣料。 */
    @ParameterizedTest
    @ValueSource(strings = {"整批", "双槽", "按量"})
    void playerExchangeColdReadBindsEverySampleEvenWhenCountsAreUnchanged(String mode, @TempDir Path root)
            throws Exception {
        boolean counted = mode.equals("按量");
        boolean consume = !mode.equals("整批");
        var archive = FoliaStorageRecovery.initialize(root);
        var player = UUID.randomUUID();
        var address = new FoliaStorageAddress(player, "", 0, 0, "world/players/data/" + player + ".dat");
        var point = new FoliaStorageAddress.Point(address, 0, 0, 0, "", "", "", "teaneko:workshop/player_receipt");
        var file = address.file(root);
        Files.createDirectories(file.getParent());
        register(root, archive, address.unit(), ".unit");
        var op = UUID.randomUUID();
        var sealed = seed(1);
        var ordinary = seed(2);
        var second = counted ? sealed.copy() : seed(3);
        byte index = (byte) (counted ? 1 : consume ? 8 : 9);
        var request = new FoliaStorageRequest(archive, UUID.randomUUID(), op, UUID.randomUUID(), 1, 0,
                point.target(), "player:" + player, "", op.toString(), "",
                List.of(new FoliaStorageRequest.Slot(index, counted ? 2 : 1, 1, encoded(sealed), encoded(ordinary)),
                        new FoliaStorageRequest.Slot(2, consume ? 2 : 0, 1, consume ? encoded(second) : "",
                                encoded(second))), counted ? 3 : 0);
        var before = FoliaNativeProof.before(request);
        var tag = new CompoundTag();
        tag.putInt("DataVersion", 5023);
        tag.putIntArray("UUID", UUIDUtil.uuidToIntArray(player));
        tag.putLong("TeaNekoPlayerGeneration", 1);
        var inventory = new ListTag();
        if (counted) {
            sealed.putInt("count", 2);
        }
        sealed.putByte("Slot", index);
        inventory.add(sealed);
        second.putByte("Slot", (byte) 2);
        if (consume) {
            second.putInt("count", 2);
            inventory.add(second);
        }
        tag.put("Inventory", inventory);
        FoliaNativeProof.stamp(tag, before);
        NbtIo.writeCompressed(tag, file);
        assertEquals(before, FoliaStorageRecovery.open(root, false).inspect(address.unit()).orElseThrow());

        var after = FoliaNativeProof.after(before);
        var receipt = new CompoundTag();
        receipt.putString(point.receiptKey(), op.toString());
        tag.put("BukkitValues", receipt);
        tag.putLong("TeaNekoPlayerGeneration", 2);
        ordinary.putByte("Slot", index);
        if (consume) {
            inventory.set(0, ordinary);
        } else {
            inventory.add(second);
        }
        FoliaNativeProof.stamp(tag, after);
        NbtIo.writeCompressed(tag, file);
        assertFalse(FoliaStorageRecovery.open(root, false).inspect(address.unit()).orElseThrow().exact());

        if (consume) {
            second.putInt("count", 1);
        } else {
            inventory.set(0, ordinary);
        }
        NbtIo.writeCompressed(tag, file);
        assertEquals(after, FoliaStorageRecovery.open(root, false).inspect(address.unit()).orElseThrow());
        ordinary.putByte("Slot", (byte) 2);
        second.putByte("Slot", index);
        NbtIo.writeCompressed(tag, file);
        assertFalse(FoliaStorageRecovery.open(root, false).inspect(address.unit()).orElseThrow().exact());
    }

    /** 用 #31 背包与装备的两个独立编码器验证单手扣空、双手扣件和只改一手的中断现场。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void offhandProofRequiresExactEquipmentAndEveryParticipatingHand(boolean both, @TempDir Path root)
            throws Exception {
        var registries = FoliaTestRegistries.REGISTRIES;
        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var archive = FoliaStorageRecovery.initialize(root);
        var player = UUID.randomUUID();
        var address = new FoliaStorageAddress(player, "", 0, 0, "world/players/data/" + player + ".dat");
        var point = new FoliaStorageAddress.Point(address, 0, 0, 0, "", "", "", "teaneko:workshop/player_receipt");
        var file = address.file(root);
        Files.createDirectories(file.getParent());
        register(root, archive, address.unit(), ".unit");
        var owner = mock(Player.class);
        var equipment = new PlayerEquipment(owner);
        var inventory = new Inventory(owner, equipment);
        when(owner.getInventory()).thenReturn(inventory);
        inventory.setSelectedSlot(7);
        var off = new ItemStack(Items.OAK_FENCE_GATE);
        var main = new ItemStack(Items.STICK);
        var rack = encoded((CompoundTag) ItemStack.CODEC.encodeStart(ops, off).getOrThrow());
        var wand = encoded((CompoundTag) ItemStack.CODEC.encodeStart(ops, main).getOrThrow());
        var slots = both ? List.of(new FoliaStorageRequest.Slot(40, 2, 1, rack, rack),
                new FoliaStorageRequest.Slot(7, 1, 0, wand, "")) : List.of(new FoliaStorageRequest.Slot(40, 1, 0));
        var op = UUID.randomUUID();
        var request = new FoliaStorageRequest(archive, UUID.randomUUID(), op, UUID.randomUUID(), 1, 0,
                point.target(), "player:" + player, "", op.toString(), both ? "" : rack, slots);
        var before = FoliaNativeProof.before(request);
        var after = FoliaNativeProof.after(before);
        inventory.setItem(40, off.copyWithCount(both ? 2 : 1));
        if (both) {
            inventory.setItem(7, main);
        }
        var problems = new ProblemReporter.Collector();
        for (var fact : List.of(before, after)) {
            if (fact.applied()) {
                inventory.setItem(40, both ? off : ItemStack.EMPTY);
            }
            var output = TagValueOutput.createWithContext(problems, registries);
            inventory.save(output.list("Inventory", ItemStackWithSlot.CODEC));
            if (!equipment.isEmpty()) {
                output.store("equipment", EntityEquipment.CODEC, equipment);
            }
            var tag = output.buildResult();
            tag.putInt("DataVersion", 5023);
            tag.putIntArray("UUID", UUIDUtil.uuidToIntArray(player));
            tag.putLong("TeaNekoPlayerGeneration", fact.generation());
            if (fact.applied()) {
                var receipt = new CompoundTag();
                receipt.putString(point.receiptKey(), op.toString());
                tag.put("BukkitValues", receipt);
            }
            FoliaNativeProof.stamp(tag, fact);
            if (both && fact.applied()) {
                NbtIo.writeCompressed(tag, file);
                assertFalse(FoliaStorageRecovery.open(root, false).inspect(address.unit()).orElseThrow().exact());
                inventory.setItem(7, ItemStack.EMPTY);
                inventory.save(output.list("Inventory", ItemStackWithSlot.CODEC));
            }
            assertTrue(problems.isEmpty(), problems::getReport);
            NbtIo.writeCompressed(tag, file);
            assertEquals(fact, FoliaStorageRecovery.open(root, fact.applied()).inspect(address.unit()).orElseThrow());
            tag.putString("equipment", "损坏的装备表");
            assertThrows(IOException.class, () -> FoliaNativeProof.read(tag));
        }
    }

    /** 只有主手一换一后紧跟一个按原品样减一的储物槽，才允许第二个输入。 */
    @Test
    void exchangeDoesNotAuthorizeOtherReverseSlotChanges() {
        var id = UUID.randomUUID();
        var target = new FoliaStorageRequest.Target("player/" + id, "test:receipt");
        var hand = new FoliaStorageRequest.Slot(7, 1, 1, "a", "b");
        var cost = new FoliaStorageRequest.Slot(35, 2, 1, "c", "c");
        var replacement = new FoliaStorageRequest.Slot(7, 2, 1, "a", "b");
        var partial = new FoliaStorageRequest.Slot(35, 2, 1, "a", "a");
        for (var invalid : List.of(List.of(replacement, cost), List.of(replacement, replacement),
                List.of(partial, replacement), List.of(replacement),
                List.of(replacement, new FoliaStorageRequest.Slot(8, 0, 1, "", "b"), partial))) {
            assertThrows(IllegalArgumentException.class, () -> new FoliaStorageRequest(id, id, id, id, 1, 0,
                    target, "player:" + id, "", id.toString(), "", invalid, 3));
        }
        for (var slots : List.of(List.of(cost, hand), List.of(new FoliaStorageRequest.Slot(9, 1, 1, "a", "b"), cost),
                List.of(hand, new FoliaStorageRequest.Slot(35, 2, 0, "c", "")),
                List.of(hand, new FoliaStorageRequest.Slot(35, 2, 1, "c", "d")),
                List.of(hand, cost, new FoliaStorageRequest.Slot(1, 0, 1, "", "b")))) {
            assertThrows(IllegalArgumentException.class, () -> new FoliaStorageRequest(id, id, id, id, 1, 0,
                    target, "player:" + id, "", id.toString(), "", slots));
        }
    }

    /** 普通批量换物不能夹带副手，不允许将其他槽、换品或额外扣件伪装为双手计划。 */
    @Test
    void offhandIsRestrictedToTheOwnersSingleOrPairedOneItemDebit() throws IOException {
        var player = UUID.randomUUID();
        var address = new FoliaStorageAddress(player, "", 0, 0, "world/players/data/" + player + ".dat");
        var target = new FoliaStorageAddress.Point(address, 0, 0, 0, "", "", "", "test:receipt").target();
        var off = new FoliaStorageRequest.Slot(40, 2, 1, "a", "a");
        var main = new FoliaStorageRequest.Slot(8, 1, 0, "b", "");
        for (var slots : List.of(List.of(main, off), List.of(off), List.of(off, main, main),
                List.of(off, new FoliaStorageRequest.Slot(9, 1, 0, "b", "")),
                List.of(off, new FoliaStorageRequest.Slot(8, 2, 0, "b", "")),
                List.of(off, new FoliaStorageRequest.Slot(8, 2, 1, "b", "c")))) {
            assertThrows(IllegalArgumentException.class, () -> new FoliaStorageRequest(player, player, player,
                    player, 1, 0, target, "player:" + player, "", "proof", "", slots));
        }
        var single = List.of(new FoliaStorageRequest.Slot(40, 1, 0));
        var wrong = new FoliaStorageRequest(player, player, player, player, 1, 0, target,
                "player:" + UUID.randomUUID(), "", "proof", encoded(seed(1)), single);
        assertThrows(IOException.class, () -> FoliaNativeProof.before(wrong));
        assertThrows(IllegalArgumentException.class, () -> new FoliaStorageRequest(player, player, player, player,
                1, 0, target, "container:" + player, "", "proof", "sample", single));
    }

    private static CompoundTag seed(int identity) {
        var item = new CompoundTag();
        item.putString("id", "minecraft:wheat_seeds");
        item.putInt("count", 1);
        var components = new CompoundTag();
        var data = new CompoundTag();
        data.putInt("identity", identity);
        components.put("minecraft:custom_data", data);
        item.put("components", components);
        return item;
    }

    private static String encoded(CompoundTag item) throws IOException {
        var single = item.copy();
        single.putInt("DataVersion", 5023);
        var bytes = new ByteArrayOutputStream();
        NbtIo.writeCompressed(single, bytes);
        return Base64.getEncoder().encodeToString(bytes.toByteArray());
    }

    /** 确认尚未注册业务单元的物理位置也受检查，且未获授权的探查不会修补坏头。 */
    @Test
    void probeSeesRedoAndExternalNeighboursBeforeAnyHeaderDecode(@TempDir Path root) throws Exception {
        var archive = FoliaStorageRecovery.initialize(root);
        var address = new FoliaStorageAddress(UUID.randomUUID(), "minecraft:overworld", -33, 31,
                "world/dimensions/minecraft/overworld/region/r.-2.0.mca");
        var file = address.file(root);
        var metadata = address.metadata(file);
        Files.createDirectories(metadata.getParent());
        Files.createDirectories(file.getParent());
        var world = new CompoundTag();
        world.putInt("DataVersion", 5023);
        var data = new CompoundTag();
        data.putIntArray("uuid", UUIDUtil.uuidToIntArray(address.id()));
        world.put("data", data);
        NbtIo.writeCompressed(world, metadata);
        register(root, archive, address.unit(), ".location");
        assertTrue(FoliaStorageRecovery.open(root, false).units().isEmpty());
        Files.createFile(file);
        var empty = FoliaStorageRecovery.probe(root);
        assertTrue(FoliaStorageRecovery.open(root, false).inspect(address.unit()).isEmpty());
        assertTrue(FoliaStorageRecovery.open(root, true).inspect(address.unit()).isEmpty());
        assertTrue(FoliaStorageCatalog.start(root).inspect(address.unit()).isEmpty());
        assertEquals(empty, FoliaStorageRecovery.probe(root));
        FoliaChunkStorage.checkWrite(file.getParent(), address.chunkX(), address.chunkZ(), null);
        var marker = Files.createFile(file.resolveSibling("r.-2.0.mca.teaneko"));
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, false));
        assertThrows(IOException.class, () -> FoliaStorageCatalog.start(root));
        Files.move(marker, root.resolve("invalid-marker"));
        Files.write(file, new byte[]{3, 2, 1});
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, true));
        assertThrows(IOException.class, () -> FoliaStorageCatalog.start(root));
        var prior = FoliaStorageRecovery.probe(root);
        Files.write(file.resolveSibling("c.-65.31.mcc"), new byte[]{1});
        assertEquals(prior, FoliaStorageRecovery.probe(root));
        Files.write(file.resolveSibling("c.-64.31.mcc"), new byte[]{2});
        assertNotEquals(prior, FoliaStorageRecovery.probe(root));
        var redo = Files.write(file.resolveSibling("r.-2.0.mca.teaneko.redo"), new byte[]{4});
        var raw = FoliaStorageRecovery.probe(root);
        assertTrue(raw.redo());
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, false));
        assertThrows(IOException.class, () -> FoliaStorageCatalog.start(root));
        assertEquals(raw, FoliaStorageRecovery.probe(root));
        assertArrayEquals(new byte[]{3, 2, 1}, Files.readAllBytes(file));
        assertArrayEquals(new byte[]{4}, Files.readAllBytes(redo));
        Files.move(redo, root.resolve("invalid-redo"));
        Files.write(file, new byte[0]);
        data.putIntArray("uuid", UUIDUtil.uuidToIntArray(UUID.randomUUID()));
        NbtIo.writeCompressed(world, metadata);
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, true));
        data.putIntArray("uuid", UUIDUtil.uuidToIntArray(address.id()));
        NbtIo.writeCompressed(world, metadata);
        register(root, archive, address.unit(), ".unit");
        assertThrows(IOException.class, () -> FoliaStorageRecovery.open(root, false));
        assertThrows(IOException.class, () -> FoliaStorageCatalog.start(root));
    }
}
