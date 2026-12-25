package org.zexnocs.folia.storage;

import com.sun.jna.Native;
import com.sun.jna.platform.win32.Kernel32;
import com.sun.jna.platform.win32.WinBase;
import com.sun.jna.platform.win32.WinDef;
import com.sun.jna.platform.win32.WinError;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.folia.storage.region.FoliaRegionJournal;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static java.nio.file.StandardCopyOption.REPLACE_EXISTING;
import static java.nio.file.StandardOpenOption.READ;
import static java.nio.file.StandardOpenOption.WRITE;

/**
 * 单一存档世代的登记目录。位置记录先于物理保护，单元登记先于首个带标记的库存快照。
 * 物理登记用于确定文件归属，不能替代正式路径中的库存或成交证据。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaStorageFiles implements IFoliaStorageView {
    private static final boolean WINDOWS = java.io.File.separatorChar == '\\';
    private static volatile FoliaStorageFiles current;
    final Path root;
    private final UUID archive;
    private final Set<String> prepared = ConcurrentHashMap.newKeySet();
    private final Set<String> registered = ConcurrentHashMap.newKeySet();

    FoliaStorageFiles(Path root, UUID archive) {
        this.root = root;
        this.archive = archive;
    }

    /** 世界启动前一次性发布，冷读工具永远不安装游戏写者。 */
    static synchronized void start(Path root) throws IOException {
        if (current != null) {
            throw new IOException("同一进程不能接管两套原生存档。");
        }
        current = FoliaStorageCatalog.start(root);
    }

    static FoliaStorageFiles running() {
        var active = current;
        if (active == null) {
            throw new IllegalStateException("原生存储保护尚未就绪。");
        }
        return active;
    }

    /** 首次保护之前登记真实文件位置，覆盖区域文件改头成功而单元登记尚未发布的窗口。 */
    public static void prepare(String unit) throws IOException {
        running().record(unit, false);
    }

    /**
     * @param unit 当前拥有域取得的规范单元标识
     * @throws IOException 首次登记未能在受保护快照之前持久发布
     */
    public static void register(String unit) throws IOException {
        running().record(unit, true);
    }

    /** 单元写者已按位置串行化。不同文件的首次登记互不等待。 */
    private void record(String unit, boolean complete) throws IOException {
        var set = complete ? registered : prepared;
        if (set.contains(unit)) {
            return;
        }
        var address = FoliaStorageAddress.parse(unit);
        var file = address.file(root);
        if (!address.player()) {
            address.checkWorld(file);
            if (complete) {
                if (!prepared.contains(unit)) {
                    throw new IOException("尚未登记区域保护位置。");
                }
                FoliaRegionJournal.verify(file);
            }
        } else if (!complete) {
            throw new IOException("玩家文件不使用区域保护位置记录。");
        }
        var target = root.resolve("teaneko-storage/units").resolve(name(unit, complete));
        if (!Files.notExists(target, NOFOLLOW_LINKS)) {
            throw new IOException("登记目录出现了未确认的重复原生单元。");
        }
        publish(target, (archive + "\n" + unit + "\n").getBytes(StandardCharsets.UTF_8));
        set.add(unit);
    }

    /** 先核对名称与内容，防止单笔登记意外覆盖另一个实体。 */
    void load(String name, String text) throws IOException {
        var fields = text.split("\n", -1);
        if (fields.length != 3 || !fields[2].isEmpty() || !fields[0].equals(archive.toString())) {
            throw new IOException("原生存储登记的世代或格式冲突。");
        }
        var unit = fields[1];
        boolean complete = name.endsWith(".unit");
        var address = FoliaStorageAddress.parse(unit);
        if (!name.equals(name(unit, complete)) || !complete && address.player()
                || !(complete ? registered : prepared).add(unit)) {
            throw new IOException("原生存储登记的路径、类型或摘要无效。");
        }
    }

    private String name(String unit, boolean complete) {
        var value = (archive + "\n" + unit + "\n").getBytes(StandardCharsets.UTF_8);
        return HexFormat.of().formatHex(digest().digest(value)) + (complete ? ".unit" : ".location");
    }

    Set<String> locations() {
        return Set.copyOf(prepared);
    }

    @Override
    public UUID archive() {
        return archive;
    }

    @Override
    public Set<String> units() {
        return Set.copyOf(registered);
    }

    /** {@inheritDoc} 未登记的首笔预留尚无物理改动权，若盘面已有标记则是冲突。 */
    @Override
    public Optional<FoliaStorageFact> inspect(String unit) throws IOException {
        var address = FoliaStorageAddress.parse(unit);
        var file = address.file(root);
        boolean known = registered.contains(unit);
        if (!address.player() && (known || prepared.contains(unit))) {
            address.checkWorld(file);
            if (!known) {
                FoliaChunkStorage.verifyLocation(file, address.chunkX(), address.chunkZ(), false);
                return Optional.empty();
            }
            FoliaRegionJournal.verify(file);
        }
        var raw = address.player() ? FoliaPlayerStorage.read(file, false)
                : FoliaChunkStorage.read(file, address.chunkX(), address.chunkZ());
        if (raw.isEmpty()) {
            return Optional.empty();
        }
        var found = FoliaNativeProof.read(raw.get());
        if (found.isPresent() && (!known || !found.get().archive().equals(archive) || !found.get().unit().equals(unit))) {
            throw new IOException("正式原生存档的检查点与登记单元不符。");
        }
        return found;
    }

    /** 只允许直接发布本服数据目录内的 JSON，不跟随重定向或接受额外目录。 */
    static void credential(Path root, Path target, byte[] content) throws IOException {
        var file = target.toAbsolutePath().normalize();
        var directory = root.resolve("plugins/TeaNekoMC");
        if (!directory.equals(file.getParent()) || !directory.toRealPath().equals(directory)
                || !file.getFileName().toString().matches("[a-z0-9][a-z0-9_-]*\\.json")
                || content.length == 0) {
            throw new IOException("持久凭据须为本服插件目录下的非空 JSON 文件。");
        }
        publish(file, content.clone());
    }

    /** 先同步同目录临时文件，再以不可替换的名称发布。重试时也需确认目录同步和正式文件原文。 */
    static void publish(Path path, byte[] content) throws IOException {
        var directory = path.getParent();
        var temp = Files.createTempFile(directory, ".pending-", ".tmp");
        try {
            var data = ByteBuffer.wrap(content);
            try (var channel = FileChannel.open(temp, WRITE, NOFOLLOW_LINKS)) {
                while (data.hasRemaining()) {
                    if (channel.write(data) <= 0) {
                        throw new IOException("存储保护登记没有完整写入。");
                    }
                }
                channel.force(true);
            }
            if (WINDOWS) {
                var flags = new WinDef.DWORD(WinBase.MOVEFILE_WRITE_THROUGH);
                if (!Kernel32.INSTANCE.MoveFileEx(temp.toString(), path.toString(), flags)) {
                    // 立即取 JNA 为本次调用保存的错误。再次经过原生代理时，首次并发发布曾读到 0。
                    int code = Native.getLastError();
                    if (code != WinError.ERROR_ALREADY_EXISTS && code != WinError.ERROR_FILE_EXISTS) {
                        throw new IOException("Windows 新建凭据失败，系统错误 " + code);
                    }
                }
            } else {
                try {
                    Files.createLink(path, temp);
                } catch (FileAlreadyExistsException exists) {
                    // 与并发写者竞争失败时，只能接受已发布的同一份原文。
                }
            }
            forceDirectory(directory);
            if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || !path.toRealPath().equals(path)
                    || Files.size(path) != content.length) {
                throw new IOException("持久登记的正式文件类型、路径或长度冲突。");
            }
            try (var input = Files.newInputStream(path, READ, NOFOLLOW_LINKS)) {
                if (!Arrays.equals(input.readNBytes(content.length), content) || input.read() >= 0) {
                    throw new IOException("持久登记内容冲突，保留原有凭据。");
                }
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    /**
     * 仅同目录原子发布。Windows 使用 #31 已带的 JNA 调用写穿替换，不以打开目录通道失败作为成功。
     *
     * @param temp 本次写者已强制同步的完整临时文件
     * @param target 正式路径
     * @throws IOException 发布或持久同步失败
     */
    public static void replace(Path temp, Path target) throws IOException {
        if (!temp.getParent().equals(target.getParent()) || Files.isSymbolicLink(target)) {
            throw new IOException("原生替换必须在同目录进行且不能覆盖符号链接。");
        }
        if (WINDOWS) {
            var flags = new WinDef.DWORD(WinBase.MOVEFILE_REPLACE_EXISTING | WinBase.MOVEFILE_WRITE_THROUGH);
            if (!Kernel32.INSTANCE.MoveFileEx(temp.toString(), target.toString(), flags)) {
                int code = Native.getLastError();
                throw new IOException("Windows 写穿发布失败，系统错误 " + code);
            }
        } else {
            Files.move(temp, target, ATOMIC_MOVE, REPLACE_EXISTING);
        }
        forceDirectory(target.getParent());
    }

    /**
     * @param directory 发生名称变化的目录
     * @throws IOException 系统无法兑现本次目录同步
     */
    public static void forceDirectory(Path directory) throws IOException {
        if (WINDOWS) {
            // Windows 本地功能核验使用 MoveFileEx 写穿。目录句柄与 Linux 断电验收分别核算。
            if (!Files.isDirectory(directory, NOFOLLOW_LINKS)) {
                throw new IOException("原生保存目录不存在或已重定向。");
            }
            return;
        }
        try (var channel = FileChannel.open(directory, READ, NOFOLLOW_LINKS)) {
            channel.force(true);
        }
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException("运行环境缺少 SHA-256。", failure);
        }
    }

    /** @param cause 已持票或实际原生保存出现不可判定故障，不得释放限制或输出正常排空凭据 */
    public static void fail(Throwable cause) {
        FoliaStorageRuntime.fail(cause);
    }
}
