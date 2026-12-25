package org.zexnocs.teaneko.mc.core.storage;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageReader;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageView;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.UUID;

/**
 * 停写工具入口。物理恢复与业务核账分开，核准前只能读取原始证据。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaStorageRecovery implements IFoliaStorageView {
    private final IFoliaStorageView view;
    private final UUID archive;
    private final Set<String> units;

    private FoliaStorageRecovery(IFoliaStorageView view) {
        this.view = view;
        archive = view.archive();
        units = Set.copyOf(view.units());
    }

    @Override
    public UUID archive() {
        return archive;
    }

    @Override
    public Set<String> units() {
        return units;
    }

    /** {@inheritDoc} */
    @Override
    public Optional<FoliaStorageFact> inspect(String unit) throws IOException {
        var found = view.inspect(unit);
        if (found.isPresent() && (!archive.equals(found.get().archive()) || !unit.equals(found.get().unit())
                || !units.contains(unit))) {
            throw new IOException("原生标记与持锁核对的世代或单元目录不一致。");
        }
        return found;
    }

    /**
     * @param archive 新档尚未建立世代时为空
     * @param redo 是否存在待完成的物理重做
     * @param digest 包含原始记录及当前实际存储的输入摘要
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    public record Probe(@Nullable UUID archive, boolean redo, String digest) {
    }

    /**
     * @param serverRoot 已持有单进程锁的服务器根
     * @return 未执行物理恢复的原始证据
     * @throws IOException 读取失败或缺少同版独立引导
     */
    public static Probe probe(Path serverRoot) throws IOException {
        var evidence = reader().probe(serverRoot);
        return new Probe(evidence.archive().orElse(null), evidence.redo(), evidence.digest());
    }

    /**
     * @param serverRoot 可信旧档已获准迁移的服务器根
     * @return 空登记上的持久世代，重试保持原值
     * @throws IOException 目录不一致、已有受保护单元或创建失败
     */
    public static UUID initialize(Path serverRoot) throws IOException {
        return reader().initialize(serverRoot);
    }

    /**
     * @param target 本服 plugins/TeaNekoMC 目录下的 JSON 凭据
     * @param content 核准的完整原文，重复发布只能逐字节一致
     * @throws IOException 路径、已有原文冲突或持久发布失败
     */
    public static void publishOnce(Path target, byte[] content) throws IOException {
        reader().publishOnce(target, content);
    }

    /**
     * @param serverRoot 持有单进程锁的服务器根
     * @param repair 已核准并重新核对原始输入时允许完成物理重做
     * @return 仅在本次停写窗口内有效的实际存档读端
     * @throws IOException 物理层未就绪或与存档身份不符
     */
    public static FoliaStorageRecovery open(Path serverRoot, boolean repair) throws IOException {
        return new FoliaStorageRecovery(reader().open(serverRoot, repair));
    }

    /** 禁止从运行目录随意选一个服务端版本解析证据。 */
    private static IFoliaStorageReader reader() throws IOException {
        try {
            var readers = ServiceLoader.load(IFoliaStorageReader.class, FoliaStorageRecovery.class.getClassLoader())
                    .iterator();
            if (readers.hasNext()) {
                var reader = readers.next();
                if (!readers.hasNext()) {
                    return reader;
                }
            }
        } catch (ServiceConfigurationError | LinkageError failure) {
            throw new IOException("无法加载同版 Folia 存档读端。", failure);
        }
        throw new IOException("停写工具需要唯一的 Folia 26.3 Build 31 存档读端。");
    }
}
