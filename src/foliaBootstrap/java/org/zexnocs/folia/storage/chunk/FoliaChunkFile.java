package org.zexnocs.folia.storage.chunk;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntTag;
import net.minecraft.nbt.NbtException;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.ReportedNbtException;
import net.minecraft.world.level.chunk.storage.RegionFileVersion;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;

/**
 * 以原版存储目录及绝对区块坐标定位一个保存单元。只在 Moonrise 文件队列内或离线独占时复读正式入口，
 * 避免 RegionFile 构造、自动修档、缓存和未发布的内存快照影响核验。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record FoliaChunkFile(Path folder, int x, int z) {
    private static final int SECTOR = 4096;

    FoliaChunkFile {
        folder = folder.toAbsolutePath().normalize();
    }

    Path path() {
        return folder.resolve("r." + (x >> 5) + "." + (z >> 5) + ".mca");
    }

    /**
     * 只有确知文件或槽位从未保存时才返回空。外置数据必须从同目录的正式文件读取。
     *
     * @return 正式路径解压出的原版区块
     * @throws IOException 头、扇区、压缩方式、外置数据或坐标无效
     */
    @Nullable CompoundTag read() throws IOException {
        var file = path();
        if (Files.notExists(file, NOFOLLOW_LINKS)) {
            return null;
        }
        try (var channel = FileChannel.open(file, READ, NOFOLLOW_LINKS)) {
            int slot = (x & 31) | ((z & 31) << 5);
            int location = read(channel, slot * Integer.BYTES, Integer.BYTES).getInt();
            if (channel.size() < 2 * SECTOR) {
                throw new IOException("区块所在的区域文件头不完整：" + file);
            }
            if (location == 0) {
                return null;
            }
            long offset = (long) (location >>> 8) * SECTOR;
            var prefix = read(channel, offset, 5);
            int length = prefix.getInt();
            int format = Byte.toUnsignedInt(prefix.get());
            boolean external = (format & 128) != 0;
            var version = RegionFileVersion.fromId(format & 127);
            long sectors = (length + 4L + SECTOR - 1) / SECTOR;
            if (offset < 2 * SECTOR || length < 1 || offset + 4 + length > channel.size()
                    || Math.min(255, sectors) != (location & 255) || external != (length == 1)
                    || version == null || version == RegionFileVersion.VERSION_CUSTOM) {
                throw new IOException("区块的扇区或压缩方式无效：" + this);
            }
            try (InputStream raw = external
                    ? Files.newInputStream(folder.resolve("c." + x + "." + z + ".mcc"), READ, NOFOLLOW_LINKS)
                    : new ByteArrayInputStream(read(channel, offset + 5, length - 1).array());
                 var input = new DataInputStream(version.wrap(raw))) {
                var tag = NbtIo.read(input);
                if (input.read() != -1 || !IntTag.valueOf(x).equals(tag.get("xPos"))
                        || !IntTag.valueOf(z).equals(tag.get("zPos"))) {
                    throw new IOException("区块坐标不符或内容存在尾随数据：" + this);
                }
                return tag;
            } catch (NbtException | ReportedNbtException error) {
                throw new IOException("正式区块的原版 NBT 无法解码：" + this, error);
            }
        }
    }

    /** 每次从指定偏移完整读取，拒绝截断扇区。 */
    private static ByteBuffer read(FileChannel channel, long offset, int size) throws IOException {
        var data = ByteBuffer.allocate(size);
        while (data.hasRemaining()) {
            if (channel.read(data, offset + data.position()) <= 0) {
                throw new IOException("区域文件在偏移 " + (offset + data.position()) + " 处截断。");
            }
        }
        return data.flip();
    }
}
