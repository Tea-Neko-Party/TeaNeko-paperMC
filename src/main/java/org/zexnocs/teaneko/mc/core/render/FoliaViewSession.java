package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

/**
 * 以登录代次和世界划分订阅。可见性、待发集合和任务句柄由同一把锁保护。
 * 不在锁内生成物品或发送数据包，发送时重新读取所属区块的最新图像。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
final class FoliaViewSession implements IFoliaViewObserver {
    /**
     * 已在当前连接上占用的编号及最后实际发出的图像，仅玩家实体域读写。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private record Sent(int id, FoliaDisplayImage image) {
    }

    private final ConcurrentMap<UUID, FoliaViewSession> sessions;
    private final ConcurrentMap<FoliaViewChunk, Set<FoliaViewSession>> watchers;
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaDisplayKey, FoliaDisplayImage>> images;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final Consumer<Player> rebind;
    private final FoliaOnlinePlayerRef reference;
    private final UUID world;
    private final Set<FoliaViewChunk> visible = new HashSet<>();
    private final Set<FoliaViewChunk> failed = new HashSet<>();
    private final Map<FoliaViewChunk, Boolean> dirty = new HashMap<>();
    private final Map<FoliaViewChunk, Map<FoliaDisplayKey, Sent>> sent = new HashMap<>();
    private boolean ready;
    private boolean stopped;
    private boolean reset;
    private @Nullable IFoliaDisplayConnection connection;
    private @Nullable CompletableFuture<Void> task;

    FoliaViewSession(FoliaOnlinePlayerRef reference, UUID world, FoliaExecutionService execution, ILogger logger,
                     ConcurrentMap<UUID, FoliaViewSession> sessions,
                     ConcurrentMap<FoliaViewChunk, Set<FoliaViewSession>> watchers,
                     ConcurrentMap<FoliaViewChunk, Map<FoliaDisplayKey, FoliaDisplayImage>> images,
                     Consumer<Player> rebind) {
        this.rebind = rebind;
        this.sessions = sessions;
        this.watchers = watchers;
        this.images = images;
        this.execution = execution;
        this.logger = logger;
        this.reference = reference;
        this.world = world;
    }

    boolean matches(FoliaOnlinePlayerRef player, UUID worldId) {
        return reference.equals(player) && world.equals(worldId);
    }

    /** 订阅建立过程中也可能关闭或换世界。 */
    void attach(IFoliaDisplayConnection link) {
        synchronized (this) {
            if (!stopped && sessions.get(reference.uuid()) == this) {
                connection = link;
                schedule();
                return;
            }
        }
        link.close();
        disconnected();
    }

    @Override
    public synchronized void ready(boolean available) {
        if (stopped || ready == available) {
            return;
        }
        ready = available;
        visible.forEach(chunk -> watch(chunk, available));
        schedule();
    }

    @Override
    public synchronized void chunk(int x, int z, boolean present) {
        if (stopped) {
            return;
        }
        var chunk = new FoliaViewChunk(world, x, z);
        if ((present ? visible.add(chunk) : visible.remove(chunk)) && ready) {
            watch(chunk, present);
            schedule();
        }
    }

    /** 跨世界传送期间可能没有玩家换世界事件，按已写出的重生包切换订阅。 */
    @Override
    public synchronized void reset() {
        if (!stopped) {
            reset = true;
            schedule();
        }
    }

    /** 在同一个键上原子增减观看者，空集合随最后一个观看者离开而释放。 */
    private void watch(FoliaViewChunk chunk, boolean present) {
        if (present) {
            watchers.compute(chunk, (key, group) -> {
                var current = group == null ? ConcurrentHashMap.<FoliaViewSession>newKeySet() : group;
                current.add(this);
                return current;
            });
            if (images.containsKey(chunk)) {
                dirty.putIfAbsent(chunk, false);
            }
        } else {
            watchers.computeIfPresent(chunk, (key, group) -> {
                group.remove(this);
                return group.isEmpty() ? null : group;
            });
            failed.remove(chunk);
            // 离开后同一轮又进入，也要撤销旧编号，再以最新快照重建。
            dirty.put(chunk, true);
        }
    }

    /** 失败时等下一次显式刷新，既能重发相同快照，也不会在故障期间自旋。 */
    synchronized void invalidate(FoliaViewChunk chunk, boolean changed) {
        if (!stopped && ready && visible.contains(chunk)
                && (changed || failed.contains(chunk) || dirty.containsKey(chunk))) {
            dirty.putIfAbsent(chunk, false);
            schedule();
        }
    }

    /** 仅在持有会话锁时调用。同一玩家在任一时刻最多有一份待发送任务。 */
    private void schedule() {
        if (stopped || connection == null || task != null || !reset && dirty.isEmpty()) {
            return;
        }
        try {
            var stage = execution.runForPlayer(reference, this::flush);
            task = stage.toCompletableFuture();
            stage.whenComplete((ignored, failure) -> {
                synchronized (this) {
                    task = null;
                    if (failure == null) {
                        schedule();
                    } else {
                        report(failure);
                    }
                }
            });
        } catch (RuntimeException failure) {
            report(failure);
        }
    }

    /** 离线或插件关闭造成的正常取消无需告警。 */
    private void report(Throwable failure) {
        var cause = TaskFuture.unwrapException(failure);
        if (!stopped && !(cause instanceof CancellationException)) {
            logger.warn("方块渲染", "玩家展示同步失败：" + reference.uuid(), cause);
        }
    }

    /** 每次将待处理区块移出队列。处理期间收到的变化留给下一轮，避免丢失最后一次更新。 */
    private void flush(Player player) {
        Map<FoliaViewChunk, Boolean> pending;
        IFoliaDisplayConnection link;
        boolean rebuild;
        synchronized (this) {
            if (stopped || connection == null) {
                return;
            }
            rebuild = reset;
            pending = Map.copyOf(dirty);
            dirty.clear();
            link = connection;
        }
        if (rebuild || !world.equals(player.getWorld().getUID())) {
            // 同一轮内来回传送可能回到原世界，仍需撤销旧编号并重放网络端的最新区块集合。
            disconnected();
            rebind.accept(player);
            return;
        }
        for (var entry : pending.entrySet()) {
            var chunk = entry.getKey();
            boolean show;
            synchronized (this) {
                if (stopped) {
                    return;
                }
                show = ready && visible.contains(chunk);
                failed.remove(chunk);
            }
            try {
                if (entry.getValue() || !show) {
                    var previous = sent.get(chunk);
                    if (previous != null && !previous.isEmpty()) {
                        link.remove(player, previous.values().stream().mapToInt(Sent::id).toArray());
                    }
                    sent.remove(chunk);
                }
                if (show) {
                    publish(player, link, chunk);
                }
            } catch (RuntimeException failure) {
                synchronized (this) {
                    if (!stopped && ready && visible.contains(chunk)) {
                        failed.add(chunk);
                    }
                    report(failure);
                }
            }
        }
    }

    /** 同组只同步变化的物品或矩阵。区块内淘汰的多个编号合并到一个移除包。 */
    private void publish(Player player, IFoliaDisplayConnection link, FoliaViewChunk chunk) {
        var latest = images.getOrDefault(chunk, Map.of());
        var known = sent.computeIfAbsent(chunk, ignored -> new HashMap<>());
        var removed = known.entrySet().stream().filter(item -> !latest.containsKey(item.getKey())).toList();
        if (!removed.isEmpty()) {
            link.remove(player, removed.stream().mapToInt(entry -> entry.getValue().id()).toArray());
            removed.forEach(entry -> known.remove(entry.getKey()));
        }
        latest.forEach((key, image) -> {
            var previous = known.get(key);
            if (previous == null) {
                int id = link.spawn(player, key.x(), key.y(), key.z(), key.bounds(), key.range(),
                        image.stack(), image.matrix(key));
                known.put(key, new Sent(id, image));
            } else if (!previous.image().equals(image)) {
                var old = previous.image();
                link.update(player, previous.id(), image.sameItem(old) ? null : image.stack(),
                        image.samePose(old) ? null : image.matrix(key), image.ticks());
                known.put(key, new Sent(previous.id(), image));
            }
        });
        if (known.isEmpty()) {
            sent.remove(chunk);
        }
    }

    /** 先使旧任务失效，再从锁外解绑网络端，防止与正在进入的网络回调互相等待。 */
    @Override
    public void disconnected() {
        IFoliaDisplayConnection link;
        CompletableFuture<Void> pending;
        synchronized (this) {
            if (stopped) {
                return;
            }
            stopped = true;
            sessions.remove(reference.uuid(), this);
            if (ready) {
                visible.forEach(chunk -> watch(chunk, false));
            }
            visible.clear();
            failed.clear();
            dirty.clear();
            pending = task;
            link = connection;
            connection = null;
        }
        if (pending != null) {
            pending.cancel(false);
        }
        if (link != null) {
            link.close();
        }
    }
}
