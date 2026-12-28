package org.zexnocs.teaneko.mc.core.npc;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.npc.movement.FoliaNpcMovement;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 仅给有活动跟随者的主人采样。多个角色复用同一连接的位置，按单调时间判断新鲜度，
 * 不跨 Folia 区域比较游戏刻。下一次采样尚未完成时只能使用仍有效的同连接快照。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaNpcOwners {
    private final Map<UUID, Observation> owners = new HashMap<>();
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;

    FoliaNpcOwners(FoliaPlayerDirectory players, FoliaExecutionService execution) {
        this.players = players;
        this.execution = execution;
    }

    /** 第一位跟随者建立观察，最后一位离开时连同迟到回执一起失效。 */
    synchronized void change(@Nullable UUID previous, @Nullable UUID next) {
        if (previous != null && --owners.get(previous).followers == 0) {
            owners.remove(previous);
        }
        if (next != null) {
            owners.computeIfAbsent(next, ignored -> new Observation()).followers++;
        }
    }

    /** 传送、离场和死亡当刻废弃转场前已经发出的采样。 */
    synchronized void invalidate(UUID owner) {
        var value = owners.get(owner);
        if (value != null) {
            value.connection = null;
            value.position = null;
            value.next = 0;
            value.pending = false;
            value.sequence++;
        }
    }

    /** 由跟随者借用最后一次位置。新登录在首次安全采样抵达前始终停车。 */
    synchronized FoliaNpcMovement.@Nullable Target target(UUID owner) {
        var value = owners.get(owner);
        if (value.connection == null || !players.isOnline(value.connection)) {
            invalidate(owner);
            value.connection = players.findOnline(owner.toString()).orElse(null);
            if (value.connection == null) {
                return null;
            }
        }
        var now = System.nanoTime();
        if (!value.pending && (value.next == 0 || now - value.next >= 0)) {
            value.next = now + TimeUnit.MILLISECONDS.toNanos(150);
            value.pending = true;
            long ticket = ++value.sequence;
            execution.supplyForPlayer(value.connection, player -> {
                if (player.isDead() || !player.isOnline() || !player.isValid()) {
                    return null;
                }
                var location = player.getLocation();
                return new FoliaNpcMovement.Target(location.getWorld().getUID(),
                        location.getX(), location.getY(), location.getZ());
            }).whenComplete((position, failure) -> {
                synchronized (this) {
                    if (owners.get(owner) == value && value.sequence == ticket) {
                        value.pending = false;
                        value.position = failure == null ? position : null;
                        value.received = System.nanoTime();
                    }
                }
            });
        }
        return now - value.received <= TimeUnit.SECONDS.toNanos(1) ? value.position : null;
    }

    /**
     * 位置属于一次在线连接和一次读取序号，字段均由主人索引保护。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private static final class Observation {
        private int followers;
        private long sequence;
        private boolean pending;
        private long next;
        private long received;
        private @Nullable FoliaOnlinePlayerRef connection;
        private FoliaNpcMovement.@Nullable Target position;
    }
}
