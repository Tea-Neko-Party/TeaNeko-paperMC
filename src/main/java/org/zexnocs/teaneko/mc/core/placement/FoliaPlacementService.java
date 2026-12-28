package org.zexnocs.teaneko.mc.core.placement;

import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;

import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;

/**
 * 只在同批独立引导已安装真实交互与放置能力时开放副手放置。缺失时依赖此服务的工具跳过启动。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
@TeaNekoInitializer
public final class FoliaPlacementService implements ITeaNekoInitializer {
    private final RegistrationSlot<IFoliaBlockPlacement> providers = new RegistrationSlot<>("原生方块放置");

    /** 由服务器类加载器发现实现，避免将回调绑定到插件内另一份同名桥接类。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        var loader = plugin.getServer().getClass().getClassLoader();
        providers.register(() -> {
            try {
                var candidates = ServiceLoader.load(IFoliaBlockPlacement.class, loader).iterator();
                if (IFoliaBlockPlacement.class.getClassLoader() != loader
                        || FoliaPlacementUse.class.getClassLoader() != loader
                        || FoliaPlacementUse.Rejection.class.getClassLoader() != loader || !candidates.hasNext()) {
                    throw new IllegalStateException("未安装同版 Folia 放置引导，无法启用副手批量放置。");
                }
                var provider = candidates.next();
                if (candidates.hasNext() || provider.getClass().getClassLoader() != loader) {
                    throw new IllegalStateException("Folia 放置引导不唯一或来自其他类加载器。");
                }
                return provider;
            } catch (ServiceConfigurationError | LinkageError failure) {
                throw new IllegalStateException("无法连接同版 Folia 放置引导。", failure);
            }
        });
    }

    /** @return 仅限当前玩家实体域同步使用的本轮原生放置入口 */
    public IFoliaBlockPlacement placement() {
        return providers.requireReady();
    }

    /** 先由工具撤销回调，再释放本轮引导引用。 */
    @Override
    public void close() {
        providers.close();
    }
}
