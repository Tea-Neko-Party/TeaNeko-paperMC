package org.zexnocs.folia.storage;

import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.folia.storage.region.FoliaRegionJournal;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageReader;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageView;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.regex.Pattern;

import static java.io.OutputStream.nullOutputStream;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.READ;

/**
 * 在世界与原版写者启动前核验单元登记。只处理登记的玩家档和区域文件，不加载区块或扫描世界。
 * 调用方必须贯穿探查、核准、物理恢复和业务恢复持有同一个停写锁。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaStorageCatalog implements IFoliaStorageReader {
    private static final String DIRECTORY = "teaneko-storage";
    private static final String ARCHIVE = "archive.id";
    private static final String UNITS = "units";
    private static final String VERSION = "FOLIA-26.3-31-1\n";
    private static final Pattern EXTERNAL = Pattern.compile("c\\.(-?\\d+)\\.(-?\\d+)\\.mcc");

    /** {@inheritDoc} 先写空目录，再发布世代。已有受保护文件绝不能通过迁移重置。 */
    @Override
    public UUID initialize(Path root) throws IOException {
        var base = root.toRealPath();
        var existing = load(base);
        if (existing.isPresent()) {
            var files = existing.get();
            if (!files.units().isEmpty() || !files.locations().isEmpty()) {
                throw new IOException("已有受保护单元，不能按空档建立世代。");
            }
            return files.archive();
        }
        var directory = base.resolve(DIRECTORY);
        if (Files.notExists(directory, NOFOLLOW_LINKS)) {
            Files.createDirectory(directory);
        }
        FoliaStorageFiles.forceDirectory(base);
        if (Files.notExists(directory.resolve(UNITS), NOFOLLOW_LINKS)) {
            Files.createDirectory(directory.resolve(UNITS));
        }
        FoliaStorageFiles.forceDirectory(directory);
        var archive = UUID.randomUUID();
        FoliaStorageFiles.publish(directory.resolve(ARCHIVE), (VERSION + archive + "\n").getBytes(StandardCharsets.UTF_8));
        return archive;
    }

    /** {@inheritDoc} 调用方在停写锁内指定核准的目标，离线工具工作目录可与服务器根不同。 */
    @Override
    public void publishOnce(Path target, byte[] content) throws IOException {
        var file = target.toAbsolutePath().normalize();
        if (file.getNameCount() < 3) {
            throw new IOException("持久凭据必须属于本服的插件数据目录。");
        }
        FoliaStorageFiles.credential(file.getParent().getParent().getParent(), target, content);
    }

    /** 世界启动时只接受已完成核准的完整档案，待重做交给离线入口。 */
    static FoliaStorageFiles start(Path root) throws IOException {
        var base = root.toRealPath();
        var files = load(base).orElseThrow(() -> new IOException(
                "当前存档尚未预登记，请停写后先运行 WorkshopRecovery inspect 和获准的 prepare 或 migrate。"));
        verify(files, false, true);
        return files;
    }

    /** {@inheritDoc} 即使共享头被截断也可以对原始输入取证，不先打开 RegionFile 或重做写入。 */
    @Override
    public Evidence probe(Path root) throws IOException {
        var base = root.toRealPath();
        var catalog = load(base);
        var paths = new TreeMap<String, Path>();
        boolean redo = false;
        var directory = base.resolve(DIRECTORY);
        if (Files.isDirectory(directory, NOFOLLOW_LINKS)) {
            for (var folder : new Path[]{directory, directory.resolve(UNITS)}) {
                if (Files.isDirectory(folder, NOFOLLOW_LINKS)) {
                    try (var entries = Files.newDirectoryStream(folder)) {
                        for (var path : entries) {
                            if (!Files.isDirectory(path, NOFOLLOW_LINKS)) {
                                include(base, paths, path);
                            }
                        }
                    }
                }
            }
        }
        if (catalog.isPresent()) {
            var files = catalog.get();
            var units = new HashSet<>(files.units());
            units.addAll(files.locations());
            var regions = new HashSet<Path>();
            for (var unit : units) {
                var address = FoliaStorageAddress.parse(unit);
                var file = address.file(base);
                include(base, paths, file);
                if (address.player()) {
                    include(base, paths, file.resolveSibling(file.getFileName() + "_old"));
                    if (Files.isDirectory(file.getParent(), NOFOLLOW_LINKS)) {
                        try (var temporary = Files.newDirectoryStream(file.getParent(), address.id() + "-*.dat.tmp")) {
                            for (var entry : temporary) {
                                include(base, paths, entry);
                            }
                        }
                    }
                } else if (regions.add(file)) {
                    include(base, paths, address.metadata(file));
                    for (var suffix : new String[]{".teaneko", ".teaneko.redo", ".teaneko.tmp", ".teaneko.mcc.tmp"}) {
                        var path = file.resolveSibling(file.getFileName() + suffix);
                        include(base, paths, path);
                        redo |= suffix.endsWith(".redo") && !Files.notExists(path, NOFOLLOW_LINKS);
                    }
                    includeExternal(base, paths, file, address.chunkX() >> 5, address.chunkZ() >> 5);
                }
            }
        }
        var digest = FoliaStorageFiles.digest();
        digest.update(VERSION.getBytes(StandardCharsets.UTF_8));
        for (var entry : paths.entrySet()) {
            byte[] name = entry.getKey().getBytes(StandardCharsets.UTF_8);
            var path = entry.getValue();
            long length = Files.notExists(path, NOFOLLOW_LINKS) ? -1 : Files.size(path);
            digest.update(ByteBuffer.allocate(12).putInt(name.length).putLong(length).array());
            digest.update(name);
            if (length >= 0) {
                if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || !path.toRealPath().equals(path)) {
                    throw new IOException("原生取证路径不是所属目录内的普通文件：" + entry.getKey());
                }
                try (var stream = new DigestInputStream(Files.newInputStream(path, READ, NOFOLLOW_LINKS), digest)) {
                    if (stream.transferTo(nullOutputStream()) != length) {
                        throw new IOException("原生取证期间文件发生变化：" + entry.getKey());
                    }
                }
            }
        }
        return new Evidence(catalog.map(FoliaStorageFiles::archive), redo, HexFormat.of().formatHex(digest.digest()));
    }

    private static void include(Path root, TreeMap<String, Path> paths, Path file) {
        paths.put(FoliaStorageAddress.portable(root.relativize(file)), file);
    }

    /** 外置数据可能属于同一头中的非工坊邻块，不能只枚举注册的槽。 */
    private static void includeExternal(Path base, TreeMap<String, Path> paths, Path file,
                                        int regionX, int regionZ) throws IOException {
        if (Files.notExists(file.getParent(), NOFOLLOW_LINKS)) {
            return;
        }
        try (var entries = Files.newDirectoryStream(file.getParent(), "c.*.mcc")) {
            for (var path : entries) {
                var matcher = EXTERNAL.matcher(path.getFileName().toString());
                if (matcher.matches() && Integer.parseInt(matcher.group(1)) >> 5 == regionX
                        && Integer.parseInt(matcher.group(2)) >> 5 == regionZ) {
                    include(base, paths, path);
                }
            }
        } catch (NumberFormatException failure) {
            throw new IOException("区域文件包含无效的外置区块坐标。", failure);
        }
    }

    /** {@inheritDoc} */
    @Override
    public IFoliaStorageView open(Path root, boolean repair) throws IOException {
        var files = load(root.toRealPath()).orElseThrow(() -> new IOException("原生存档尚未建立世代。"));
        verify(files, repair, false);
        return files;
    }

    /** 指定路径的所有物理记录先收敛，之后才读取单元标记。离线工具不会留下游戏写者。 */
    private static void verify(FoliaStorageFiles files, boolean repair, boolean online) throws IOException {
        var locations = files.locations();
        var units = files.units();
        var regions = new HashMap<Path, Boolean>();
        var physical = new HashSet<String>();
        var players = new HashSet<UUID>();
        for (var unit : locations) {
            var address = FoliaStorageAddress.parse(unit);
            var path = address.file(files.root);
            if (!physical.add(path + "#" + address.chunkX() + "#" + address.chunkZ())) {
                throw new IOException("同一个物理区块出现多个存档身份。");
            }
            address.checkWorld(path);
            regions.merge(path, units.contains(unit), Boolean::logicalOr);
        }
        for (var item : regions.entrySet()) {
            var file = item.getKey();
            if (!item.getValue() && !FoliaRegionJournal.registered(file)) {
                // 只登记了目标位置，尚未接管该物理文件，业务上不可能已发布首个前像。
                continue;
            }
            if (repair) {
                FoliaRegionJournal.recover(file);
            }
            FoliaRegionJournal.verify(file);
        }
        for (var unit : locations) {
            if (!units.contains(unit)) {
                var address = FoliaStorageAddress.parse(unit);
                FoliaChunkStorage.verifyLocation(address.file(files.root), address.chunkX(), address.chunkZ(), online);
            }
        }
        for (var unit : units) {
            var address = FoliaStorageAddress.parse(unit);
            var file = address.file(files.root);
            if (address.player()) {
                if (!players.add(address.id())) {
                    throw new IOException("同一玩家登记了多个玩家文件。");
                }
                if (online) {
                    FoliaPlayerStorage.recover(file, false);
                } else if (repair) {
                    FoliaPlayerStorage.read(file, true);
                }
            } else {
                if (!locations.contains(unit)) {
                    throw new IOException("已登记区块缺少前置物理位置记录。");
                }
                if (online) {
                    FoliaChunkStorage.recover(file, address.chunkX(), address.chunkZ(), false);
                }
            }
            files.inspect(unit);
        }
    }

    /** 已有目录损坏时拒绝当新档启动，不从另一轮控制文件推断世代。 */
    private static Optional<FoliaStorageFiles> load(Path base) throws IOException {
        var directory = base.resolve(DIRECTORY);
        if (Files.notExists(directory, NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        var archive = directory.resolve(ARCHIVE);
        var units = directory.resolve(UNITS);
        if (!Files.isDirectory(directory, NOFOLLOW_LINKS) || !directory.toRealPath().equals(directory)) {
            throw new IOException("存储保护目录不存在或已被重定向。");
        }
        try (var entries = Files.newDirectoryStream(directory)) {
            for (var entry : entries) {
                if (!entry.equals(archive) && !entry.equals(units) && !pending(entry)) {
                    throw new IOException("保护目录包含无法识别的控制文件。");
                }
            }
        }
        boolean fresh = Files.notExists(archive, NOFOLLOW_LINKS);
        if (fresh && Files.notExists(units, NOFOLLOW_LINKS)) {
            return Optional.empty();
        }
        if (!Files.isDirectory(units, NOFOLLOW_LINKS) || !units.toRealPath().equals(units)) {
            throw new IOException("存储保护单元目录缺失或已被重定向。");
        }
        FoliaStorageFiles files = null;
        if (!fresh) {
            var raw = text(archive);
            try {
                var id = UUID.fromString(raw.substring(VERSION.length()).strip());
                if (!(VERSION + id + "\n").equals(raw)) {
                    throw new IOException("存档世代版本或原文不符。");
                }
                files = new FoliaStorageFiles(base, id);
            } catch (IllegalArgumentException | IndexOutOfBoundsException failure) {
                throw new IOException("存档世代原文损坏。", failure);
            }
        }
        try (var entries = Files.newDirectoryStream(units)) {
            for (var entry : entries) {
                if (!pending(entry)) {
                    if (files == null) {
                        throw new IOException("登记单元已经存在，但存档世代丢失。");
                    }
                    files.load(entry.getFileName().toString(), text(entry));
                }
            }
        }
        return Optional.ofNullable(files);
    }

    private static boolean pending(Path entry) {
        var name = entry.getFileName().toString();
        return name.startsWith(".pending-") && name.endsWith(".tmp") && Files.isRegularFile(entry, NOFOLLOW_LINKS);
    }

    private static String text(Path path) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) > 65536) {
            throw new IOException("存储保护登记文件不是完整的普通文件。");
        }
        return Files.readString(path);
    }
}
