package org.zexnocs.folia.storage.region;

import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.storage.RegionBitmap;
import net.minecraft.world.level.chunk.storage.RegionFile;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;
import net.minecraft.world.level.chunk.storage.RegionStorageInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.Arrays;

import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 以原生扇区分配表、实际磁盘格式和 #31 区块读者核对共享头、外置切换及重复恢复。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaRegionJournalTest {
    private static final int EXTERNAL = 255 * 4096 + 1;
    private final Path file;
    private final Path marker;
    private final Path redo;
    private final Path staged;
    private final Path external;
    private final RegionBitmap sectors = new RegionBitmap();
    private final ByteBuffer header = ByteBuffer.allocateDirect(8192);

    FoliaRegionJournalTest(@TempDir Path directory) {
        file = directory.resolve("r.-1.0.mca");
        marker = directory.resolve("r.-1.0.mca.teaneko");
        redo = directory.resolve("r.-1.0.mca.teaneko.redo");
        staged = directory.resolve("r.-1.0.mca.teaneko.mcc.tmp");
        external = directory.resolve("c.-1.0.mcc");
        sectors.force(0, 2);
    }

    @Test
    void activatesOpenFileAndOnlyReleasesOldSectorsAfterCommit() throws IOException {
        FoliaRegionJournal.recover(file);
        assertThrows(IOException.class, () -> FoliaRegionJournal.verify(file));
        assertFalse(Files.exists(file));
        var journal = open();
        try (var channel = journal.channel()) {
            assertFalse(journal.write(-1, 0, sectors, data(9, 1)));
            FoliaRegionJournal.protect(file);
            FoliaRegionJournal.protect(file);
            assertThrows(IOException.class, () -> FoliaRegionJournal.recover(file));
            assertThrows(IOException.class, journal::checkNativeRepair);
            assertTrue(journal.write(-1, 0, sectors, data(EXTERNAL - 1, 2)));
            assertEquals(255, header.getInt(31 * 4) & 255);
            assertTrue(journal.write(-2, 0, sectors, data(9, 3)));
            assertEquals(257, header.getInt(30 * 4) >>> 8);
            assertTrue(journal.write(-1, 0, sectors, data(EXTERNAL, 4)));
            assertTrue(Files.exists(external));
            assertEquals(258, header.getInt(31 * 4) >>> 8);
            assertTrue(journal.write(-1, 0, sectors, data(9, 5)));
            assertFalse(Files.exists(external));
            assertEquals(2, header.getInt(31 * 4) >>> 8);
            assertTrue(journal.write(-2, 0, sectors, null));
            assertFalse(sectors.getUsed().contains(257));
            assertEquals(0, header.getInt(30 * 4));
            FoliaRegionJournal.verify(file);
            assertTrue(channel.isOpen());
        } finally {
            journal.detach();
        }
        FoliaRegionJournal.recover(file);
        assertEquals(5, read(-1));
    }

    @Test
    void repeatsRecoveryAtOldPartialAndNewHeadersWithoutRevertingNeighbour() throws IOException {
        FoliaRegionJournal.protect(file);
        var journal = open();
        byte[] before;
        byte[] old;
        try (var channel = journal.channel()) {
            journal.write(-2, 0, sectors, data(9, 9));
            old = Files.readAllBytes(marker);
            before = Files.readAllBytes(file);
            journal.write(-1, 0, sectors, data(9, 11));
            assertTrue(channel.isOpen());
        } finally {
            journal.detach();
        }
        // 首次原生关闭会在末尾补齐整扇区，先完成这一正常动作再逐字节比较。
        assertEquals(9, read(-2));
        var committed = Files.readAllBytes(file);
        for (int bytes : new int[]{0, 4096, 8192}) {
            // 持久新扇区和待重做记录，分别停在写头前、两页之间和新头已完整时。
            Files.move(marker, redo);
            Files.write(marker, old);
            try (var channel = FileChannel.open(file, WRITE)) {
                channel.write(ByteBuffer.wrap(before, bytes, 8192 - bytes), bytes);
            }
            var interrupted = Files.readAllBytes(file);
            assertThrows(IOException.class, () -> FoliaRegionJournal.verify(file));
            assertArrayEquals(interrupted, Files.readAllBytes(file));
            FoliaRegionJournal.recover(file);
            FoliaRegionJournal.recover(file);
            assertFalse(Files.exists(redo));
            assertArrayEquals(committed, Files.readAllBytes(file));
            assertEquals(11, read(-1));
            assertEquals(9, read(-2));
        }
    }

    @Test
    void resumesExternalReplacementOnEitherSideOfRename() throws IOException {
        FoliaRegionJournal.protect(file);
        var journal = open();
        byte[] old;
        byte[] previous;
        byte[] oldHeader;
        try (var channel = journal.channel()) {
            journal.write(-1, 0, sectors, data(EXTERNAL, 12));
            previous = Files.readAllBytes(external);
            old = Files.readAllBytes(marker);
            oldHeader = Files.readAllBytes(file);
            journal.write(-1, 0, sectors, data(EXTERNAL, 13));
            assertTrue(channel.isOpen());
        } finally {
            journal.detach();
        }
        for (boolean renamed : new boolean[]{false, true}) {
            Files.move(marker, redo);
            Files.write(marker, old);
            try (var channel = FileChannel.open(file, WRITE)) {
                channel.write(ByteBuffer.wrap(oldHeader, 0, 8192), 0);
            }
            if (!renamed) {
                Files.move(external, staged);
                Files.write(external, previous);
            }
            FoliaRegionJournal.recover(file);
            FoliaRegionJournal.verify(file);
            FoliaRegionJournal.recover(file);
            assertFalse(Files.exists(staged));
            assertEquals(13, read(-1));
        }
    }

    @Test
    void rejectsDamagedRecordForeignHeaderAndCorruptPayloadWithoutRepairing() throws IOException {
        FoliaRegionJournal.protect(file);
        var old = Files.readAllBytes(marker);
        var journal = open();
        try (var channel = journal.channel()) {
            journal.write(-1, 0, sectors, data(EXTERNAL, 15));
            assertTrue(channel.isOpen());
        } finally {
            journal.detach();
        }
        Files.move(marker, redo);
        Files.write(marker, old);
        var valid = Files.readAllBytes(redo);
        Files.write(redo, Arrays.copyOf(valid, valid.length - 1));
        assertThrows(IOException.class, () -> FoliaRegionJournal.recover(file));
        Files.write(redo, valid);
        var bytes = Files.readAllBytes(file);
        bytes[1] = (byte) 7;
        Files.write(file, bytes);
        assertThrows(IOException.class, () -> FoliaRegionJournal.recover(file));
        assertArrayEquals(bytes, Files.readAllBytes(file));
        bytes[1] = 0;
        Files.write(file, bytes);
        Files.write(external, new byte[EXTERNAL - 5]);
        assertThrows(IOException.class, () -> FoliaRegionJournal.recover(file));
        assertArrayEquals(bytes, Files.readAllBytes(file));
        assertArrayEquals(old, Files.readAllBytes(marker));
        assertArrayEquals(valid, Files.readAllBytes(redo));
    }

    @Test
    void emptyNativeWriteCannotBecomeADeletion() throws IOException {
        FoliaRegionJournal.protect(file);
        var journal = open();
        try (var channel = journal.channel()) {
            journal.write(-1, 0, sectors, data(9, 14));
            assertThrows(IOException.class, () -> journal.write(-1, 0, sectors, ByteBuffer.allocate(0)));
            assertTrue(channel.isOpen());
        } finally {
            journal.detach();
        }
        FoliaRegionJournal.verify(file);
        assertEquals(14, read(-1));
    }

    @Test
    void publicationFailurePreservesPriorDataAndStopsFurtherAccess() throws IOException {
        FoliaRegionJournal.protect(file);
        var journal = open();
        try (var channel = journal.channel()) {
            journal.write(-1, 0, sectors, data(9, 16));
            Files.createDirectory(marker.resolveSibling(marker.getFileName() + ".tmp"));
            assertThrows(IOException.class, () -> journal.write(-1, 0, sectors, data(EXTERNAL, 17)));
            assertThrows(IOException.class, () -> journal.write(-2, 0, sectors, data(9, 18)));
            assertThrows(IOException.class, journal::checkReadable);
            assertTrue(channel.isOpen());
        } finally {
            journal.detach();
        }
        assertFalse(Files.exists(redo));
        FoliaRegionJournal.recover(file);
        assertEquals(16, read(-1));
        assertFalse(Files.exists(external));
    }

    private FoliaRegionJournal open() throws IOException {
        var options = new OpenOption[]{CREATE, READ, WRITE};
        var journal = FoliaRegionJournal.open(this, file, file.getParent(), header, options);
        journal.ready();
        return journal;
    }

    private static ByteBuffer data(int size, int value) {
        return ByteBuffer.allocate(size).putInt(size - 4).put((byte) 3).putInt(value).rewind();
    }

    private int read(int x) throws IOException {
        var info = new RegionStorageInfo("world", null, "chunk");
        try (var region = new RegionFile(info, file, file.getParent(), RegionFileVersion.VERSION_NONE, false);
             var input = region.getChunkDataInputStream(new ChunkPos(x, 0))) {
            return input.readInt();
        }
    }
}
