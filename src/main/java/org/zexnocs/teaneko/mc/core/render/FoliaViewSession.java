package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcFrame;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcTrack;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaNpcConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaScaledDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.view.IViewPacket;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 以登录代次和世界划分订阅。可见性、待发集合和任务句柄由同一把锁保护。
 * 不在锁内生成物品或发送数据包，发送时重新读取所属区块的最新图像。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.2
 * @version MC-1.10.0
 */
final class FoliaViewSession implements IFoliaViewObserver {
    /**
     * 已在当前连接上占用的编号及最后实际发出的图像，仅玩家实体域读写。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.5.0
     */
    private record Sent(int id, FoliaDisplayImage image) {
    }

    /**
     * 本次跟踪向连接提交的最后一帧。失去跟踪时由引导同时撤回展示和票据。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Projection(FoliaNpcTrack track, int id, @Nullable FoliaNpcFrame frame) {
    }

    private final ConcurrentMap<UUID, FoliaViewSession> sessions;
    private final ConcurrentMap<FoliaViewChunk, Set<FoliaViewSession>> watchers;
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaDisplayKey, FoliaDisplayImage>> images;
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaBlockPosition, FoliaLabelImage>> labels;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final Consumer<Player> rebind;
    private final FoliaOnlinePlayerRef reference;
    private final UUID world;
    private final Set<FoliaViewChunk> visible = new HashSet<>();
    private final Set<FoliaViewChunk> failed = new HashSet<>();
    private final Map<FoliaViewChunk, Boolean> dirty = new HashMap<>();
    private final Map<FoliaViewChunk, Map<FoliaDisplayKey, Sent>> sent = new HashMap<>();
    private final Map<FoliaViewChunk, Map<FoliaBlockPosition, FoliaLabelImage.Sent>> privateIds = new HashMap<>();
    private final FoliaGlassProjection glass;
    private final FoliaNpcScene npcs;
    private final Runnable npcUpdate = this::invalidateNpc;
    private final Map<UUID, Projection> projections = new HashMap<>();
    private boolean npcDirty;
    private long animationSequence;
    private @Nullable CompletableFuture<Void> animation;
    private final @Nullable FoliaClientChannel channel;
    private final ArrayDeque<IViewPacket> requests = new ArrayDeque<>();
    private @Nullable FoliaClientStream stream;
    private boolean revoked;
    private boolean ready;
    private boolean stopped;
    private boolean reset;
    private @Nullable IFoliaDisplayConnection connection;
    private @Nullable CompletableFuture<Void> task;

    FoliaViewSession(FoliaOnlinePlayerRef reference, UUID world, FoliaExecutionService execution, ILogger logger,
                     ConcurrentMap<UUID, FoliaViewSession> sessions,
                     ConcurrentMap<FoliaViewChunk, Set<FoliaViewSession>> watchers,
                     ConcurrentMap<FoliaViewChunk, Map<FoliaDisplayKey, FoliaDisplayImage>> images,
                     ConcurrentMap<FoliaViewChunk, Map<FoliaBlockPosition, FoliaLabelImage>> labels,
                     FoliaNpcScene npcs, FoliaGlassProjection glass,
                     @Nullable FoliaClientChannel channel, Consumer<Player> rebind) {
        this.npcs = npcs;
        this.glass = glass;
        this.channel = channel;
        this.rebind = rebind;
        this.sessions = sessions;
        this.watchers = watchers;
        this.images = images;
        this.labels = labels;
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
        boolean attached;
        boolean refresh = false;
        synchronized (this) {
            attached = !stopped && sessions.get(reference.uuid()) == this;
            if (attached) {
                connection = link;
                schedule();
                refresh = projections.keySet().stream().anyMatch(uuid -> npcs.current(uuid) != null);
            }
        }
        if (!attached) {
            link.close();
            disconnected();
        } else if (refresh) {
            invalidateNpc();
        }
    }

    @Override
    public synchronized void ready(boolean available) {
        if (stopped || ready == available) {
            return;
        }
        ready = available;
        if (!available) {
            requests.clear();
            revoked = channel != null;
        }
        visible.forEach(chunk -> watch(chunk, available));
        schedule();
    }

    /** 连接已核实原生配对和资源。普通人形只订阅 UUID，不启动动画。 */
    @Override
    public void mannequin(FoliaNpcTrack track, boolean active) {
        var uuid = track.entityUuid();
        CompletableFuture<Void> cancel = null;
        synchronized (this) {
            if (stopped || reset) {
                return;
            }
            if (active) {
                projections.put(uuid, new Projection(track, 0, null));
                npcs.watch(uuid, npcUpdate, true);
            } else {
                var old = projections.get(uuid);
                if (old == null || !old.track.equals(track)) {
                    return;
                }
                projections.remove(uuid);
                npcs.watch(uuid, npcUpdate, false);
                if (projections.values().stream().noneMatch(projection ->
                        projection.frame != null || npcs.current(projection.track.entityUuid()) != null)) {
                    animationSequence++;
                    npcDirty = false;
                    cancel = animation;
                    animation = null;
                }
            }
        }
        if (cancel != null) {
            cancel.cancel(false);
        }
        if (active && npcs.current(uuid) != null) {
            invalidateNpc();
        }
    }

    /** 同一刻内的位移和动作变化合并为一次，用最新姿势抢占原定的下一帧。 */
    private void invalidateNpc() {
        synchronized (this) {
            if (npcDirty || connection == null || stopped || reset || !ready || projections.isEmpty()) {
                return;
            }
            npcDirty = true;
        }
        scheduleNpc(0);
    }

    /** 只接收本次登录。控制队列有界，资源包回执到达前只暂存最近的主动声明。 */
    synchronized void receive(FoliaOnlinePlayerRef sender, IViewPacket request) {
        if (stopped || reset || channel == null || !reference.equals(sender)) {
            return;
        }
        if (request instanceof IViewPacket.Hello) {
            requests.clear();
        } else if (!ready || requests.size() >= 32) {
            return;
        }
        if (!requests.contains(request)) {
            requests.add(request);
            schedule();
        }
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

    /** 网络线程只检查当前连接已经收到的机身快照，不借用玩家或世界。 */
    @Override
    public synchronized boolean hideGlass(int x, int y, int z) {
        return !stopped && !reset && ready && visible.contains(new FoliaViewChunk(world, x >> 4, z >> 4))
                && glass.hidden(reference, new FoliaBlockPosition(world, x, y, z));
    }

    /** 整区块重发会覆盖客户端单格投影，展示实体和编号仍在。 */
    @Override
    public synchronized void chunkResent(int x, int z) {
        var chunk = new FoliaViewChunk(world, x, z);
        if (!stopped && !reset && ready && visible.contains(chunk)) {
            glass.resend(reference, chunk);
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
            if (images.containsKey(chunk) || labels.containsKey(chunk)
                    || channel != null && !channel.layers().snapshot(chunk).isEmpty()) {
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

    /** 只重核当前观察者可见区块中的本人标牌。即使上次没有权限，也要能原地恢复显示。 */
    synchronized void recheckLabels() {
        if (stopped || !ready || !(connection instanceof IFoliaScaledDisplayConnection)) {
            return;
        }
        for (var chunk : visible) {
            var local = labels.get(chunk);
            if (local != null && local.values().stream()
                    .anyMatch(image -> image.label().viewer().equals(reference.uuid()))) {
                dirty.putIfAbsent(chunk, false);
            }
        }
        schedule();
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
        if (stopped || connection == null || task != null
                || !reset && dirty.isEmpty() && !revoked && (!ready || requests.isEmpty())) {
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
        boolean revoke;
        List<IViewPacket> controls;
        synchronized (this) {
            if (stopped || connection == null) {
                return;
            }
            rebuild = reset;
            revoke = revoked;
            revoked = false;
            controls = ready ? List.copyOf(requests) : List.of();
            if (ready) {
                requests.clear();
            }
            pending = new HashMap<>(dirty);
            dirty.clear();
            link = connection;
        }
        if (rebuild || !world.equals(player.getWorld().getUID())) {
            // 同一轮内来回传送可能回到原世界，仍需撤销旧编号并重放网络端的最新区块集合。
            disconnected();
            rebind.accept(player);
            return;
        }
        if (revoke && channel != null && channel.resources != null && !channel.resources.available(player)) {
            channel.resources.revoked(reference);
        }
        boolean wasActive = stream != null && stream.active();
        boolean clientActive = false;
        if (channel != null && (stream != null || !controls.isEmpty())) {
            try {
                clientActive = synchronizeClient(player, channel, link, revoke, controls, pending);
            } catch (RuntimeException failure) {
                if (stream != null) {
                    try {
                        stream.signal(player, IViewPacket.Action.STOP);
                    } catch (RuntimeException cleanup) {
                        failure.addSuppressed(cleanup);
                    }
                    stream = null;
                }
                includeVisible(pending);
                logger.warn("方块渲染", "客户端外观同步失败，恢复虚拟展示：" + reference.uuid(), failure);
            }
            if (wasActive && !clientActive) {
                includeVisible(pending);
            }
        }
        for (var entry : pending.entrySet()) {
            var chunk = entry.getKey();
            boolean show;
            synchronized (this) {
                if (stopped) {
                    return;
                }
                show = !reset && ready && visible.contains(chunk);
                failed.remove(chunk);
            }
            try {
                if (link instanceof IFoliaScaledDisplayConnection scaled) {
                    publishLabels(player, scaled, chunk, show, entry.getValue() || wasActive != clientActive);
                }
                if (!clientActive && (entry.getValue() || !show)) {
                    var previous = sent.get(chunk);
                    if (previous != null && !previous.isEmpty()) {
                        link.remove(player, previous.values().stream().mapToInt(Sent::id).toArray());
                    }
                    sent.remove(chunk);
                }
                if (!clientActive && show) {
                    publish(player, link, chunk);
                }
                glass.display(player, reference, chunk, show, entry.getValue());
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

    /** 与网格发送队列独立。跨域调度与取消在会话锁外执行，迟到的旧任务不能撤掉新任务。 */
    private void scheduleNpc(long delayTicks) {
        long sequence;
        CompletableFuture<Void> previous;
        synchronized (this) {
            if (stopped || reset || !ready || projections.isEmpty() || delayTicks > 0 && npcDirty) {
                return;
            }
            sequence = ++animationSequence;
            previous = animation;
            animation = null;
        }
        if (previous != null) {
            previous.cancel(false);
        }
        CompletableFuture<Void> scheduled;
        try {
            Consumer<Player> send = player -> publishNpcs(player, sequence);
            var stage = delayTicks == 0 ? execution.runForPlayer(reference, send)
                    : execution.runForPlayerLater(reference, delayTicks, send);
            scheduled = stage.toCompletableFuture();
        } catch (RuntimeException failure) {
            scheduled = CompletableFuture.failedFuture(failure);
        }
        boolean obsolete;
        synchronized (this) {
            obsolete = stopped || reset || sequence != animationSequence;
            if (!obsolete) {
                animation = scheduled;
            }
        }
        if (obsolete) {
            scheduled.cancel(false);
        }
        scheduled.whenComplete((ignored, failure) -> {
            synchronized (this) {
                if (sequence != animationSequence || stopped) {
                    return;
                }
                npcDirty = false;
                animation = null;
            }
            if (failure != null) {
                report(failure);
            }
        });
    }

    /**
     * 每个观察者只为下一次可见姿势变化安排一次唤醒。投递期间若失去跟踪，
     * 连接会拒绝旧票据，旧帧也不能写回新订阅。
     */
    private void publishNpcs(Player player, long sequence) {
        List<Projection> pending;
        IFoliaNpcConnection link;
        synchronized (this) {
            if (stopped || reset || !ready || sequence != animationSequence
                    || !(connection instanceof IFoliaNpcConnection current)) {
                return;
            }
            animation = null;
            npcDirty = false;
            link = current;
            pending = List.copyOf(projections.values());
        }
        if (!world.equals(player.getWorld().getUID())) {
            return;
        }
        long delay = Long.MAX_VALUE;
        for (var sent : pending) {
            var uuid = sent.track.entityUuid();
            var pose = npcs.current(uuid);
            var sample = pose != null && pose.model() != null && pose.body().worldId().equals(world)
                    && pose.body().entityId() == sent.track.entityId()
                    ? pose.sample(TimeUnit.NANOSECONDS.toMillis(System.nanoTime())) : null;
            var frame = sample != null ? sample.frame() : null;
            if (!Objects.equals(frame, sent.frame) && npcs.current(uuid) == pose) {
                try {
                    int id = link.project(player, sent.track, sent.id, sent.frame, frame);
                    synchronized (this) {
                        projections.replace(uuid, sent, new Projection(sent.track, id, frame));
                    }
                } catch (RuntimeException failure) {
                    report(failure);
                    if (sent.frame != null) {
                        link.project(player, sent.track, sent.id, sent.frame, null);
                        synchronized (this) {
                            projections.replace(uuid, sent, new Projection(sent.track, 0, null));
                        }
                    }
                    continue;
                }
            }
            if (sample != null) {
                delay = Math.min(delay, sample.delayMs());
            }
        }
        if (delay != Long.MAX_VALUE) {
            scheduleNpc((delay + 49) / 50);
        }
    }

    /**
     * 私有标牌始终走当前连接的原版展示，不进入客户端公开图层或其激活时回收的编号集合。
     * 授权异常或发送中断时撤销本区块上次的结果，避免旧库存滞留。
     */
    private void publishLabels(Player player, IFoliaScaledDisplayConnection link, FoliaViewChunk chunk,
                               boolean show, boolean rebuild) {
        var latest = show ? labels.getOrDefault(chunk, Map.of()) : Map.<FoliaBlockPosition, FoliaLabelImage>of();
        var known = privateIds.get(chunk);
        if (known == null && latest.isEmpty()) {
            return;
        }
        if (known == null) {
            known = new HashMap<>();
        }
        try {
            var retained = known.entrySet().iterator();
            while (retained.hasNext()) {
                var entry = retained.next();
                var image = latest.get(entry.getKey());
                if (rebuild || image == null || !image.label().viewer().equals(reference.uuid())
                        || !image.compatible(entry.getValue())) {
                    link.remove(player, entry.getValue().ids());
                    retained.remove();
                }
            }
            for (var entry : latest.entrySet()) {
                var image = entry.getValue();
                if (!image.label().viewer().equals(reference.uuid())) {
                    continue;
                }
                var position = entry.getKey();
                var previous = known.get(position);
                if (!image.label().allowed().test(player) || !watching(chunk)
                        || labels.getOrDefault(chunk, Map.of()).get(position) != image) {
                    if (previous != null) {
                        link.remove(player, previous.ids());
                        known.remove(position);
                    }
                    continue;
                }
                known.put(position, image.send(player, link, position, previous));
            }
        } catch (RuntimeException failure) {
            for (var previous : known.values()) {
                try {
                    link.remove(player, previous.ids());
                } catch (RuntimeException cleanup) {
                    if (cleanup != failure) {
                        failure.addSuppressed(cleanup);
                    }
                    disconnected();
                    break;
                }
            }
            privateIds.remove(chunk);
            // 标牌失败不阻断本轮公开机身的更新和撤销。
            logger.warn("方块渲染", "私有标牌同步失败：" + reference.uuid(), failure);
            return;
        }
        if (known.isEmpty()) {
            privateIds.remove(chunk);
        } else {
            privateIds.put(chunk, known);
        }
    }

    /** 准备期间保留全部原版展示。确认前只发送首批，避免无应答的连接持续消耗带宽。 */
    private boolean synchronizeClient(Player player, FoliaClientChannel channel, IFoliaDisplayConnection link,
                                      boolean revoke, List<IViewPacket> controls,
                                      Map<FoliaViewChunk, Boolean> pending) {
        boolean preparing = false;
        if (revoke && stream != null) {
            stream.signal(player, IViewPacket.Action.STOP);
            stream = null;
        }
        for (var request : controls) {
            if (request instanceof IViewPacket.Hello hello) {
                if (stream != null) {
                    stream.signal(player, IViewPacket.Action.STOP);
                }
                stream = new FoliaClientStream(channel, player, world, hello.token());
                preparing = true;
                includeVisible(pending);
            } else if (stream != null && stream.matches(request)) {
                if (request instanceof IViewPacket.Signal signal) {
                    if (signal.action() == IViewPacket.Action.STOP) {
                        stream = null;
                    } else if (signal.action() == IViewPacket.Action.OUTLINE && !stream.outlines()) {
                        stream.outlinesOnly();
                        stream.catchUp(pending);
                        includeVisible(pending);
                    } else if (signal.action() == IViewPacket.Action.READY && stream.awaitingUpload()) {
                        preparing = true;
                        stream.catchUp(pending);
                        includeVisible(pending);
                    }
                } else if (request instanceof IViewPacket.Repair repair) {
                    var chunk = new FoliaViewChunk(world, repair.x(), repair.z());
                    if (watching(chunk)) {
                        stream.sync(player, chunk, true, true);
                    }
                }
            }
        }
        var current = stream;
        if (current == null) {
            return false;
        }
        if (!preparing && current.awaitingUpload()) {
            current.defer(pending);
            return false;
        }
        for (var entry : pending.entrySet()) {
            current.sync(player, entry.getKey(), watching(entry.getKey()), entry.getValue());
        }
        if (current.active() || current.outlines()) {
            return current.active();
        }
        if (!current.prepared(player)) {
            return false;
        }
        // 有序连接先撤本轮确实下发的虚拟编号，再授权本地绘制，其他连接的编号始终不变。
        if (!sent.isEmpty()) {
            int[] ids = sent.values().stream().flatMap(group -> group.values().stream()).mapToInt(Sent::id).toArray();
            link.remove(player, ids);
            sent.clear();
        }
        current.signal(player, IViewPacket.Action.ACTIVATE);
        return true;
    }

    private synchronized boolean watching(FoliaViewChunk chunk) {
        return !stopped && !reset && ready && visible.contains(chunk);
    }

    /** 只在连接切换时合并完整订阅，普通变更仍只扫描本次受影响的区块。 */
    private synchronized void includeVisible(Map<FoliaViewChunk, Boolean> pending) {
        visible.forEach(chunk -> pending.putIfAbsent(chunk, false));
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
        CompletableFuture<Void> timer;
        synchronized (this) {
            if (stopped) {
                return;
            }
            stopped = true;
            projections.keySet().forEach(uuid -> npcs.watch(uuid, npcUpdate, false));
            projections.clear();
            timer = animation;
            animation = null;
            sessions.remove(reference.uuid(), this);
            glass.forget(reference, world);
            if (ready) {
                visible.forEach(chunk -> watch(chunk, false));
            }
            visible.clear();
            failed.clear();
            dirty.clear();
            requests.clear();
            pending = task;
            link = connection;
            connection = null;
        }
        if (timer != null) {
            timer.cancel(false);
        }
        if (pending != null) {
            pending.cancel(false);
        }
        if (link != null) {
            link.close();
        }
    }
}
