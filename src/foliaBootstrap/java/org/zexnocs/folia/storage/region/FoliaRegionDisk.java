package org.zexnocs.folia.storage.region;

import org.jspecify.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Arrays;
import java.util.BitSet;
import java.util.UUID;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.TRUNCATE_EXISTING;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * 单个区域文件的持久提交记录。常驻记录保存上次完整文件头，待重做记录保存新头并绑定上次摘要。
 * 原生写者或离线恢复者独占文件，借用其通道，不在此处关闭。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaRegionDisk {
    static final int SECTOR = 4096;
    private static final int HEADER = SECTOR * 2;
    private static final int MAGIC = 0x544e5201;
    private static final int HASH = 32;
    private static final int SIZE = 6 * Integer.BYTES + 3 * Long.BYTES + 3 * HASH + HEADER;
    private final Path file;
    private final Path marker;
    private final Path redo;
    private final Path staged;
    private final FileChannel channel;
    private final int regionX;
    private final int regionZ;
    private Commit current;

    /**
     * 文件名决定外置区块坐标，不从重做记录读取任意路径。
     */
    FoliaRegionDisk(Path file, FileChannel channel) throws IOException {
        this.file = file;
        this.channel = channel;
        marker = file.resolveSibling(file.getFileName() + ".teaneko");
        redo = file.resolveSibling(file.getFileName() + ".teaneko.redo");
        staged = file.resolveSibling(file.getFileName() + ".teaneko.mcc.tmp");
        var parts = file.getFileName().toString().split("\\.");
        if (parts.length != 4 || !"r".equals(parts[0]) || !"mca".equals(parts[3])) {
            throw new IOException("无效的区域文件名：" + file);
        }
        try {
            regionX = Integer.parseInt(parts[1]);
            regionZ = Integer.parseInt(parts[2]);
        } catch (NumberFormatException e) {
            throw new IOException("无法解析区域坐标：" + file, e);
        }
    }

    /** 首次登记前验证现有扇区、外置文件和持久头，空区域只初始化空头。 */
    void initialize(@Nullable ByteBuffer header) throws IOException {
        if (channel.size() == 0) {
            write(channel, ByteBuffer.allocate(HEADER), 0);
        }
        var actual = read(channel, HEADER, 0);
        if (header != null && !actual.equals(header.duplicate().clear())) {
            throw new IOException("首笔保护时区域头与内存不符：" + file);
        }
        var used = new BitSet();
        var size = channel.size();
        for (int slot = 0; slot < SECTOR / Integer.BYTES; slot++) {
            int location = actual.getInt(slot * Integer.BYTES);
            if (location == 0) {
                continue;
            }
            int sector = location >>> 8;
            long offset = (long) sector * SECTOR;
            var prefix = read(channel, 5, offset);
            long length = prefix.getInt() + 4L;
            int count = (int) ((length + SECTOR - 1) / SECTOR);
            int nextUsed = used.nextSetBit(sector);
            if (sector < 2 || length < 5 || offset + length > size || Math.min(count, 255) != (location & 255)
                    || nextUsed >= 0 && nextUsed < sector + count) {
                throw new IOException("区域文件存在无效或重叠扇区：" + file + "，格 " + slot);
            }
            used.set(sector, sector + count);
            if (prefix.get() < 0) {
                try (var external = FileChannel.open(external(slot), WRITE, NOFOLLOW_LINKS)) {
                    if (length != 5 || external.size() == 0) {
                        throw new IOException("区块外置数据无效：" + external(slot));
                    }
                    external.force(true);
                }
            }
        }
        channel.force(true);
        current = new Commit(UUID.randomUUID(), 0, -1, 0, 0, new byte[HASH], new byte[HASH], actual, new byte[HASH]);
        publish(current, marker);
    }

    /** 冷读先核对所属世代、上一代头和完整新数据。未发布临时文件永远不参与裁定。 */
    void restore(boolean repair) throws IOException {
        current = load(marker);
        var actual = read(channel, HEADER, 0);
        if (Files.notExists(redo, NOFOLLOW_LINKS)) {
            if (!current.header.equals(actual)) {
                throw new IOException("受保护区域文件头失配且无重做记录：" + file);
            }
            if (current.sequence > 0) {
                verifyPayload(current, false);
            }
            return;
        }
        if (!repair) {
            throw new IOException("区域文件仍有待重做记录：" + file);
        }
        var next = load(redo);
        if (!current.epoch.equals(next.epoch) || current.sequence + 1 != next.sequence
                || !Arrays.equals(current.checksum, next.previous) || next.slot < 0 || next.slot >= 1024) {
            throw new IOException("待重做记录与区域世代或写入序号不符：" + file);
        }
        // 断电可将本格的位置和时间戳撕开，其他格或第三种内容不属于这次写入。
        for (int i = 0; i < HEADER; i++) {
            byte old = current.header.get(i);
            byte updated = next.header.get(i);
            if ((old != updated && (i % SECTOR) / Integer.BYTES != next.slot)
                    || (actual.get(i) != old && actual.get(i) != updated)) {
                throw new IOException("待恢复区域文件包含其他写入：" + file + "，字节 " + i);
            }
        }
        boolean pending = verifyPayload(next, true);
        syncDirectory(file.getParent());
        finish(next, pending);
    }

    /** 原版对 255 扇区的旧数据以实际长度为准，释放时保持相同口径。 */
    int sectorCount(int location) throws IOException {
        int count = location & 255;
        if (count == 255) {
            int length = read(channel, 4, (long) (location >>> 8) * SECTOR).getInt();
            count = (int) ((length + 4L + SECTOR - 1) / SECTOR);
        }
        return count;
    }

    /** 检查原生内存头与盘上当前提交一致，再把本次变更写入未占用的扇区。 */
    void commit(int x, int z, ByteBuffer header, int location, ByteBuffer data) throws IOException {
        if ((x >> 5) != regionX || (z >> 5) != regionZ || !current.header.equals(header.duplicate().clear())
                || !current.header.equals(read(channel, HEADER, 0)) || !Files.notExists(redo, NOFOLLOW_LINKS)) {
            throw new IOException("区域文件、原生头或待重做状态不符合写入条件：" + file);
        }
        int slot = (x & 31) + (z & 31) * 32;
        int externalSize = 0;
        var digest = sha256();
        if (location != 0) {
            int start = location >>> 8;
            int end = start + (location & 255);
            for (int i = 0; i < SECTOR; i += Integer.BYTES) {
                int occupied = current.header.getInt(i);
                int first = occupied >>> 8;
                if (first < end && occupied != 0 && first + sectorCount(occupied) > start) {
                    throw new IOException("新扇区与在用数据重叠：" + file + "，格 " + i / Integer.BYTES);
                }
            }
            if (data.remaining() > 255 * SECTOR) {
                var payload = data.slice(5, data.remaining() - 5);
                externalSize = payload.remaining();
                data = ByteBuffer.allocate(5).putInt(1).put((byte) (data.get(4) | 128)).flip();
                digest.update(data.duplicate());
                digest.update(payload.duplicate());
                store(staged, payload);
                syncDirectory(file.getParent());
            } else {
                digest.update(data.duplicate());
            }
            write(channel, data.duplicate(), (long) start * SECTOR);
            channel.force(true);
        }
        var updated = ByteBuffer.allocate(HEADER).put(current.header.duplicate()).flip();
        updated.putInt(slot * Integer.BYTES, location);
        updated.putInt(SECTOR + slot * Integer.BYTES, (int) Instant.now().getEpochSecond());
        var next = new Commit(current.epoch, current.sequence + 1, slot, data.remaining(), externalSize,
                current.checksum, digest.digest(), updated, new byte[HASH]);
        verifyPayload(next, true);
        publish(next, redo);
        finish(next, externalSize > 0);
        header.duplicate().clear().put(updated.duplicate());
    }

    /** 发布前验证全部新数据。恢复时已完成原子改名的外置文件须在正式路径验证。 */
    private boolean verifyPayload(Commit next, boolean allowStaged) throws IOException {
        var target = external(next.slot);
        int location = next.header.getInt(next.slot * Integer.BYTES);
        var digest = sha256();
        if (location != 0) {
            if (next.length < 5 || next.length > (location & 255) * SECTOR || (location >>> 8) < 2) {
                throw new IOException("待恢复扇区范围不合法：" + file);
            }
            digest.update(read(channel, next.length, (long) (location >>> 8) * SECTOR));
        }
        boolean pending = allowStaged && next.external > 0 && !Files.notExists(staged, NOFOLLOW_LINKS);
        if (next.external > 0) {
            try (var input = FileChannel.open(pending ? staged : target, READ, NOFOLLOW_LINKS)) {
                if (input.size() != next.external) {
                    throw new IOException("外置区块长度不符：" + target);
                }
                var block = ByteBuffer.allocate(65536);
                while (input.read(block) > 0) {
                    digest.update(block.flip());
                    block.clear();
                }
            }
        }
        if (!Arrays.equals(digest.digest(), next.payload)) {
            throw new IOException("待写入区域数据校验失败：" + file + "，格 " + next.slot);
        }
        return pending;
    }

    /** 只在已发布重做的保护下替换外置数据、重写共享头并清理旧数据。再次中断可从头执行。 */
    private void finish(Commit next, boolean pending) throws IOException {
        var target = external(next.slot);
        if (pending) {
            Files.move(staged, target, ATOMIC_MOVE, REPLACE_EXISTING);
            syncDirectory(file.getParent());
        }
        write(channel, next.header.duplicate(), 0);
        channel.force(true);
        if (!next.header.equals(read(channel, HEADER, 0))) {
            throw new IOException("区域文件头回读失败：" + file);
        }
        if (next.external == 0 && Files.deleteIfExists(target)) {
            syncDirectory(file.getParent());
        }
        Files.move(redo, marker, ATOMIC_MOVE, REPLACE_EXISTING);
        syncDirectory(file.getParent());
        current = next;
    }

    private Path external(int slot) {
        return file.resolveSibling("c." + (regionX * 32 + slot % 32) + "." + (regionZ * 32 + slot / 32) + ".mcc");
    }

    /** 发布先完成同目录临时文件，再原子替换，序号与全头均在摘要内。 */
    private void publish(Commit commit, Path destination) throws IOException {
        var data = ByteBuffer.allocate(SIZE);
        data.putInt(MAGIC).putInt(regionX).putInt(regionZ);
        data.putLong(commit.epoch.getMostSignificantBits()).putLong(commit.epoch.getLeastSignificantBits());
        data.putLong(commit.sequence).putInt(commit.slot).putInt(commit.length).putInt(commit.external);
        data.put(commit.previous).put(commit.payload).put(commit.header.duplicate());
        var digest = sha256();
        digest.update(data.duplicate().flip());
        data.put(digest.digest()).flip();
        data.get(SIZE - HASH, commit.checksum);
        var temporary = marker.resolveSibling(marker.getFileName() + ".tmp");
        store(temporary, data.duplicate());
        try (var input = FileChannel.open(temporary, READ, NOFOLLOW_LINKS)) {
            if (!data.equals(read(input, SIZE, 0))) {
                throw new IOException("区域文件提交记录写入不完整：" + file);
            }
        }
        Files.move(temporary, destination, ATOMIC_MOVE, REPLACE_EXISTING);
        syncDirectory(file.getParent());
    }

    /** 检验定长格式与摘要后才允许使用记录中的长度和坐标。 */
    private Commit load(Path path) throws IOException {
        try (var input = FileChannel.open(path, READ, NOFOLLOW_LINKS)) {
            var data = read(input, SIZE, 0);
            var hash = new byte[HASH];
            data.get(SIZE - HASH, hash);
            var digest = sha256();
            digest.update(data.slice(0, SIZE - HASH));
            if (input.size() != SIZE || !Arrays.equals(hash, digest.digest()) || data.getInt() != MAGIC
                    || data.getInt() != regionX || data.getInt() != regionZ) {
                throw new IOException("区域文件提交记录损坏或坐标不符：" + path);
            }
            var epoch = new UUID(data.getLong(), data.getLong());
            long sequence = data.getLong();
            int slot = data.getInt();
            int length = data.getInt();
            int external = data.getInt();
            var previous = new byte[HASH];
            var payload = new byte[HASH];
            data.get(previous).get(payload);
            return new Commit(epoch, sequence, slot, length, external, previous, payload,
                    data.slice(data.position(), HEADER), hash);
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("缺少 SHA-256 摘要实现", e);
        }
    }

    /** 临时文件可重复使用，必须在原写入通道关闭前同步数据与长度。 */
    private static void store(Path path, ByteBuffer bytes) throws IOException {
        try (var out = FileChannel.open(path, CREATE, WRITE, TRUNCATE_EXISTING, NOFOLLOW_LINKS)) {
            write(out, bytes, 0);
            out.force(true);
        }
    }

    /** 原生通道同时供区块读者使用，所有读写均指定绝对偏移并处理短读写。 */
    private static ByteBuffer read(FileChannel channel, int length, long offset) throws IOException {
        var data = ByteBuffer.allocate(length);
        while (data.hasRemaining()) {
            if (channel.read(data, offset + data.position()) <= 0) {
                throw new IOException("区域文件读取不完整，偏移 " + (offset + data.position()));
            }
        }
        return data.flip();
    }

    private static void write(FileChannel channel, ByteBuffer data, long offset) throws IOException {
        while (data.hasRemaining()) {
            int count = channel.write(data, offset);
            if (count <= 0) {
                throw new IOException("区域文件写入未前进，偏移 " + offset);
            }
            offset += count;
        }
    }

    /** Linux 必须兑现目录同步。Windows 的标准文件提供器不支持目录通道，只用于功能验证。 */
    static void syncDirectory(Path directory) throws IOException {
        if (File.separatorChar != '\\') {
            try (var channel = FileChannel.open(directory, READ)) {
                channel.force(true);
            }
        }
    }

    /**
     * 每次记录指向唯一上一条提交，完整物理数据摘要同时覆盖外置文件。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Commit(UUID epoch, long sequence, int slot, int length, int external,
                          byte[] previous, byte[] payload, ByteBuffer header, byte[] checksum) {
    }
}
