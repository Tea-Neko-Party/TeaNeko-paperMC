package org.zexnocs.teaneko.mc.core.storage;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageView;

import java.io.IOException;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Optional;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * 从真实服务器类加载器发现存储能力。关闭只断开业务回调，原生保存与在途限制保留到原版停服末段。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@TeaNekoInitializer(dependsOn = FoliaExecutionService.class)
public final class FoliaStorageService implements ITeaNekoInitializer, IFoliaStorageView {
    private final FoliaExecutionService execution;
    private volatile @Nullable IFoliaStorageBridge bridge;
    private boolean registered;

    /** @param execution 将正常停服续行切回本轮 Global */
    public FoliaStorageService(FoliaExecutionService execution) {
        this.execution = execution;
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (bridge != null) {
            throw new IllegalStateException("原生存储服务已经初始化。");
        }
        var loader = plugin.getServer().getClass().getClassLoader();
        try {
            var providers = ServiceLoader.load(IFoliaStorageBridge.class, loader).iterator();
            if (!providers.hasNext()) {
                return;
            }
            var candidate = providers.next();
            if (providers.hasNext() || IFoliaStorageBridge.class.getClassLoader() != loader
                    || !candidate.capabilities().containsAll(EnumSet.allOf(IFoliaStorageBridge.Capability.class))) {
                throw new IllegalStateException("Folia 原生存储引导不唯一、版本不符或未完整接管保存链。");
            }
            bridge = candidate;
        } catch (ServiceConfigurationError | LinkageError failure) {
            throw new IllegalStateException("无法连接同版 Folia 原生存储引导。", failure);
        }
    }

    /** @return 当前运行代已经取得所需全部能力 */
    public boolean available() {
        return bridge != null;
    }

    /**
     * @return 拥有域使用的本轮保护、实际保存和释放入口
     * @throws IllegalStateException 缺少同版独立引导或插件已关闭
     */
    public IFoliaStorageBridge bridge() {
        var current = bridge;
        if (current == null) {
            throw new IllegalStateException("未启用同版 Folia 原生存储保护，不能开放外部交付。");
        }
        return current;
    }

    /**
     * @param drain 在停服请求内同步关闭准入的业务排空入口
     * @param approved 排空成功并取得唯一续行权时的业务通知
     */
    public synchronized void registerDrain(Supplier<? extends CompletionStage<Void>> drain, Runnable approved) {
        if (registered) {
            throw new IllegalStateException("原生停服排空入口已经注册。");
        }
        bridge().register(drain, approved, execution::runGlobal);
        registered = true;
    }

    @Override
    public UUID archive() {
        return bridge().archive();
    }

    /** @return 本次独立引导生成的轮号 */
    public UUID run() {
        return bridge().run();
    }

    /**
     * @param target 本服 plugins/TeaNekoMC 目录下的 JSON 凭据
     * @param content 核准的完整原文，重复发布只能逐字节一致
     * @throws IOException 路径、已有原文冲突或持久发布失败
     */
    public void publishOnce(Path target, byte[] content) throws IOException {
        var current = bridge();
        current.publishOnce(target, content);
        if (current != bridge) {
            throw new IOException("发布持久凭据时原生存储服务已关闭，须复核正式文件。");
        }
    }

    @Override
    public Set<String> units() {
        return bridge().units();
    }

    /** {@inheritDoc} 启动核对须在受管异步任务执行。 */
    @Override
    public Optional<FoliaStorageFact> inspect(String unit) throws IOException {
        var current = bridge();
        var fact = current.inspect(unit);
        if (current != bridge) {
            throw new IOException("原生存档复读期间运行代已关闭。");
        }
        return fact;
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void close() {
        var current = bridge;
        bridge = null;
        if (registered && current != null) {
            registered = false;
            current.disconnect();
        }
    }
}
