package org.zexnocs.teaneko.mc.core.render;

import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import io.papermc.paper.math.Position;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

/**
 * 机身已经显示时仅向该连接投影干燥屏障。实物始终是原玻璃，放置、碰撞、保护和存档都不改变。
 * 区域发布不可变区块快照，玩家实体域记录已发送版本，网络线程只查两者共同认可的实例。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaGlassProjection implements Listener, AutoCloseable {
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final ILogger logger;
    private final @Nullable UUID worldPack;
    private final @Nullable Consumer<FoliaViewChunk> invalidate;
    private final Set<FoliaOnlinePlayerRef> loaded = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<FoliaViewChunk, Map<FoliaBlockPosition, UUID>> chunks = new ConcurrentHashMap<>();
    private final ConcurrentMap<FoliaOnlinePlayerRef, ConcurrentMap<FoliaViewChunk, Map<FoliaBlockPosition, UUID>>>
            sent = new ConcurrentHashMap<>();
    private final ConcurrentMap<FoliaOnlinePlayerRef, Dig> digging = new ConcurrentHashMap<>();
    private volatile boolean closed;

    FoliaGlassProjection(FoliaExecutionService execution, FoliaPlayerDirectory players, ILogger logger,
                         @Nullable UUID worldPack, @Nullable Consumer<FoliaViewChunk> invalidate) {
        this.execution = execution;
        this.players = players;
        this.logger = logger;
        this.worldPack = worldPack;
        this.invalidate = invalidate;
        if (worldPack != null) {
            loaded.addAll(players.onlinePlayers());
        }
    }

    /** 同区块只由所属区域写入。植物、朝向和面板改变时复用原来的载体快照。 */
    void update(FoliaBlockPosition position, UUID instance) {
        var chunk = FoliaViewChunk.of(position);
        var previous = chunks.getOrDefault(chunk, Map.of());
        if (closed || instance.equals(previous.get(position))) {
            return;
        }
        var next = new HashMap<>(previous);
        next.put(position, instance);
        chunks.put(chunk, Map.copyOf(next));
        changed(chunk);
    }

    /** 只在机身增删时通知可见连接，通知和调度均在快照锁之外执行。 */
    private void changed(FoliaViewChunk chunk) {
        if (invalidate != null) {
            invalidate.accept(chunk);
        } else {
            // 无引导时，第一刻的实体调度可能早于原版放置回执和单格纠正。跨过这一刻再按当前快照发一次。
            for (var ref : loaded) {
                later(ref, 2, viewer -> display(viewer, ref, chunk,
                        loaded.contains(ref) && viewer.hasResourcePack(), false));
            }
        }
    }

    /**
     * 撤回独立机身时，真实玻璃可能留在原位，也可能在本次破坏事件结束后变成空气。
     * 等所属区域完成变更，只向看过旧机身的连接恢复仍在的玻璃。后续放置以新的快照为准。
     */
    void withdraw(Block block, FoliaBlockPosition position) {
        var key = FoliaViewChunk.of(position);
        List<FoliaOnlinePlayerRef> viewers;
        synchronized (this) {
            var previous = chunks.getOrDefault(key, Map.of());
            var instance = previous.get(position);
            if (closed || instance == null) {
                return;
            }
            viewers = sent.entrySet().stream()
                    .filter(entry -> instance.equals(entry.getValue().getOrDefault(key, Map.of()).get(position)))
                    .map(Map.Entry::getKey).toList();
            if (previous.size() == 1) {
                chunks.remove(key);
            } else {
                var next = new HashMap<>(previous);
                next.remove(position);
                chunks.put(key, Map.copyOf(next));
            }
        }
        changed(key);
        if (viewers.isEmpty() || block.getType() != Material.GLASS) {
            return;
        }
        execution.runAtBlockLater(block, 1, current -> {
            if (closed || current.getType() != Material.GLASS || chunks.getOrDefault(key, Map.of()).containsKey(position)) {
                return;
            }
            for (var ref : viewers) {
                later(ref, 1, viewer -> {
                    if (viewer.getWorld().getUID().equals(key.world())
                            && viewer.isChunkSent(Chunk.getChunkKey(key.x(), key.z()))
                            && !chunks.getOrDefault(key, Map.of()).containsKey(position)) {
                        viewer.sendBlockChange(new Location(viewer.getWorld(), position.x(), position.y(), position.z()),
                                Material.GLASS.createBlockData());
                    }
                });
            }
        }).whenComplete((ignored, error) -> {
            if (!closed && error != null && !(error instanceof CancellationException)
                    && !(error.getCause() instanceof CancellationException)) {
                logger.warn("方块渲染", "撤回玻璃载体投影失败：" + position, error);
            }
        });
    }

    void unload(FoliaViewChunk chunk) {
        chunks.remove(chunk);
    }

    /** 只对已发送、尚未被替换且未在本连接挖掘的实例改写玻璃更新。 */
    boolean hidden(FoliaOnlinePlayerRef ref, FoliaBlockPosition position) {
        var delivered = sent.get(ref);
        if (closed || delivered == null) {
            return false;
        }
        var key = FoliaViewChunk.of(position);
        var instance = delivered.getOrDefault(key, Map.of()).get(position);
        return instance != null && instance.equals(chunks.getOrDefault(key, Map.of()).get(position))
                && !new Dig(position, instance).equals(digging.get(ref));
    }

    /** 仅在连接已收到机身后调用。取消资源包时还原仍属于原实例的玻璃，拆机后的实际方块由服务端同步。 */
    void display(Player viewer, FoliaOnlinePlayerRef ref, FoliaViewChunk key, boolean show, boolean force) {
        var delivered = sent.get(ref);
        var previous = delivered == null ? null : delivered.get(key);
        var current = chunks.get(key);
        if (closed || previous == null && (!show || current == null)) {
            return;
        }
        boolean visible = viewer.getWorld().getUID().equals(key.world())
                && viewer.isChunkSent(Chunk.getChunkKey(key.x(), key.z()));
        if (!visible || !show || current == null) {
            if (previous != null) {
                delivered.remove(key);
                if (visible && current != null) {
                    var changes = new HashMap<Position, BlockData>();
                    previous.forEach((position, id) -> {
                        if (id.equals(current.get(position))) {
                            changes.put(Position.block(position.x(), position.y(), position.z()),
                                    Material.GLASS.createBlockData());
                        }
                    });
                    if (!changes.isEmpty()) {
                        viewer.sendMultiBlockChange(changes);
                    }
                }
            }
            return;
        }
        if (!force && previous == current) {
            return;
        }
        var changes = new HashMap<Position, BlockData>();
        current.forEach((position, id) -> {
            if ((force || previous == null || !id.equals(previous.get(position)))
                    && !new Dig(position, id).equals(digging.get(ref))) {
                changes.put(Position.block(position.x(), position.y(), position.z()), Material.BARRIER.createBlockData());
            }
        });
        // 机身已送达。与撤回互斥地登记本次发送，防止撤回漏掉正在发包的连接。锁内不调用玩家 API。
        ConcurrentMap<FoliaViewChunk, Map<FoliaBlockPosition, UUID>> target;
        synchronized (this) {
            if (closed || chunks.get(key) != current) {
                return;
            }
            target = sent.computeIfAbsent(ref, ignored -> new ConcurrentHashMap<>());
            target.put(key, current);
        }
        if (!changes.isEmpty()) {
            try {
                viewer.sendMultiBlockChange(changes);
            } catch (RuntimeException | Error failure) {
                if (previous == null) {
                    target.remove(key, current);
                } else {
                    target.replace(key, current, previous);
                }
                throw failure;
            }
        }
    }

    /** 重发区块只会丢失客户端的方块替身，无需重建机身或重新分配展示编号。 */
    void resend(FoliaOnlinePlayerRef ref, FoliaViewChunk key) {
        var delivered = sent.get(ref);
        if (delivered != null && delivered.containsKey(key)) {
            later(ref, 1, player -> {
                if (sent.get(ref) == delivered && delivered.containsKey(key)) {
                    display(player, ref, key, true, true);
                }
            });
        }
    }

    /** 原版屏障没有生存挖掘进度。仅对已放行的挖掘者短暂还原真玻璃，由客户端继续原版长按和取消。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void damage(BlockDamageEvent event) {
        var block = event.getBlock();
        if (closed || block.getType() != Material.GLASS) {
            return;
        }
        var player = event.getPlayer();
        var ref = players.referenceOf(player);
        var position = FoliaBlockPosition.capture(block);
        var instance = chunks.getOrDefault(FoliaViewChunk.of(position), Map.of()).get(position);
        if (instance == null || !hidden(ref, position)) {
            return;
        }
        if (event.isCancelled() || event.getInstaBreak()) {
            restore(ref, position);
            return;
        }
        var current = new Dig(position, instance);
        var previous = digging.put(ref, current);
        if (previous != null && !previous.position().equals(position)) {
            restore(ref, previous.position());
        }
        player.sendBlockChange(block.getLocation(), block.getBlockData());
        // 超时只收起临时显示。绝不按计时推断玩家完成了挖掘，也不合成破坏事件。
        float speed = block.getBreakSpeed(player);
        long timeout = speed > 0 ? Math.min(1200, (long) Math.ceil(1.0 / speed) + 40) : 1200;
        later(ref, timeout, viewer -> {
            if (digging.get(ref) == current && digging.remove(ref, current)) {
                cover(viewer, ref, position);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void aborted(BlockDamageAbortEvent event) {
        endDig(event.getPlayer(), event.getBlock());
    }

    /** 无论拆机是否获准，下一刻以服务器实际保留的展示为准。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void broken(BlockBreakEvent event) {
        endDig(event.getPlayer(), event.getBlock());
    }

    private void endDig(Player player, Block block) {
        if (closed || block.getType() != Material.GLASS) {
            return;
        }
        var ref = players.referenceOf(player);
        var position = FoliaBlockPosition.capture(block);
        var current = digging.get(ref);
        if (current != null && current.position().equals(position)) {
            digging.remove(ref, current);
        }
        restore(ref, position);
    }

    /** 无独立引导时，原版拒绝使用方块会在事件结束后向点击者重发实物。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void interacted(PlayerInteractEvent event) {
        var block = event.getClickedBlock();
        if (!closed && worldPack != null && block != null && block.getType() == Material.GLASS) {
            restore(players.referenceOf(event.getPlayer()), FoliaBlockPosition.capture(block));
        }
    }

    private void restore(FoliaOnlinePlayerRef ref, FoliaBlockPosition position) {
        if (hidden(ref, position)) {
            later(ref, 1, player -> cover(player, ref, position));
        }
    }

    private void cover(Player viewer, FoliaOnlinePlayerRef ref, FoliaBlockPosition position) {
        if (hidden(ref, position) && viewer.getWorld().getUID().equals(position.worldId())
                && viewer.isChunkSent(Chunk.getChunkKey(position.chunkX(), position.chunkZ()))) {
            viewer.sendBlockChange(new Location(viewer.getWorld(), position.x(), position.y(), position.z()),
                    Material.BARRIER.createBlockData());
        }
    }

    /** 玩家退休或插件关闭时停止补发。 */
    private void later(FoliaOnlinePlayerRef ref, long delay, Consumer<Player> action) {
        execution.runForPlayerLater(ref, delay, player -> {
            if (!closed) {
                action.accept(player);
            }
        }).whenComplete((ignored, error) -> {
            if (!closed && error != null && !(error instanceof CancellationException)
                    && !(error.getCause() instanceof CancellationException)) {
                logger.warn("方块渲染", "同步玻璃载体失败：" + ref.uuid(), error);
            }
        });
    }

    /** 退服后仍会派发一批收块撤销事件。旧连接既不能借用新登录，也不再持有待清理的视图。 */
    private @Nullable FoliaOnlinePlayerRef connection(Player viewer) {
        try {
            return players.referenceOf(viewer);
        } catch (CancellationException retired) {
            return null;
        }
    }

    /** 虚拟连接由引导核对包和可见区块。实体展示仅采用本服同版包的成功回执。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(PlayerJoinEvent event) {
        var viewer = event.getPlayer();
        var ref = worldPack != null && viewer.hasResourcePack() ? connection(viewer) : null;
        if (ref != null) {
            loaded.add(ref);
            chunks.keySet().forEach(key -> display(viewer, ref, key, true, false));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void pack(PlayerResourcePackStatusEvent event) {
        if (worldPack == null) {
            return;
        }
        var viewer = event.getPlayer();
        var ref = connection(viewer);
        if (ref == null) {
            return;
        }
        if (worldPack.equals(event.getID())
                && event.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) {
            loaded.add(ref);
            chunks.keySet().forEach(key -> display(viewer, ref, key, true, false));
        } else {
            loaded.remove(ref);
            var delivered = sent.get(ref);
            if (delivered != null) {
                delivered.keySet().forEach(key -> display(viewer, ref, key, false, false));
            }
            digging.remove(ref);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void sent(PlayerChunkLoadEvent event) {
        if (worldPack == null || chunks.isEmpty()) {
            return;
        }
        var viewer = event.getPlayer();
        var chunk = event.getChunk();
        var key = new FoliaViewChunk(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        if (!chunks.containsKey(key)) {
            return;
        }
        var ref = connection(viewer);
        if (ref != null && loaded.contains(ref) && viewer.hasResourcePack()) {
            display(viewer, ref, key, true, true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void forgotten(PlayerChunkUnloadEvent event) {
        if (worldPack == null || sent.isEmpty()) {
            return;
        }
        var ref = connection(event.getPlayer());
        var delivered = ref == null ? null : sent.get(ref);
        if (delivered != null) {
            var chunk = event.getChunk();
            delivered.remove(new FoliaViewChunk(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void changedWorld(PlayerChangedWorldEvent event) {
        var ref = connection(event.getPlayer());
        if (ref != null) {
            forget(ref, event.getFrom().getUID());
        }
    }

    void forget(FoliaOnlinePlayerRef ref, UUID world) {
        var delivered = sent.get(ref);
        if (delivered != null) {
            delivered.keySet().removeIf(key -> key.world().equals(world));
        }
        digging.computeIfPresent(ref, (key, dig) -> dig.position().worldId().equals(world) ? null : dig);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void quit(PlayerQuitEvent event) {
        var ref = connection(event.getPlayer());
        if (ref != null) {
            loaded.remove(ref);
            sent.remove(ref);
            digging.remove(ref);
        }
    }

    /** 关服由连接关闭清理。单独停用插件时只撤回同一连接已经收到且仍属于原实例的投影。 */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            HandlerList.unregisterAll(this);
            sent.forEach((ref, delivered) -> {
                var valid = new HashSet<FoliaBlockPosition>();
                delivered.forEach((key, cells) -> {
                    var current = chunks.getOrDefault(key, Map.of());
                    cells.forEach((position, instance) -> {
                        if (instance.equals(current.get(position))) {
                            valid.add(position);
                        }
                    });
                });
                if (valid.isEmpty()) {
                    return;
                }
                var positions = Set.copyOf(valid);
                execution.retirePlayerView(ref, viewer -> {
                    var world = viewer.getWorld().getUID();
                    var changes = new HashMap<Position, BlockData>();
                    for (var position : positions) {
                        if (world.equals(position.worldId())
                                && viewer.isChunkSent(Chunk.getChunkKey(position.chunkX(), position.chunkZ()))) {
                            changes.put(Position.block(position.x(), position.y(), position.z()),
                                    Material.GLASS.createBlockData());
                        }
                    }
                    if (!changes.isEmpty()) {
                        viewer.sendMultiBlockChange(changes);
                    }
                }).whenComplete((ignored, failure) -> {
                    if (failure != null && !(failure instanceof CancellationException)
                            && !(failure.getCause() instanceof CancellationException)) {
                        logger.warn("方块渲染", "停用时撤回玻璃载体失败：" + ref.uuid(), failure);
                    }
                });
            });
            chunks.clear();
            loaded.clear();
            sent.clear();
            digging.clear();
        }
    }

    /**
     * 仅在当前玩家持有这次挖掘时允许原玻璃透出。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Dig(FoliaBlockPosition position, UUID instance) {
    }
}
