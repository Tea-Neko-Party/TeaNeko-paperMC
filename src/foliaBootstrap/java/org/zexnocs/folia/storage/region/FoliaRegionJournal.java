package org.zexnocs.folia.storage.region;

import net.minecraft.world.level.chunk.storage.RegionBitmap;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.OpenOption;
import java.nio.file.Path;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.IntStream;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.CREATE;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;
import static org.zexnocs.folia.storage.region.FoliaRegionDisk.SECTOR;

/**
 * 管理 Folia 原生区域写者与离线恢复的交接。按文件协调首次开启及保护，正常写入仅持有
 * RegionFile 自身的监视器。注册表只保留打开中的借用通道，重启和缓存淘汰后依靠同目录记录。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaRegionJournal {
    private static final Object[] LOCKS = IntStream.range(0, 256).mapToObj(i -> new Object()).toArray();
    private static final ConcurrentHashMap<Path, FoliaRegionJournal> OPEN = new ConcurrentHashMap<>();
    private final Path file;
    private final Path external;
    private final Object owner;
    private final ByteBuffer header;
    private final FileChannel channel;
    private volatile boolean ready;
    private FoliaRegionDisk disk;
    private boolean failed;

    private FoliaRegionJournal(Path file, Path external, Object owner, ByteBuffer header, FileChannel channel) {
        this.file = file;
        this.external = external;
        this.owner = owner;
        this.header = header;
        this.channel = channel;
    }

    /**
     * 在首次受保护保存之前由受管 I/O 调用，排队中的旧区块快照须由调用方先接管。
     *
     * @param file 区块数据所在的实际区域文件
     * @throws IOException 无法建立持久保护或存在冲突写者
     */
    public static void protect(Path file) throws IOException {
        Path directory = file.toAbsolutePath().getParent();
        if (Files.notExists(directory)) {
            Files.createDirectories(directory);
            FoliaRegionDisk.syncDirectory(directory.getParent());
        }
        var path = canonical(file);
        synchronized (LOCKS[path.hashCode() & 255]) {
            var active = OPEN.get(path);
            if (active != null) {
                synchronized (active.owner) {
                    if (active.channel.isOpen()) {
                        if (!active.ready) {
                            throw new IOException("区域文件正在打开，无法登记首笔保护：" + path);
                        }
                        active.checkReadable();
                        if (active.disk == null) {
                            active.activate();
                        }
                        return;
                    }
                }
            }
            if (registered(path)) {
                recoverClosed(path);
            } else {
                try (var channel = FileChannel.open(path, CREATE, READ, WRITE, NOFOLLOW_LINKS)) {
                    new FoliaRegionDisk(path, channel).initialize(null);
                }
            }
        }
    }

    /** 只能在原生监视器内接管已打开的文件，禁止以区域目录之外的外置流作为提交依据。 */
    private void activate() throws IOException {
        if (registered(file) || !Files.isRegularFile(file, NOFOLLOW_LINKS)
                || !file.getParent().equals(external.toRealPath())) {
            throw new IOException("原生区域文件、保护记录或外置路径不符：" + file);
        }
        disk = new FoliaRegionDisk(file, channel);
        failed = true;
        disk.initialize(header);
        failed = false;
    }

    /**
     * 仅在启服前或离线单写者环境中恢复已发布的物理写入。未登记文件无需恢复。
     *
     * @param file 区块数据所在的实际区域文件
     * @throws IOException 已有原生写者或物理证据不完整
     */
    public static void recover(Path file) throws IOException {
        if (Files.notExists(file.toAbsolutePath().getParent())) {
            return;
        }
        var path = canonical(file);
        synchronized (LOCKS[path.hashCode() & 255]) {
            if (registered(path)) {
                recoverClosed(path);
            }
        }
    }

    /** 离线重做只在无活动通道时打开，不得创建缺失的区域文件。 */
    private static void recoverClosed(Path path) throws IOException {
        var active = OPEN.get(path);
        if (active != null && active.channel.isOpen()) {
            throw new IOException("不可在区域文件使用中离线恢复：" + path);
        }
        try (var channel = FileChannel.open(path, READ, WRITE, NOFOLLOW_LINKS)) {
            new FoliaRegionDisk(path, channel).restore(true);
        }
    }

    /**
     * 在受管 I/O 或离线核账中只读核验已登记文件，不重做、不创建文件。
     *
     * @param file 已登记保护的区域文件
     * @throws IOException 未登记、待重做、文件头或最近一次提交数据校验失败
     */
    public static void verify(Path file) throws IOException {
        var path = canonical(file);
        synchronized (LOCKS[path.hashCode() & 255]) {
            var active = OPEN.get(path);
            if (active != null) {
                synchronized (active.owner) {
                    if (active.channel.isOpen()) {
                        active.checkReadable();
                        new FoliaRegionDisk(path, active.channel).restore(false);
                        return;
                    }
                }
            }
            try (var channel = FileChannel.open(path, READ, NOFOLLOW_LINKS)) {
                new FoliaRegionDisk(path, channel).restore(false);
            }
        }
    }

    private static Path canonical(Path file) throws IOException {
        return file.toAbsolutePath().getParent().toRealPath().resolve(file.getFileName());
    }

    /**
     * @param file 原生区域文件
     * @return 存在持久保护或待重做记录，无法确认缺失时也必须核验
     */
    public static boolean registered(Path file) {
        return !Files.notExists(file.resolveSibling(file.getFileName() + ".teaneko"), NOFOLLOW_LINKS)
                || !Files.notExists(file.resolveSibling(file.getFileName() + ".teaneko.redo"), NOFOLLOW_LINKS);
    }

    /**
     * 替代构造器的通道打开点，保证原生首次读头前完成重做。成功后将通道所有权交给原生对象。
     *
     * @param owner 原生区域文件的同步对象
     * @param path 原生区域路径
     * @param external 外置数据目录
     * @param header 原生共享头，保留原位置及视图
     * @param options 原生打开选项
     * @return 当前通道的写入协调器
     * @throws IOException 打开失败或无法安全恢复
     */
    public static FoliaRegionJournal open(Object owner, Path path, Path external, ByteBuffer header,
                                          OpenOption[] options) throws IOException {
        var file = canonical(path);
        synchronized (LOCKS[file.hashCode() & 255]) {
            var active = OPEN.get(file);
            if (active != null && active.channel.isOpen()) {
                throw new IOException("区域文件已有原生写者：" + file);
            }
            boolean protectedFile = registered(file);
            if (protectedFile && (!Files.isRegularFile(file, NOFOLLOW_LINKS)
                    || !file.getParent().equals(external.toRealPath()))) {
                throw new IOException("受保护区域文件缺失或外置路径不符：" + file);
            }
            var channel = FileChannel.open(file, options);
            var journal = new FoliaRegionJournal(file, external, owner, header, channel);
            try {
                if (protectedFile) {
                    journal.disk = new FoliaRegionDisk(file, channel);
                    journal.disk.restore(true);
                }
                OPEN.put(file, journal);
                return journal;
            } catch (IOException | RuntimeException e) {
                try {
                    channel.close();
                } catch (IOException close) {
                    e.addSuppressed(close);
                }
                throw e;
            }
        }
    }

    /** @return 原生对象持有并关闭的通道 */
    public FileChannel channel() {
        return channel;
    }

    /** 构造器已完成共享头与扇区表初始化，此后可接收首次保护请求。 */
    public void ready() {
        ready = true;
    }

    /** 原生通道关闭时释放登记，不占用开启锁，避免与首次登记反向加锁。 */
    public void detach() {
        OPEN.remove(file, this);
    }

    /** @throws IOException 存在未完成的物理提交，当前内存头已不能用于读取 */
    public void checkReadable() throws IOException {
        if (failed) {
            throw new IOException("区域文件写入失败，须关闭并核对物理记录：" + file);
        }
    }

    /** @throws IOException 已登记文件不允许绕过日志重算或改写共享头 */
    public void checkNativeRepair() throws IOException {
        if (disk != null) {
            throw new IOException("受保护区域文件禁止自动重算或直接写头：" + file);
        }
    }

    /**
     * 在 #31 原生 write 或 clear 的监视器内完成提交。原生扇区表先占新址，成功后才释放旧址。
     * 失败保留两处占用并阻止继续读写，不能让旧内存头指向已替换的外置文件。
     *
     * @param x 区块横坐标
     * @param z 区块纵坐标
     * @param sectors 当前原生分配表
     * @param source 完整原生压缩流及五字节前缀，只有原生 clear 显式传入 null
     * @return 已接管本次操作时为真，未保护文件继续原生流程
     * @throws IOException 物理提交未得到确认
     */
    public boolean write(int x, int z, RegionBitmap sectors, @Nullable ByteBuffer source) throws IOException {
        if (disk == null) {
            return false;
        }
        checkReadable();
        int slot = (x & 31) + (z & 31) * 32;
        int previous = header.getInt(slot * Integer.BYTES);
        if (source == null && previous == 0) {
            return true;
        }
        failed = true;
        var data = source == null ? ByteBuffer.allocate(0) : source.slice();
        int oldCount = disk.sectorCount(previous);
        int location = 0;
        if (source != null) {
            if (data.remaining() < 5 || data.getInt(0) != data.remaining() - 4 || data.get(4) < 0) {
                throw new IOException("原生区块压缩流不完整：" + file + "，格 " + slot);
            }
            int count = data.remaining() > 255 * SECTOR ? 1 : (data.remaining() + SECTOR - 1) / SECTOR;
            int first = sectors.allocate(count);
            if (first < 2 || first > 0xffffff) {
                throw new IOException("新扇区越出区域格式范围：" + file);
            }
            location = first << 8 | count;
        }
        disk.commit(x, z, header, location, data);
        if (previous != 0) {
            sectors.free(previous >>> 8, oldCount);
        }
        failed = false;
        return true;
    }
}
