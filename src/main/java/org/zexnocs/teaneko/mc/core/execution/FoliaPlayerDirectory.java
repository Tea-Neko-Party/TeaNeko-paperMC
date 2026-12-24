package org.zexnocs.teaneko.mc.core.execution;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerHideEntityEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerShowEntityEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.stream.Collectors;

/**
 * 维护在线与历史玩家的线程安全身份快照，并在内部保留实体调度所需句柄。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
@TeaNekoInitializer(required = true, priority = 1000)
public final class FoliaPlayerDirectory implements ITeaNekoInitializer {
    private final RegistrationSlot<PlayerDirectoryListener> directory =
            new RegistrationSlot<>("玩家目录", PlayerDirectoryListener::close);

    /**
     * 从服务端快照初始化目录并注册玩家生命周期监听器。
     *
     * @param plugin 当前 Folia 插件
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        directory.register(() -> {
            var current = new PlayerDirectoryListener();
            for (OfflinePlayer player : plugin.getServer().getOfflinePlayers()) {
                current.remember(player.getUniqueId(), player.getName());
            }
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                current.playerJoined(player);
            }
            return current;
        }, current -> plugin.getServer().getPluginManager().registerEvents(current, plugin));
    }

    /** @return 当前在线连接的不可变快照，重新登录会产生新的连接标识 */
    public Set<FoliaOnlinePlayerRef> onlinePlayers() {
        var current = directory.current();
        return current == null ? Set.of() : current.onlinePlayers.values().stream()
                .map(PlayerHandle::reference)
                .collect(Collectors.toUnmodifiableSet());
    }

    /**
     * 根据名称或 UUID 查找在线玩家引用。
     *
     * @param input 玩家名或 UUID
     * @return 在线玩家引用
     */
    public Optional<FoliaOnlinePlayerRef> findOnline(String input) {
        var current = directory.current();
        return current == null ? Optional.empty() : current.findUuid(input)
                .map(current.onlinePlayers::get)
                .map(PlayerHandle::reference);
    }

    /**
     * 在指令入口绑定发送者的实际连接，避免异步回执被同一账号的新连接接收。
     *
     * @param player 实体执行域内的发送者
     * @return 当前登录的安全引用
     * @throws CancellationException 发送者的连接已经失效
     */
    public FoliaOnlinePlayerRef referenceOf(Player player) {
        return onlineHandle(player.getUniqueId())
                .filter(handle -> handle.player() == player)
                .map(PlayerHandle::reference)
                .orElseThrow(() -> new CancellationException("玩家连接已经失效。"));
    }

    /**
     * 只查询内存目录，已绑定连接的引用在玩家重新登录后仍然失效。
     *
     * @param reference 玩家引用
     * @return 当前是否仍可向该连接提交任务
     */
    public boolean isOnline(FoliaOnlinePlayerRef reference) {
        return onlineHandle(reference.uuid()).filter(handle -> reference.accepts(handle.reference())).isPresent();
    }

    /**
     * 根据名称或 UUID 查找历史玩家引用。
     *
     * @param input 玩家名或 UUID
     * @return 历史玩家引用
     */
    public Optional<FoliaKnownPlayerRef> findKnown(String input) {
        var current = directory.current();
        return current == null ? Optional.empty() : current.findUuid(input).map(current.knownPlayers::get);
    }

    /**
     * 获取全部历史玩家名称的不可变有序快照。
     *
     * @return 历史玩家名称
     */
    public List<String> knownPlayerNames() {
        var current = directory.current();
        return current == null ? List.of() : current.knownPlayers.values().stream()
                .map(FoliaKnownPlayerRef::name)
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    /**
     * 获取全部在线玩家名称的不可变快照。
     *
     * @return 在线玩家名称
     */
    public List<String> onlinePlayerNames() {
        var current = directory.current();
        return current == null ? List.of() : current.onlinePlayers.values().stream()
                .map(handle -> handle.reference().name())
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    /**
     * 在发送者所属实体线程获取其可见在线玩家名称。
     *
     * @param sender 补全请求的玩家
     * @return 可见在线玩家名称
     */
    public List<String> visibleOnlinePlayerNames(Player sender) {
        var current = directory.current();
        return current == null ? List.of() : current.onlinePlayers.values().stream()
                .filter(handle -> sender.canSee(handle.player()))
                .map(handle -> handle.reference().name())
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    /**
     * @param viewer 观察者身份
     * @param refresh 玩家上下线或该观察者的可见范围改变后的刷新信号
     * @return 当前目录的注销句柄
     * @throws CancellationException 当前目录已关闭
     */
    public AutoCloseable watchVisiblePlayers(UUID viewer, Runnable refresh) {
        var current = directory.current();
        if (current == null) {
            throw new CancellationException("玩家目录已关闭。");
        }
        return current.changes.watch(viewer, refresh);
    }

    /**
     * 获取在线玩家的内部调度句柄。
     *
     * @param uuid 玩家 UUID
     * @return 内部玩家句柄
     */
    Optional<PlayerHandle> onlineHandle(UUID uuid) {
        var current = directory.current();
        return current == null ? Optional.empty() : Optional.ofNullable(current.onlinePlayers.get(uuid));
    }

    /**
     * 注销监听器并清空全部运行期引用。
     */
    @Override
    public void close() {
        directory.close();
    }

    /**
     * 保存仅供执行域服务使用的在线实体句柄。
     *
     * @param player Bukkit 玩家对象
     * @param reference 安全玩家引用
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    record PlayerHandle(Player player, FoliaOnlinePlayerRef reference) {
    }

    /**
     * 每轮监听只更新自己的玩家索引。停服时先撤下整个目录，迟到事件无法写入新一轮。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.0.0
     * @version MC-1.8.0
     */
    private static final class PlayerDirectoryListener implements Listener, AutoCloseable {
        private volatile boolean closed;
        private final FoliaChangeListeners<UUID> changes = new FoliaChangeListeners<>();
        private final ConcurrentMap<UUID, PlayerHandle> onlinePlayers = new ConcurrentHashMap<>();
        private final ConcurrentMap<UUID, FoliaKnownPlayerRef> knownPlayers = new ConcurrentHashMap<>();
        private final ConcurrentMap<String, UUID> uuidByLowerName = new ConcurrentHashMap<>();

        private Optional<UUID> findUuid(String input) {
            if (input == null || input.isBlank()) {
                return Optional.empty();
            }
            try {
                return Optional.of(UUID.fromString(input));
            } catch (IllegalArgumentException ignored) {
                return Optional.ofNullable(uuidByLowerName.get(input.toLowerCase(Locale.ROOT)));
            }
        }

        private void playerJoined(Player player) {
            FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(
                    player.getUniqueId(), player.getName(), UUID.randomUUID()
            );
            onlinePlayers.put(reference.uuid(), new PlayerHandle(player, reference));
            remember(reference.uuid(), reference.name());
        }

        private void remember(UUID uuid, @Nullable String name) {
            if (name == null || name.isBlank()) {
                return;
            }
            knownPlayers.put(uuid, new FoliaKnownPlayerRef(uuid, name));
            uuidByLowerName.put(name.toLowerCase(Locale.ROOT), uuid);
        }

        /** 玩家进入自己的实体执行域后记录本次连接。 */
        @EventHandler
        public void onJoin(PlayerJoinEvent event) {
            if (!closed) {
                playerJoined(event.getPlayer());
                changes.changedAll();
            }
        }

        /** 退出时释放该玩家的调度句柄。 */
        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            var player = event.getPlayer();
            var id = player.getUniqueId();
            var handle = onlinePlayers.get(id);
            if (handle != null && handle.player() == player && onlinePlayers.remove(id, handle)) {
                changes.changedAll();
            }
        }

        /** 其他实体的显隐不影响可见玩家名录。 */
        @EventHandler
        public void onShow(PlayerShowEntityEvent event) {
            if (event.getEntity() instanceof Player) {
                changes.changed(event.getPlayer().getUniqueId());
            }
        }

        /** 仅刷新被改变可见性的观察者。 */
        @EventHandler
        public void onHide(PlayerHideEntityEvent event) {
            if (event.getEntity() instanceof Player) {
                changes.changed(event.getPlayer().getUniqueId());
            }
        }

        /** 异步预登录仅写入名称快照。 */
        @EventHandler
        public void onPreLogin(AsyncPlayerPreLoginEvent event) {
            if (!closed) {
                remember(event.getUniqueId(), event.getName());
            }
        }

        /** 释放本轮专属的玩家引用，不触碰下一轮的目录。 */
        @Override
        public void close() {
            if (closed) {
                return;
            }
            closed = true;
            HandlerList.unregisterAll(this);
            changes.close();
            onlinePlayers.clear();
            knownPlayers.clear();
            uuidByLowerName.clear();
        }
    }
}
