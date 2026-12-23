package org.zexnocs.teaneko.mc.feature.home.command.completion;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.completion.api.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.feature.home.HomeService;
import org.zexnocs.teaneko.mc.feature.home.utils.HomeCommandUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.UUID;

/**
 * 提供当前玩家的 Home 名称内存补全，并在登录时触发异步预加载。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 150, dependsOn = FoliaExecutionService.class)
public final class HomeNameCompletionProvider
        implements IFoliaCommandCompletionProvider, ITeaNekoInitializer {
    private final HomeService homeService;
    private final ILogger logger;
    private final RegistrationSlot<HomePreloadListener> listeners =
            new RegistrationSlot<>("Home 名称补全", HomePreloadListener::close);

    /**
     * 创建 Home 名称补全提供器。
     *
     * @param homeService Home 服务
     * @param logger TeaNeko 日志接口
     */
    public HomeNameCompletionProvider(HomeService homeService, ILogger logger) {
        this.homeService = homeService;
        this.logger = logger;
    }

    /**
     * 注册预登录监听器，并异步预加载当前在线玩家的 Home 名称。
     *
     * @param plugin 当前 Folia 插件
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        listeners.register(() -> new HomePreloadListener(homeService, logger), listener -> {
            plugin.getServer().getPluginManager().registerEvents(listener, plugin);
            listeners.checkPending();
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                UUID playerUuid = player.getUniqueId();
                listeners.checkPending();
                listener.preload(playerUuid);
            }
        });
    }

    /**
     * 仅从内存快照返回当前玩家的 Home 候选。
     *
     * @param context 当前补全上下文
     * @return Home 名称候选
     */
    @Override
    public Collection<String> complete(FoliaCommandCompletionContext context) {
        Collection<String> candidates = new ArrayList<>();
        candidates.add(HomeCommandUtils.DEFAULT_HOME_NAME);
        context.actor().uuid().ifPresent(uuid ->
                candidates.addAll(homeService.findCachedHomeNames(uuid))
        );
        return candidates;
    }

    /**
     * 注销预加载监听器并清理缓存；已经启动的数据操作由 Home 服务收尾。
     */
    @Override
    public void close() {
        if (listeners.current() == null) {
            // 指令也会填充名称缓存，尚未绑定监听器时由提供器直接清理。
            homeService.clearCachedHomeNames();
        }
        listeners.close();
    }

    /**
     * 在异步预登录阶段触发 Home 名称预加载。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private static final class HomePreloadListener implements Listener, AutoCloseable {
        private final HomeService homes;
        private final ILogger logger;
        private volatile boolean closed;

        private HomePreloadListener(HomeService homes, ILogger logger) {
            this.homes = homes;
            this.logger = logger;
        }

        /** 预加载只传递玩家标识，不捕获登录事件。 */
        @EventHandler
        public void onPlayerPreLogin(AsyncPlayerPreLoginEvent event) {
            preload(event.getUniqueId());
        }

        /** 旧监听器停止提交，已开始的预加载由缓存所属的轮次裁决。 */
        private void preload(UUID playerUuid) {
            if (closed) {
                return;
            }
            homes.preloadHomeNames(playerUuid).whenComplete((ignored, exception) -> {
                if (!closed && exception != null) {
                    logger.warn(getClass().getName(),
                            "预加载玩家 " + playerUuid + " 的 Home 名称失败，将使用已有缓存。", exception);
                }
            });
        }

        /** 注册回滚与正常注销都要作废本轮已提交的预加载。 */
        @Override
        public void close() {
            if (!closed) {
                closed = true;
                try {
                    HandlerList.unregisterAll(this);
                } finally {
                    homes.clearCachedHomeNames();
                }
            }
        }
    }
}
