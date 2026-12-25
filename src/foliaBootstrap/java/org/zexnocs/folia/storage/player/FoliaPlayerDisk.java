package org.zexnocs.folia.storage.player;

import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.FoliaNativeProof;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.zip.GZIPInputStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;
import static org.zexnocs.folia.storage.FoliaStorageFiles.forceDirectory;
import static org.zexnocs.folia.storage.FoliaStorageFiles.replace;

/**
 * 独占一个玩家文件的写者。正式路径是唯一发布点，备用文件和临时文件不参与恢复裁定。
 * 首次保护由上层持久登记，后续任何保存都不能回退到原版无返回值的替换流程。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaPlayerDisk {
    private final Path directory;
    private final UUID player;
    private final Path file;

    FoliaPlayerDisk(Path directory, UUID player) {
        this.directory = directory.toAbsolutePath().normalize();
        this.player = player;
        file = this.directory.resolve(player + ".dat");
    }

    /**
     * 冷读在独占存档时重新同步正式路径，不能根据备用档推测已成交水位。
     *
     * @return 首次预留而尚未保存时允许为空
     */
    Optional<CompoundTag> recover(boolean repair) throws IOException {
        if (Files.notExists(file, NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        if (repair) {
            try (var channel = FileChannel.open(file, WRITE, NOFOLLOW_LINKS)) {
                channel.force(true);
            }
            forceDirectory(directory);
        }
        return Optional.of(read(file));
    }

    /**
     * 捕获代次由拥有域登记，写入前再次核对上一代，任何环节出错都不签发完成证明。
     *
     * @param snapshot 完整且不再变化的玩家快照
     * @param previous 前一物理代次，首次保护为零
     * @param checkpoint 上次捕获的原始检查点，首次保存前为空
     * @return 正式路径回读的快照
     */
    CompoundTag publish(CompoundTag snapshot, long previous, @Nullable FoliaStorageFact checkpoint) throws IOException {
        if (FoliaPlayerStorage.generation(snapshot) != Math.incrementExact(previous)) {
            throw new IOException("玩家快照代次不连续：" + player);
        }
        if (previous == 0) {
            // 原版构造器刚建立的 playerdata 目录也必须持久可达。
            Files.createDirectories(directory);
            forceDirectory(directory.getParent());
        }
        if (previous != 0 || !Files.notExists(file, NOFOLLOW_LINKS)) {
            var old = read(file);
            if (FoliaPlayerStorage.generation(old) != previous) {
                throw new IOException("玩家正式文件与已登记代次不符：" + player);
            }
            FoliaNativeProof.verifyInherited(old, checkpoint);
            publishFile(old, directory.resolve(player + ".dat_old"));
        }
        publishFile(snapshot, file);
        var actual = read(file);
        if (!actual.equals(snapshot)) {
            throw new IOException("玩家正式文件与本次完整快照不符：" + player);
        }
        return actual;
    }

    /** 先完成压缩再写入原通道并强制同步，发布过程中始终保留正式路径。 */
    private void publishFile(CompoundTag snapshot, Path target) throws IOException {
        var compressed = new ByteArrayOutputStream();
        NbtIo.writeCompressed(snapshot, compressed);
        var data = ByteBuffer.wrap(compressed.toByteArray());
        var temp = Files.createTempFile(directory, player + "-", ".dat.tmp");
        try {
            try (var out = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
                while (data.hasRemaining()) {
                    if (out.write(data) <= 0) {
                        throw new IOException("玩家临时文件未能完整写出：" + player);
                    }
                }
                out.force(true);
            }
            if (!read(temp).equals(snapshot)) {
                throw new IOException("玩家临时文件回读不符：" + player);
            }
            replace(temp, target);
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /** 核对文件身份并读到压缩流结尾，以校验 GZIP 尾部。 */
    private CompoundTag read(Path path) throws IOException {
        try (var stream = Files.newInputStream(path, READ, NOFOLLOW_LINKS);
             var gzip = new GZIPInputStream(stream);
             var input = new DataInputStream(new BufferedInputStream(gzip))) {
            var tag = NbtIo.read(input);
            if (input.read() != -1 || tag.readQuiet("UUID", UUIDUtil.CODEC).filter(player::equals).isEmpty()) {
                throw new IOException("玩家文件内容或身份不符：" + path);
            }
            return tag;
        }
    }
}
