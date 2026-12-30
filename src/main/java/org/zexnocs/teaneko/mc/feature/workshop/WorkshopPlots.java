package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.IntStream;

/**
 * 所有高度和玩家共享一份盆位。相邻区块同时建造时只尝试一次取得短锁，
 * 锁内只看内存。已登记、放置中和卸载的盆用同一条占位，确认前不提前释放。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class WorkshopPlots {
    private final ReentrantLock[] locks = IntStream.range(0, 256).mapToObj(i -> new ReentrantLock())
            .toArray(ReentrantLock[]::new);
    private final Map<WorkshopArea, Map<FoliaBlockPosition, Claim>> claims = new ConcurrentHashMap<>();
    private final Set<WorkshopArea> recovering = ConcurrentHashMap.newKeySet();
    // 旧升档壳可能从未申请过许可。现场漏计与旧许可换代各自解除，不能相互代签。
    private final Set<WorkshopArea> unaccounted = ConcurrentHashMap.newKeySet();

    /**
     * 占位中的票号在原版最终取消或移除事务成功时用于防止迟到释放。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Claim(UUID ticket, UUID owner, NamespacedKey type) {
    }

    /**
     * 冷分片和短锁竞争可重试，超限时需改变落点，许可结果不明时暂停建盆。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    enum Admission {
        ACCEPTED, RETRY, LIMIT, PAUSED
    }

    void hold(WorkshopArea area) {
        recovering.add(area);
    }

    void reconciled(WorkshopArea area) {
        recovering.remove(area);
    }

    /** 同一区块的核对在所属 Region 串行。未查清的实物在卸载后继续保护邻区。 */
    void accounted(WorkshopArea area, boolean complete) {
        if (complete) {
            unaccounted.remove(area);
        } else {
            unaccounted.add(area);
        }
    }

    /** 启动时先登记离线机器。补录仅在相交区域尚未开放时执行。 */
    boolean restore(MachineRef ref) {
        var area = WorkshopArea.at(ref.position());
        var claim = new Claim(ref.instanceId(), ref.ownerId(), ref.type());
        return insert(ref.position(), area, claim) == Admission.ACCEPTED;
    }

    @Nullable Claim claim(FoliaBlockPosition position) {
        return claims.getOrDefault(WorkshopArea.at(position), Map.of()).get(position);
    }

    /** 先保留名额，后续不再经过第二次扣名额。 */
    Admission reserve(FoliaBlockPosition position, Claim claim) {
        var area = WorkshopArea.at(position);
        if (!PlanterTier.isPlanter(claim.type())) {
            return insert(position, area, claim);
        }
        var areas = area.neighborhood();
        int[] indexes = areas.stream().mapToInt(key -> key.hashCode() & (locks.length - 1))
                .distinct().sorted().toArray();
        int held = 0;
        try {
            for (int index : indexes) {
                if (!locks[index].tryLock()) {
                    return Admission.RETRY;
                }
                held++;
            }
            var result = capacity(position, areas);
            return result == Admission.ACCEPTED ? insert(position, area, claim) : result;
        } finally {
            while (held > 0) {
                locks[indexes[--held]].unlock();
            }
        }
    }

    /** 旧壳已占用原位，新放置必定把它计入。核清邻域后只验余量，不再领取或替换占位票。 */
    boolean fits(MachineRef shell) {
        var position = shell.position();
        var claim = claim(position);
        return claim != null && claim.ticket().equals(shell.instanceId()) && claim.owner().equals(shell.ownerId())
                && claim.type().equals(shell.type())
                && capacity(position, WorkshopArea.at(position).neighborhood()) == Admission.ACCEPTED;
    }

    /** 同格只算本机一次。新建时的同格冲突仍由插入时的原子占位裁定。 */
    private Admission capacity(FoliaBlockPosition position, List<WorkshopArea> areas) {
        var nearby = new ArrayList<FoliaBlockPosition>();
        for (var key : areas) {
            if (recovering.contains(key) || unaccounted.contains(key)) {
                return Admission.RETRY;
            }
            for (var entry : claims.getOrDefault(key, Map.of()).entrySet()) {
                var other = entry.getKey();
                if (other.equals(position) || !PlanterTier.isPlanter(entry.getValue().type())
                        || !together(position, other)) {
                    continue;
                }
                // 三点能落在同一连续窗口，当且仅当每一对在两轴上的间距都不超过十五。
                if (nearby.stream().anyMatch(p -> together(p, other))) {
                    return Admission.LIMIT;
                }
                nearby.add(other);
            }
        }
        return Admission.ACCEPTED;
    }

    private static boolean together(FoliaBlockPosition a, FoliaBlockPosition b) {
        return Math.abs((long) a.x() - b.x()) < 16 && Math.abs((long) a.z() - b.z()) < 16;
    }

    private Admission insert(FoliaBlockPosition position, WorkshopArea area, Claim claim) {
        var accepted = new AtomicBoolean();
        // 和最后一条占位的回收按同一区块串行，避免把新票号写进已移出的空分片。
        claims.compute(area, (ignored, group) -> {
            Map<FoliaBlockPosition, Claim> entries = group == null ? new ConcurrentHashMap<>() : group;
            accepted.set(entries.putIfAbsent(position, claim) == null);
            return entries;
        });
        return accepted.get() ? Admission.ACCEPTED : Admission.RETRY;
    }

    void release(FoliaBlockPosition position, UUID ticket) {
        claims.computeIfPresent(WorkshopArea.at(position), (area, entries) -> {
            entries.computeIfPresent(position, (key, claim) -> claim.ticket().equals(ticket) ? null : claim);
            return entries.isEmpty() ? null : entries;
        });
    }

    void clear() {
        claims.clear();
        recovering.clear();
        unaccounted.clear();
    }
}
