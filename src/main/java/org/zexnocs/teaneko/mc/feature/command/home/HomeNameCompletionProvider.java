package org.zexnocs.teaneko.mc.feature.command.home;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.completion.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 提供当前玩家的 Home 名称内存补全，并异步维护登录预加载任务。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 150)
public final class HomeNameCompletionProvider
        implements IFoliaCommandCompletionProvider, ITeaNekoInitializer {
    private final HomeService homeService;
    private final ILogger logger;
    private final Set<CompletableFuture<?>> preloadTasks = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean active = new AtomicBoolean();
    private volatile Listener listener;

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
    public synchronized void initialize(JavaPlugin plugin) {
        active.set(true);
        listener = new HomePreloadListener(this);
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            preloadSafely(player.getUniqueId());
        }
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

    private void preloadSafely(UUID playerUuid) {
        if (!active.get()) {
            return;
        }
        CompletableFuture<Void> task = homeService.preloadHomeNames(playerUuid)
                .toCompletableFuture();
        preloadTasks.add(task);
        task.whenComplete((ignored, exception) -> {
            preloadTasks.remove(task);
            if (exception != null) {
                logger.warn(
                        getClass().getName(),
                        "预加载玩家 " + playerUuid + " 的 Home 名称失败，将使用已有缓存。",
                        exception
                );
            }
            if (!active.get()) {
                homeService.clearCachedHomeNames();
            }
        });
    }

    /**
     * 注销监听器、取消预加载任务并清理缓存。
     */
    @Override
    public synchronized void close() {
        active.set(false);
        Listener currentListener = listener;
        listener = null;
        if (currentListener != null) {
            HandlerList.unregisterAll(currentListener);
        }
        preloadTasks.forEach(task -> task.cancel(false));
        preloadTasks.clear();
        homeService.clearCachedHomeNames();
    }

    /**
     * 在异步预登录阶段触发 Home 名称预加载。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    private static final class HomePreloadListener implements Listener {
        private final HomeNameCompletionProvider completionProvider;

        private HomePreloadListener(HomeNameCompletionProvider completionProvider) {
            this.completionProvider = completionProvider;
        }

        @EventHandler
        public void onPlayerPreLogin(AsyncPlayerPreLoginEvent event) {
            completionProvider.preloadSafely(event.getUniqueId());
        }
    }
}
