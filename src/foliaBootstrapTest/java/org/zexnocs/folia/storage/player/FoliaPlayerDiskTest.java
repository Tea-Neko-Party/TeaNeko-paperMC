package org.zexnocs.folia.storage.player;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 用真实压缩 NBT 和独立临时目录验证玩家文件发布、冷读及旧档拒绝。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaPlayerDiskTest {
    @TempDir
    Path directory;

    private final UUID player = UUID.randomUUID();

    @Test
    void publishesWholeNativeFileAndNeverPromotesAnUnpublishedSnapshot() throws IOException {
        var disk = new FoliaPlayerDisk(directory, player);
        var path = directory.resolve(player + ".dat");
        assertTrue(FoliaPlayerStorage.read(path, false).isEmpty());
        var before = snapshot(player, 1, 5);
        assertEquals(before, disk.publish(before, 0, null));
        var after = snapshot(player, 2, 6);
        NbtIo.writeCompressed(after, directory.resolve(player + "-pending.dat.tmp"));
        assertEquals(before, disk.recover(true).orElseThrow());
        assertEquals(after, disk.publish(after, 1, null));
        assertEquals(after, disk.recover(false).orElseThrow());
        assertThrows(IOException.class, () -> FoliaPlayerStorage.read(path, false));
        assertEquals(after, NbtIo.readCompressed(path, NbtAccounter.unlimitedHeap()));
        assertEquals(before, NbtIo.readCompressed(directory.resolve(player + ".dat_old"), NbtAccounter.unlimitedHeap()));
        assertThrows(IOException.class, () -> disk.publish(before, 0, null));
        assertThrows(IOException.class, () -> disk.publish(snapshot(player, 4, 7), 2, null));
        assertEquals(after, disk.recover(false).orElseThrow());
    }

    @Test
    void refusesWrongIdentityAndRetainsPreviousFileOnFailure() throws IOException {
        var disk = new FoliaPlayerDisk(directory, player);
        var before = snapshot(player, 1, 32);
        disk.publish(before, 0, null);
        assertThrows(IOException.class, () -> disk.publish(snapshot(UUID.randomUUID(), 2, 31), 1, null));
        assertEquals(before, disk.recover(false).orElseThrow());
        assertThrows(IOException.class, () -> FoliaPlayerStorage.read(directory.resolve(player + ".dat_old"), false));
    }

    @Test
    void refusesCorruptPrimaryEvenWithValidBackupAndCompleteTemporaryFile() throws IOException {
        var disk = new FoliaPlayerDisk(directory, player);
        disk.publish(snapshot(player, 1, 3), 0, null);
        disk.publish(snapshot(player, 2, 2), 1, null);
        var file = directory.resolve(player + ".dat");
        var bytes = Files.readAllBytes(file);
        Files.write(directory.resolve(player + "-copy.dat.tmp"), bytes);
        Files.write(file, Arrays.copyOf(bytes, bytes.length - 3));
        assertThrows(IOException.class, () -> disk.recover(false));
        assertThrows(IOException.class, () -> disk.recover(true));
        assertThrows(IOException.class, () -> disk.publish(snapshot(player, 3, 1), 2, null));
        assertEquals(bytes.length - 3, Files.size(file));
    }

    @Test
    void missingPublishedGenerationCannotBeRecreatedByALateSave() throws IOException {
        var disk = new FoliaPlayerDisk(directory, player);
        NbtIo.writeCompressed(snapshot(player, 1, 2), directory.resolve(player + ".dat_old"));
        assertThrows(IOException.class, () -> disk.publish(snapshot(player, 2, 3), 1, null));
        assertTrue(Files.notExists(directory.resolve(player + ".dat")));
        var invalid = snapshot(player, 1, 1);
        invalid.putInt(FoliaPlayerStorage.GENERATION, 1);
        assertThrows(IOException.class, () -> disk.publish(invalid, 0, null));
    }

    /** 保留有类型的组件、原生储物槽和非背包数据，不能只检查件数。 */
    private static CompoundTag snapshot(UUID player, long generation, int count) {
        var root = new CompoundTag();
        root.store("UUID", UUIDUtil.CODEC, player);
        root.putInt("DataVersion", 5023);
        root.putLong(FoliaPlayerStorage.GENERATION, generation);
        root.putFloat("Health", 17.5F);
        var pdc = new CompoundTag();
        pdc.putString("teaneko:workshop/player_receipt", UUID.randomUUID().toString());
        root.put("BukkitValues", pdc);
        var inventory = new ListTag();
        var item = new CompoundTag();
        item.putByte("Slot", (byte) 35);
        item.putString("id", "minecraft:stone");
        item.putInt("count", count);
        var data = new CompoundTag();
        data.putByteArray("bytes", new byte[]{3, 2, 1});
        data.putLong("serial", 123456789012L);
        var components = new CompoundTag();
        components.put("minecraft:custom_data", data);
        item.put("components", components);
        inventory.add(item);
        root.put("Inventory", inventory);
        return root;
    }
}
