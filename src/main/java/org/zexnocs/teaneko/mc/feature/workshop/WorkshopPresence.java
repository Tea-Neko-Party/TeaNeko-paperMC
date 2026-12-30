package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * 分离已登记的离线位置与本次加载凭据。同步段内只做内存仲裁，不访问世界、
 * 等待数据库或调用业务钩子。每次重新加载都领取新代次。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@Service
final class WorkshopPresence implements AutoCloseable {
    private final FoliaExecutionService execution;
    private final FoliaBlockService blocks;
    private final WorkshopStore store;
    private final Map<UUID, MachineRef> instances = new ConcurrentHashMap<>();
    private final Map<WorkshopArea, Map<FoliaBlockPosition, MachineRef>> positions = new ConcurrentHashMap<>();
    private final Map<MachineRef, WorkshopAnchor> checking = new HashMap<>();
    private final Map<MachineRef, Long> loaded = new HashMap<>();
    private final Set<MachineRef> busy = new HashSet<>();
    private final Map<MachineRef, CompletableFuture<Void>> removing = new HashMap<>();
    private final CompletableFuture<Void> initialScan = new CompletableFuture<>();
    private final CompletableFuture<Void> activated = new CompletableFuture<>();
    private final Map<UUID, Long> changes = new HashMap<>();
    private boolean scanned;
    private boolean active;
    private long generation;
    private boolean closed;

    WorkshopPresence(FoliaExecutionService execution, FoliaBlockService blocks, WorkshopStore store) {
        this.execution = execution;
        this.blocks = blocks;
        this.store = store;
    }

    /** 同一坐标或实例出现第二个归属时保留先前记录，交给恢复流程核查。 */
    synchronized boolean register(MachineRef ref) {
        if (closed || instances.containsKey(ref.instanceId())) {
            return false;
        }
        var group = positions.computeIfAbsent(WorkshopArea.at(ref.position()), ignored -> new ConcurrentHashMap<>());
        if (group.putIfAbsent(ref.position(), ref) != null) {
            return false;
        }
        instances.put(ref.instanceId(), ref);
        return true;
    }

    @Nullable MachineRef at(FoliaBlockPosition position) {
        return positions.getOrDefault(WorkshopArea.at(position), Map.of()).get(position);
    }

    @Nullable MachineRef find(UUID id) {
        return instances.get(id);
    }

    List<MachineRef> registered(WorkshopArea area) {
        return List.copyOf(positions.getOrDefault(area, Map.of()).values());
    }

    /** 重叠的加载、补扫与放置只能接管一次同一标记，开始保存后暂停该机器的业务写入。 */
    synchronized @Nullable WorkshopAnchor beginCheck(WorkshopAnchor marker) {
        return checking.putIfAbsent(marker.ref(), marker);
    }

    /** 只归还本次核对的占位，迟到的回调不得解除另一轮保护。 */
    synchronized void endCheck(WorkshopAnchor marker) {
        checking.remove(marker.ref(), marker);
    }

    /** 启动补扫尚未开放业务时，已核验的加载也不能由重复回调再次接管。 */
    synchronized boolean canLoad(MachineRef ref) {
        return !closed && !checking.containsKey(ref) && !loaded.containsKey(ref) && ref.equals(find(ref.instanceId()))
                && !removing.containsKey(ref) && !store.uncertain(ref);
    }

    synchronized boolean load(MachineRef ref) {
        if (!canLoad(ref) || store.current(ref) == null) {
            return false;
        }
        loaded.put(ref, ++generation);
        changes.put(ref.ownerId(), generation);
        return true;
    }

    synchronized boolean unload(MachineRef ref) {
        if (loaded.remove(ref) == null) {
            return false;
        }
        changes.put(ref.ownerId(), ++generation);
        return true;
    }

    synchronized long epoch(MachineRef ref) {
        return !active || removing.containsKey(ref) ? -1 : loaded.getOrDefault(ref, -1L);
    }

    synchronized boolean pending(MachineRef ref) {
        return closed || checking.containsKey(ref) || store.uncertain(ref)
                || removing.containsKey(ref) || store.current(ref) == null;
    }

    /** 必须在对应玩家实体域内调用。现场权限以实际连接、建造资格、归属及可触达距离共同判定。 */
    boolean authorized(Player player, MachineRef ref) {
        return mayQuery(player, ref) && !pending(ref);
    }

    /** 原号只读查询仍须现场验权，但不因本票的未决保护而把未知结果伪报成拒绝。 */
    boolean mayQuery(Player player, MachineRef ref) {
        return epoch(ref) >= 0 && store.current(ref) != null && reachable(player, ref);
    }

    /** 只有已经取得本票的拆除事件允许复核被自身锁定的原代次。 */
    boolean mayRemove(Player actor, MachineRef ref, long epoch) {
        if (!reachable(actor, ref)) {
            return false;
        }
        synchronized (this) {
            var event = removing.get(ref);
            return active && !closed && epoch >= 0 && loaded.getOrDefault(ref, -1L) == epoch
                    && event != null && !event.isDone() && !store.uncertain(ref);
        }
    }

    /** 同步读取借用的玩家，不在目录锁内操作实体。 */
    private static boolean reachable(Player player, MachineRef ref) {
        if (!player.isOnline() || !player.getUniqueId().equals(ref.ownerId())
                || player.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        var position = ref.position();
        var eye = player.getEyeLocation();
        if (!eye.getWorld().getUID().equals(position.worldId())) {
            return false;
        }
        double x = eye.getX() - position.x() - 0.5;
        double y = eye.getY() - position.y() - 0.5;
        double z = eye.getZ() - position.z() - 0.5;
        return x * x + y * y + z * z <= 36;
    }

    /** 三档盆均使用玻璃，不能仅凭现场与持久身份一致就接管错误载体。 */
    boolean matches(Block block, MachineRef ref) {
        var identity = blocks.find(block).orElse(null);
        return identity != null && ref.type().equals(identity.type()) && ref.instanceId().equals(identity.instanceId())
                && block.getType() == identity.carrier()
                && (!PlanterTier.isPlanter(ref.type()) || identity.carrier() == Material.GLASS);
    }

    /**
     * 封存跨区复核所需的入口、各机加载代次和入口条件，持区回调不接触业务写集。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    record Inspection(MachineRef entry, Map<MachineRef, Long> epochs, @Nullable Predicate<Block> site) {
    }

    /** 各 Region 并行核验，在入口机身原地复核业务条件，最终仍在同一个临界区内比对代次。 */
    CompletionStage<Boolean> inspect(Inspection inspection) {
        var checks = inspection.epochs().entrySet().stream().map(pair -> {
            var ref = pair.getKey();
            var condition = inspection.entry().equals(ref) ? inspection.site() : null;
            return execution.runAtBlock(ref.position(), block -> {
                if (epoch(ref) != pair.getValue() || !matches(block, ref) || condition != null && !condition.test(block)) {
                    throw new java.util.concurrent.CancellationException("工坊机器的加载代次、实物或现场条件已改变。");
                }
            }).toCompletableFuture();
        }).toArray(CompletableFuture<?>[]::new);
        return CompletableFuture.allOf(checks).handle((unused, error) -> {
            if (error == null) {
                return true;
            }
            if (error instanceof java.util.concurrent.CancellationException
                    || error.getCause() instanceof java.util.concurrent.CancellationException) {
                return false;
            }
            throw new IllegalStateException("工坊机器现场复核失败。", error);
        });
    }

    /** 所有已加载区块的旧拆机号均已登记，锁外放行关系清理，避免先扫到的机器改写后扫到的原修订。 */
    boolean scanned() {
        synchronized (this) {
            if (closed || scanned) {
                return false;
            }
            scanned = true;
        }
        initialScan.complete(null);
        return true;
    }

    /** 已载入的外部待办需要在首次回调中核销原票，不能在观察者初始化前按未就绪退出。 */
    CompletionStage<Void> restored() {
        return activated.minimalCompletionStage();
    }

    /** 观察者就绪回调执行时可获知目录已完成补扫，但现场操作仍须等待全部观察者返回。 */
    synchronized boolean ready() {
        return scanned && !closed;
    }

    /** 在同一临界区发布入口并取得补扫期间已核对的在线实物，避免漏掉跨越启动点的装卸。 */
    List<MachineRef> activate() {
        List<MachineRef> snapshot;
        synchronized (this) {
            if (!ready() || active) {
                throw new IllegalStateException("工坊目录尚未恢复、已停用或已完成开放。");
            }
            active = true;
            snapshot = List.copyOf(loaded.keySet());
        }
        activated.complete(null);
        return snapshot;
    }

    synchronized boolean active() {
        return active;
    }

    /** 一个放置者的离线候选也会影响首件判定，其他放置者装卸不影响本次报价。 */
    synchronized long loadedSet(UUID owner) {
        return active ? changes.getOrDefault(owner, 0L) : -1;
    }

    synchronized boolean valid(Map<MachineRef, Long> epochs, UUID owner, @Nullable Long expectedSet) {
        if (!active || expectedSet != null && expectedSet != loadedSet(owner)) {
            return false;
        }
        return epochs.entrySet().stream().allMatch(entry ->
                entry.getValue().equals(loaded.get(entry.getKey())) && !pending(entry.getKey()));
    }

    /** 状态受理点与破坏事件共用同一个临界区。离线关系也不能和拆除重叠。 */
    synchronized boolean admit(Collection<MachineRef> involved, Map<MachineRef, Long> epochs,
                               UUID owner, @Nullable Long expectedSet) {
        if (!valid(epochs, owner, expectedSet)
                || involved.stream().anyMatch(ref -> pending(ref) || busy.contains(ref))) {
            return false;
        }
        busy.addAll(involved);
        return true;
    }

    synchronized void done(Collection<MachineRef> involved) {
        busy.removeAll(involved);
    }

    /** 拆机可能改写其他同主成员。撤销或退役前，同一放置者不能再给另一台机器签发拆机许可。 */
    synchronized boolean breaking(MachineRecord checked) {
        var ref = checked.ref();
        if (epoch(ref) < 0 || busy.contains(ref) || pending(ref) || store.current(ref) != checked
                || removing.keySet().stream().anyMatch(other -> other.ownerId().equals(ref.ownerId()))) {
            return false;
        }
        changes.put(ref.ownerId(), ++generation);
        removing.put(ref, new CompletableFuture<>());
        return true;
    }

    /** 仅允许区块核对过的离线实例续办。锁住已验空的原修订，不重新颁发破坏许可。 */
    synchronized boolean resumeRemoval(MachineRecord checked) {
        var ref = checked.ref();
        if (loaded.containsKey(ref) || !ref.equals(at(ref.position())) || busy.contains(ref)
                || pending(ref) || store.current(ref) != checked) {
            return false;
        }
        removing.put(ref, CompletableFuture.completedFuture(null));
        return true;
    }

    synchronized boolean breaking(MachineRef ref) {
        return removing.containsKey(ref);
    }

    /** 补扫遇到同主玩家事件仍在等待移块裁定的机器时，先等它撤销或留下真实拆机标记。 */
    synchronized CompletionStage<Void> removalReady(MachineRef ref) {
        if (!scanned) {
            return initialScan;
        }
        for (var entry : removing.entrySet()) {
            if (entry.getKey().ownerId().equals(ref.ownerId()) && !entry.getValue().isDone()) {
                return entry.getValue();
            }
        }
        return CompletableFuture.completedFuture(null);
    }

    /** 只有已经留下真实凭证的拆机，才可将该机的关系清理留给它自己的退役事务。 */
    synchronized boolean confirmedRemoval(MachineRef ref) {
        var event = removing.get(ref);
        return event != null && event.isDone() && !event.isCompletedExceptionally()
                && !store.uncertain(ref) && store.current(ref) != null;
    }

    /** 实物事件退出后在锁外通知等候的同主补扫；失败不能冒充撤销。 */
    void finishBreak(MachineRef ref, @Nullable Throwable failure) {
        CompletableFuture<Void> event;
        synchronized (this) {
            event = removing.get(ref);
        }
        if (event != null) {
            if (failure == null) {
                event.complete(null);
            } else {
                event.completeExceptionally(failure);
            }
        }
    }

    boolean cancelBreak(MachineRef ref) {
        CompletableFuture<Void> event;
        synchronized (this) {
            event = removing.get(ref);
            if (event == null || event.isDone()) {
                return false;
            }
            removing.remove(ref);
            changes.put(ref.ownerId(), ++generation);
        }
        event.complete(null);
        return true;
    }

    synchronized void forget(MachineRef ref) {
        if (closed) {
            return;
        }
        loaded.remove(ref);
        instances.remove(ref.instanceId(), ref);
        var area = WorkshopArea.at(ref.position());
        var entries = positions.get(area);
        entries.remove(ref.position(), ref);
        if (entries.isEmpty()) {
            positions.remove(area, entries);
        }
        removing.remove(ref);
    }

    @Override
    public void close() {
        List<CompletableFuture<Void>> events;
        synchronized (this) {
            closed = true;
            active = false;
            checking.clear();
            loaded.clear();
            changes.clear();
            instances.clear();
            positions.clear();
            busy.clear();
            events = List.copyOf(removing.values());
            removing.clear();
        }
        var failure = new IllegalStateException("工坊关闭，未完成的现场核对留待下次启动。");
        initialScan.completeExceptionally(failure);
        activated.completeExceptionally(failure);
        events.forEach(event -> event.completeExceptionally(failure));
    }
}
