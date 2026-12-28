package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaBundledPackTransport;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayTransport;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * 按玩家订阅区块，Region 只发布不可变图像，网络线程只提交可见性变化。
 * 每个连接的实体域批量比对已发送状态，无人观看时不创建物品或分配实体编号。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.2
 * @version MC-1.10.0
 */
final class FoliaVirtualDisplays implements IFoliaDisplayOutput, Listener {
    final FoliaNpcScene npcs = new FoliaNpcScene();
    private final FoliaGlassProjection glass;
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaDisplayKey, FoliaDisplayImage>> images =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaBlockPosition, FoliaLabelImage>> labels =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<FoliaViewChunk, Set<FoliaViewSession>> watchers = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, FoliaViewSession> sessions = new ConcurrentHashMap<>();
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final IFoliaDisplayTransport transport;
    private final UUID pack;
    private final String digest;
    private final ILogger logger;
    private volatile boolean closed;
    private volatile @Nullable FoliaClientChannel channel;
    private @Nullable FoliaPackResources resources;
    private @Nullable FoliaClientNotice notice;

    FoliaVirtualDisplays(FoliaExecutionService execution, FoliaPlayerDirectory players,
                         IFoliaDisplayTransport transport, UUID pack, String digest, ILogger logger) {
        this.execution = execution;
        this.players = players;
        this.transport = transport;
        this.pack = pack;
        this.digest = digest;
        this.logger = logger;
        this.glass = new FoliaGlassProjection(execution, players, logger, null, chunk -> notifyViewers(chunk, true));
    }

    @Override
    public FoliaGlassProjection glass() {
        return glass;
    }

    /** 可选通道注册失败不影响现有的虚拟输出。 */
    void open(JavaPlugin plugin) {
        if (Boolean.parseBoolean(System.getProperty("teaneko.render.client", "true"))) {
            if (transport instanceof IFoliaBundledPackTransport supported) {
                try {
                    resources = new FoliaPackResources(supported, pack, digest);
                } catch (IOException | RuntimeException failure) {
                    logger.warn("方块渲染", "无法登记同源内置资源，保留服务器推包。", failure);
                }
            }
            try {
                channel = new FoliaClientChannel(plugin, players, resources, (reference, request) -> {
                    var viewer = sessions.get(reference.uuid());
                    if (viewer != null) {
                        viewer.receive(reference, request);
                    }
                });
            } catch (RuntimeException failure) {
                if (resources != null) {
                    resources.close();
                    resources = null;
                }
                logger.warn("方块渲染", "无法启用可选客户端通道，保留原版虚拟展示。", failure);
                return;
            }
            try {
                var releases = FoliaClientRelease.load(plugin.getConfig(), logger);
                if (releases.isEmpty()) {
                    return;
                }
                var manager = plugin.getServer().getPluginManager();
                notice = new FoliaClientNotice(plugin.getDataFolder().toPath(), releases,
                        manager.isPluginEnabled("ViaVersion"), execution, players, logger);
                manager.registerEvents(notice, plugin);
            } catch (RuntimeException failure) {
                if (notice != null) {
                    notice.close();
                    notice = null;
                }
                logger.warn("方块渲染", "无法启用客户端安装提示，保留原版和本地绘制。", failure);
            }
        }
    }

    @Nullable FoliaPackResources resources() {
        return resources;
    }

    @Override
    public @Nullable FoliaViewLayers layers() {
        var current = channel;
        return current == null ? null : current.layers();
    }

    /** 玩家目录已在普通事件优先级绑定了本次登录。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        connect(event.getPlayer());
    }

    /** 玩家目录在普通优先级释放调度句柄，在此之前确认确实是同一次登录。 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        var viewer = current(event.getPlayer());
        if (viewer != null) {
            viewer.disconnected();
        }
    }

    /** 事件返回后才应用新模式，合并到下一次实体域同步，在原地切换时也重新核验私牌权限。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onModeChange(PlayerGameModeChangeEvent event) {
        var viewer = current(event.getPlayer());
        if (viewer != null) {
            viewer.recheckLabels();
        }
    }

    /** 只允许同一次登录、同一世界的事件变更订阅，旧连接可能已经被新登录接替。 */
    private @Nullable FoliaViewSession current(Player player) {
        var viewer = sessions.get(player.getUniqueId());
        try {
            return viewer != null && viewer.matches(players.referenceOf(player), player.getWorld().getUID())
                    ? viewer : null;
        } catch (CancellationException ignored) {
            return null;
        }
    }

    /** 仅在玩家实体域调用。订阅期间收到的已有区块在连接句柄交付后一次发送。 */
    void connect(Player player) {
        if (closed) {
            return;
        }
        var reference = players.referenceOf(player);
        var current = sessions.get(reference.uuid());
        var world = player.getWorld().getUID();
        if (current != null && current.matches(reference, world)) {
            return;
        }
        var viewer = new FoliaViewSession(reference, world, execution, logger,
                sessions, watchers, images, labels, npcs, glass, channel, this::connect);
        var previous = sessions.put(reference.uuid(), viewer);
        if (previous != null) {
            previous.disconnected();
        }
        if (closed) {
            viewer.disconnected();
            return;
        }
        try {
            viewer.attach(transport.observe(player, pack, digest, viewer));
        } catch (RuntimeException failure) {
            viewer.disconnected();
            logger.warn("方块渲染", "无法订阅玩家的区块：" + reference.uuid(), failure);
        }
    }

    @Override
    public void put(Block block, FoliaDisplayKey key, FoliaDisplayImage image) {
        commit(block, FoliaViewChunk.of(key.origin()), Set.of(), Map.of(key, image));
    }

    @Override
    public void remove(Block block, FoliaDisplayKey key) {
        commit(block, FoliaViewChunk.of(key.origin()), Set.of(key), Map.of());
    }

    /**
     * 同一区块只有所属 Region 写。玩家实体域只会读到完整的旧布局或新布局。
     * 内容不变时仍唤醒此前同步失败的连接，成功连接不重发。
     */
    @Override
    public void commit(Block block, FoliaViewChunk chunk, Set<FoliaDisplayKey> retired,
                       Map<FoliaDisplayKey, FoliaDisplayImage> updates) {
        if (closed) {
            return;
        }
        var layers = layers();
        boolean changed = layers != null && layers.commit(chunk);
        var previous = images.getOrDefault(chunk, Map.of());
        if (retired.isEmpty() && previous.entrySet().containsAll(updates.entrySet())) {
            notifyViewers(chunk, changed);
            return;
        }
        var next = new HashMap<>(previous);
        retired.forEach(next::remove);
        next.putAll(updates);
        if (next.isEmpty()) {
            images.remove(chunk);
        } else {
            images.put(chunk, Map.copyOf(next));
        }
        notifyViewers(chunk, true);
    }

    /** 单写者为方块所属 Region。只有新旧观察者需要重新验权，不能借用公开图层或广播通道。 */
    void label(FoliaViewFrame frame, @Nullable FoliaPrivateLabel label) {
        if (closed) {
            return;
        }
        var position = frame.position();
        var chunk = FoliaViewChunk.of(position);
        var previous = labels.getOrDefault(chunk, Map.of());
        var old = previous.get(position);
        if (old == null && label == null) {
            return;
        }
        var next = new HashMap<>(previous);
        if (label == null) {
            next.remove(position);
        } else {
            next.put(position, new FoliaLabelImage(frame.view().instance(), frame.view().rotation(), label));
        }
        if (next.isEmpty()) {
            labels.remove(chunk);
        } else {
            labels.put(chunk, Map.copyOf(next));
        }
        if (old != null && (label == null || !old.label().viewer().equals(label.viewer()))) {
            var former = sessions.get(old.label().viewer());
            if (former != null) {
                former.invalidate(chunk, true);
            }
        }
        if (label != null) {
            var current = sessions.get(label.viewer());
            if (current != null) {
                current.invalidate(chunk, true);
            }
        }
    }

    /** 即使客户端尚未收到区块移除包，世界卸载也要清理已经送达的对象。 */
    @Override
    public void unload(FoliaViewChunk chunk) {
        glass.unload(chunk);
        var layers = layers();
        boolean changed = layers != null && layers.unload(chunk);
        boolean hadLabels = labels.remove(chunk) != null;
        if (images.remove(chunk) != null || changed || hadLabels) {
            notifyViewers(chunk, true);
        }
    }

    private void notifyViewers(FoliaViewChunk chunk, boolean changed) {
        var observers = watchers.get(chunk);
        if (observers != null) {
            observers.forEach(viewer -> viewer.invalidate(chunk, changed));
        }
    }

    /** 先封闭提交入口，再解绑本次登录的连接与任务。 */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            HandlerList.unregisterAll(this);
            glass.close();
            if (notice != null) {
                notice.close();
                notice = null;
            }
            sessions.values().forEach(FoliaViewSession::disconnected);
            sessions.clear();
            watchers.clear();
            images.clear();
            labels.clear();
            var current = channel;
            channel = null;
            try {
                if (current != null) {
                    current.close();
                }
            } finally {
                if (resources != null) {
                    resources.close();
                    resources = null;
                }
            }
        }
    }
}
