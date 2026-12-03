package org.zexnocs.teaneko.mc.core.execution;

import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 维护在线与历史玩家的线程安全身份快照，并在内部保留实体调度所需句柄。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(required = true, priority = 1000)
public final class FoliaPlayerDirectory implements ITeaNekoInitializer {
    private final ConcurrentMap<UUID, PlayerHandle> onlinePlayers = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, FoliaKnownPlayerRef> knownPlayers = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, UUID> uuidByLowerName = new ConcurrentHashMap<>();
    private volatile Listener listener;

    /**
     * 从服务端快照初始化目录并注册玩家生命周期监听器。
     *
     * @param plugin 当前 Folia 插件
     */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (listener != null) {
            throw new IllegalStateException("Folia 玩家目录已经初始化。");
        }
        for (OfflinePlayer player : plugin.getServer().getOfflinePlayers()) {
            remember(player.getUniqueId(), player.getName());
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            playerJoined(player);
        }
        listener = new PlayerDirectoryListener(this);
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
    }

    /**
     * 根据名称或 UUID 查找在线玩家引用。
     *
     * @param input 玩家名或 UUID
     * @return 在线玩家引用
     */
    public Optional<FoliaOnlinePlayerRef> findOnline(String input) {
        return findUuid(input)
                .map(onlinePlayers::get)
                .map(PlayerHandle::reference);
    }

    /**
     * 根据名称或 UUID 查找历史玩家引用。
     *
     * @param input 玩家名或 UUID
     * @return 历史玩家引用
     */
    public Optional<FoliaKnownPlayerRef> findKnown(String input) {
        return findUuid(input).map(knownPlayers::get);
    }

    /**
     * 获取全部历史玩家名称的不可变有序快照。
     *
     * @return 历史玩家名称
     */
    public List<String> knownPlayerNames() {
        return knownPlayers.values().stream()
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
        return onlinePlayers.values().stream()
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
        return onlinePlayers.values().stream()
                .filter(handle -> sender.canSee(handle.player()))
                .map(handle -> handle.reference().name())
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    /**
     * 获取在线玩家的内部调度句柄。
     *
     * @param uuid 玩家 UUID
     * @return 内部玩家句柄
     */
    Optional<PlayerHandle> onlineHandle(UUID uuid) {
        return Optional.ofNullable(onlinePlayers.get(uuid));
    }

    /**
     * 注销监听器并清空全部运行期引用。
     */
    @Override
    public synchronized void close() {
        Listener currentListener = listener;
        listener = null;
        if (currentListener != null) {
            HandlerList.unregisterAll(currentListener);
        }
        onlinePlayers.clear();
        knownPlayers.clear();
        uuidByLowerName.clear();
    }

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
                player.getUniqueId(), player.getName()
        );
        onlinePlayers.put(reference.uuid(), new PlayerHandle(player, reference));
        remember(reference.uuid(), reference.name());
    }

    private void remember(UUID uuid, String name) {
        if (name == null || name.isBlank()) {
            return;
        }
        knownPlayers.put(uuid, new FoliaKnownPlayerRef(uuid, name));
        uuidByLowerName.put(name.toLowerCase(Locale.ROOT), uuid);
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
     * 将 Bukkit 玩家事件转换为目录中的不可变快照更新。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class PlayerDirectoryListener implements Listener {
        private final FoliaPlayerDirectory directory;

        private PlayerDirectoryListener(FoliaPlayerDirectory directory) {
            this.directory = directory;
        }

        @EventHandler
        public void onJoin(PlayerJoinEvent event) {
            directory.playerJoined(event.getPlayer());
        }

        @EventHandler
        public void onQuit(PlayerQuitEvent event) {
            directory.onlinePlayers.remove(event.getPlayer().getUniqueId());
        }

        @EventHandler
        public void onPreLogin(AsyncPlayerPreLoginEvent event) {
            directory.remember(event.getUniqueId(), event.getName());
        }
    }
}
