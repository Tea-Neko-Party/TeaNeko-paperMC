package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;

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

/**
 * 分离已登记的离线位置与本次加载凭据。同步段内只做内存仲裁，不访问世界、
 * 等待数据库或调用业务钩子。每次重新加载都领取新代次。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class WorkshopPresence implements AutoCloseable {
    private final FoliaExecutionService execution;
    private final FoliaBlockService blocks;
    private final WorkshopStore store;
    private final Map<UUID, MachineRef> instances = new ConcurrentHashMap<>();
    private final Map<WorkshopArea, Map<FoliaBlockPosition, MachineRef>> positions = new ConcurrentHashMap<>();
    private final Map<MachineRef, Long> loaded = new HashMap<>();
    private final Set<MachineRef> busy = new HashSet<>();
    private final Set<MachineRef> removing = new HashSet<>();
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

    synchronized boolean load(MachineRef ref) {
        if (closed || loaded.containsKey(ref) || !ref.equals(find(ref.instanceId()))
                || store.current(ref) == null || removing.contains(ref)) {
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
        return !active || removing.contains(ref) ? -1 : loaded.getOrDefault(ref, -1L);
    }

    synchronized boolean pending(MachineRef ref) {
        return closed || store.uncertain(ref) || removing.contains(ref) || store.current(ref) == null;
    }

    /** 必须在对应玩家实体域内调用。现场权限以实际连接、建造资格、归属及可触达距离共同判定。 */
    boolean authorized(Player player, MachineRef ref) {
        if (!player.isOnline() || !player.getUniqueId().equals(ref.ownerId())
                || player.getGameMode() == GameMode.SPECTATOR || epoch(ref) < 0 || pending(ref)) {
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

    /** 只从目标区块借用实物，不能持有方块跨过回调。 */
    boolean matches(Block block, MachineRef ref) {
        var expected = new FoliaBlockInstance(ref.type(), ref.instanceId(), Material.GLASS);
        return block.getType() == expected.carrier() && blocks.find(block).filter(expected::equals).isPresent();
    }

    /** 各 Region 并行核验，最终仍要在同一个临界区内比对代次。 */
    CompletionStage<Boolean> inspect(Map<MachineRef, Long> epochs) {
        var checks = epochs.entrySet().stream().map(pair -> {
            var ref = pair.getKey();
            return execution.runAtBlock(ref.position(), block -> {
                if (epoch(ref) != pair.getValue() || !matches(block, ref)) {
                    throw new java.util.concurrent.CancellationException("工坊机器的加载代次或实物已改变。");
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

    synchronized boolean scanned() {
        if (closed || scanned) {
            return false;
        }
        scanned = true;
        return true;
    }

    /** 观察者就绪回调执行时可获知目录已完成补扫，但现场操作仍须等待全部观察者返回。 */
    synchronized boolean ready() {
        return scanned && !closed;
    }

    /** 在同一临界区发布入口并取得补扫期间已核对的在线实物，避免漏掉跨越启动点的装卸。 */
    synchronized List<MachineRef> activate() {
        if (!ready() || active) {
            throw new IllegalStateException("工坊目录尚未恢复、已停用或已完成开放。");
        }
        active = true;
        return List.copyOf(loaded.keySet());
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

    synchronized boolean breaking(MachineRecord checked) {
        var ref = checked.ref();
        if (epoch(ref) < 0 || busy.contains(ref) || pending(ref) || store.current(ref) != checked) {
            return false;
        }
        changes.put(ref.ownerId(), ++generation);
        return removing.add(ref);
    }

    /** 仅允许区块核对过的离线实例续办。锁住已验空的原修订，不重新颁发破坏许可。 */
    synchronized boolean resumeRemoval(MachineRecord checked) {
        var ref = checked.ref();
        if (loaded.containsKey(ref) || !ref.equals(at(ref.position())) || busy.contains(ref)
                || pending(ref) || store.current(ref) != checked) {
            return false;
        }
        return removing.add(ref);
    }

    synchronized boolean breaking(MachineRef ref) {
        return removing.contains(ref);
    }

    synchronized boolean cancelBreak(MachineRef ref) {
        if (!removing.remove(ref)) {
            return false;
        }
        changes.put(ref.ownerId(), ++generation);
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
    public synchronized void close() {
        closed = true;
        active = false;
        loaded.clear();
        changes.clear();
        instances.clear();
        positions.clear();
        busy.clear();
        removing.clear();
    }
}
