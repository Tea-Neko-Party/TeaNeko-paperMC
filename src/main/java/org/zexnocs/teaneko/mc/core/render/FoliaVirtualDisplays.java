package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayTransport;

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
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
final class FoliaVirtualDisplays implements IFoliaDisplayOutput, Listener {
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaDisplayKey, FoliaDisplayImage>> images =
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

    FoliaVirtualDisplays(FoliaExecutionService execution, FoliaPlayerDirectory players,
                         IFoliaDisplayTransport transport, UUID pack, String digest, ILogger logger) {
        this.execution = execution;
        this.players = players;
        this.transport = transport;
        this.pack = pack;
        this.digest = digest;
        this.logger = logger;
    }

    /** 玩家目录已在普通事件优先级绑定了本次登录。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        connect(event.getPlayer());
    }

    /** 玩家目录在普通优先级释放调度句柄，在此之前确认确实是同一次登录。 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        var player = event.getPlayer();
        var viewer = sessions.get(player.getUniqueId());
        if (viewer != null) {
            try {
                if (viewer.matches(players.referenceOf(player), player.getWorld().getUID())) {
                    viewer.disconnected();
                }
            } catch (CancellationException ignored) {
                // 旧连接已被新登录接替，不能撤销新的订阅。
            }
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
                sessions, watchers, images, this::connect);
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

    /** 重复发布相同内容时，仅唤醒上次没有同步成功的连接。 */
    @Override
    public void put(Block block, FoliaDisplayKey key, FoliaDisplayImage image) {
        if (closed) {
            return;
        }
        var chunk = FoliaViewChunk.of(key.origin());
        var group = images.computeIfAbsent(chunk, ignored -> new ConcurrentHashMap<>());
        boolean changed = !image.equals(group.put(key, image));
        notifyViewers(chunk, changed);
    }

    @Override
    public void remove(Block block, FoliaDisplayKey key) {
        var chunk = FoliaViewChunk.of(key.origin());
        var group = images.get(chunk);
        if (group != null && group.remove(key) != null) {
            if (group.isEmpty()) {
                images.remove(chunk, group);
            }
            notifyViewers(chunk, true);
        }
    }

    /** 即使客户端尚未收到区块移除包，世界卸载也要清理已经送达的对象。 */
    @Override
    public void unload(FoliaViewChunk chunk) {
        if (images.remove(chunk) != null) {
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
            sessions.values().forEach(FoliaViewSession::disconnected);
            sessions.clear();
            watchers.clear();
            images.clear();
        }
    }
}
