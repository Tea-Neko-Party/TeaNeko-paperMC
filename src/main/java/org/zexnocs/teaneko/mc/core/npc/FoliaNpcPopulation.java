package org.zexnocs.teaneko.mc.core.npc;

import net.kyori.adventure.text.Component;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcStatus;
import org.zexnocs.teaneko.mc.core.npc.movement.FoliaNpcMovement;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcBody;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 以档案锚点唤醒休眠角色，以实体 UUID 追踪已经离开锚点的活体。
 * 短名的生成票在旧体移除前不可重入，区块信号只使本次生成失效，不替代实际退休确认。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaNpcPopulation implements AutoCloseable {
    private final UUID run = UUID.randomUUID();
    private final FoliaExecutionService execution;
    private final FoliaRenderService render;
    private final Logger logger;
    final FoliaNpcOwners owners;
    private final Map<String, FoliaNpcRecord> records = new TreeMap<>();
    private final Map<ChunkKey, Set<String>> anchors = new HashMap<>();
    private final Set<ChunkKey> loaded = new HashSet<>();
    private final Map<String, Spawn> spawning = new HashMap<>();
    private final Map<String, Stay> staying = new HashMap<>();
    private final Map<String, FoliaNpcActor> live = new HashMap<>();
    private final Map<UUID, FoliaNpcActor> entities = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> quarantined = new HashMap<>();
    private long epoch;
    private volatile boolean ready;
    private boolean closed;
    private @Nullable FoliaNpcCatalog catalog;

    FoliaNpcPopulation(FoliaExecutionService execution, FoliaPlayerDirectory players,
                       FoliaRenderService render, Logger logger) {
        this.execution = execution;
        this.render = render;
        this.logger = logger;
        this.owners = new FoliaNpcOwners(players, execution);
    }

    /** 先装配并索引，待所有已加载区域核过旧体后再放行，期间继续接收装卸信号。 */
    CompletionStage<Void> restore(Map<String, FoliaNpcRecord> rows, FoliaNpcCatalog initial) {
        synchronized (this) {
            if (closed) {
                throw new CancellationException("NPC 已停止恢复。");
            }
            rows.values().forEach(initial::require);
            catalog = initial;
            records.putAll(rows);
            for (var record : rows.values()) {
                anchors.computeIfAbsent(ChunkKey.of(record.anchor().block()), ignored -> new HashSet<>())
                        .add(record.name());
            }
        }
        var scan = rows.isEmpty() ? CompletableFuture.<Void>completedStage(null)
                : execution.forEachLoadedChunk(this::loaded);
        return scan.thenRun(() -> {
            List<String> wake;
            synchronized (this) {
                if (closed) {
                    throw new CancellationException("NPC 恢复轮次已结束。");
                }
                ready = true;
                wake = loaded.stream().flatMap(key -> anchors.getOrDefault(key, Set.of()).stream()).toList();
            }
            wake.forEach(this::wake);
        });
    }

    /** 同一锁下复核整份档案，在切换处理器之前让所有缺项显式失败。 */
    synchronized void replaceCatalog(FoliaNpcCatalog next) {
        requireReady();
        records.values().forEach(next::require);
        catalog = next;
        for (var record : records.values()) {
            var actor = live.get(record.name());
            if (actor != null && actor.body.npcId().equals(record.id())) {
                actor.apply(record, next.require(record));
            }
        }
        for (var attempt : spawning.values()) {
            attempt.invalidated = true;
        }
    }

    synchronized FoliaNpcCatalog requireReady() {
        if (!ready || closed || catalog == null) {
            throw new FoliaNpcFailure("npc.not_ready");
        }
        return catalog;
    }

    synchronized List<String> names() {
        return ready && !closed ? List.copyOf(records.keySet()) : List.of();
    }

    synchronized FoliaMessages messages(FoliaMessages startup) {
        return catalog == null ? startup : catalog.messages();
    }

    synchronized boolean matches(FoliaNpcRecord record) {
        return ready && !closed && records.get(record.name()) == record;
    }

    synchronized boolean contains(String name) {
        return records.containsKey(name);
    }

    synchronized Set<String> types() {
        return ready && !closed && catalog != null ? catalog.roles().keySet() : Set.of();
    }

    synchronized FoliaNpcRecord record(String name) {
        requireReady();
        var record = records.get(name);
        if (record == null) {
            throw new FoliaNpcFailure("npc.missing", Map.of("name", name));
        }
        return record;
    }

    synchronized List<FoliaNpcStatus> list() {
        requireReady();
        return records.keySet().stream().map(this::status).toList();
    }

    synchronized FoliaNpcStatus status(String name) {
        var record = record(name);
        var actor = live.get(name);
        if (actor != null && actor.body.npcId().equals(record.id())) {
            return actor.status();
        }
        return new FoliaNpcStatus(record, null, spawning.containsKey(name)
                ? FoliaNpcStatus.State.STARTING : FoliaNpcStatus.State.DORMANT);
    }

    /** 在原实体上取停步点，不以锚点所在区域替代移动后的实体归属。 */
    synchronized FoliaNpcActor actor(FoliaNpcRecord expected) {
        requireReady();
        var actor = live.get(expected.name());
        if (actor == null || !expected.id().equals(actor.body.npcId())) {
            throw new FoliaNpcFailure("npc.unavailable");
        }
        return actor;
    }

    /** 只按本轮实际登记的 UUID 和标记处理事件，忽略同名或同皮肤的其他人形。 */
    @Nullable FoliaNpcActor identify(Entity entity) {
        if (!(entity instanceof Mannequin)) {
            return null;
        }
        var actor = entities.get(entity.getUniqueId());
        return actor != null && actor.owns(entity) ? actor : null;
    }

    /** 在停步点仍属原体时同时监听新旧区块，数据库等待期间允许真实退场而禁止按旧锚点补建。 */
    synchronized void reserveStay(FoliaNpcRecord expected, FoliaNpcActor actor, FoliaNpcRecord.Anchor point) {
        var name = expected.name();
        if (!matches(expected) || live.get(name) != actor || staying.containsKey(name)) {
            throw new FoliaNpcFailure("npc.stale");
        }
        var destination = ChunkKey.of(point.block());
        staying.put(name, new Stay(expected, actor, destination));
        anchors.computeIfAbsent(destination, ignored -> new HashSet<>()).add(name);
        loaded.add(destination);
    }

    /** 同名提交队列仍独占当前轮次。只有确定未写入时才撤回临时区块索引，或解冻原体。 */
    void rejectStay(String name, @Nullable FoliaNpcRecord expected) {
        synchronized (this) {
            var stay = staying.get(name);
            if (closed || stay == null || stay.record() != expected) {
                return;
            }
            staying.remove(name);
            if (!stay.destination().equals(ChunkKey.of(stay.record().anchor().block()))) {
                unindex(stay.destination(), name);
            }
            if (live.get(name) == stay.actor()) {
                stay.actor().resume(stay.record());
                return;
            }
        }
        wake(name);
    }

    /** 仅在持有目录锁时移除本实例的兴趣，保留同区块的其他锚点。 */
    private void unindex(ChunkKey key, String name) {
        var names = anchors.get(key);
        names.remove(name);
        if (names.isEmpty()) {
            anchors.remove(key);
            loaded.remove(key);
        }
    }

    /** 持久化完成后才移动索引或撤销原体。换外观与更改主人沿用当前实体及实际坐标。 */
    void publish(String name, @Nullable FoliaNpcRecord next) {
        FoliaNpcActor retire = null;
        synchronized (this) {
            if (closed) {
                return;
            }
            var previous = records.get(name);
            var actor = live.get(name);
            var stay = staying.get(name);
            var source = previous == null ? null : ChunkKey.of(previous.anchor().block());
            var destination = next == null ? null : ChunkKey.of(next.anchor().block());
            if (stay != null && (stay.record() != previous || actor != null && actor != stay.actor()
                    || !stay.destination().equals(destination))) {
                throw new IllegalStateException("NPC 停留结果不属于原修订、真身或目标区块。");
            }
            if (source != null && !source.equals(destination)) {
                unindex(source, name);
            }
            staying.remove(name);
            var pending = spawning.get(name);
            if (pending != null) {
                pending.invalidated = true;
            }
            if (next == null) {
                records.remove(name);
            } else {
                records.put(name, next);
                if (stay == null && !Objects.equals(source, destination)) {
                    // 停留目标在提交前已经登记，不能用较早的脚底快照覆盖期间收到的卸载信号。
                    anchors.computeIfAbsent(destination, ignored -> new HashSet<>()).add(name);
                    loaded.add(destination);
                }
            }
            if (actor != null) {
                if (previous == null && next != null && !actor.body.npcId().equals(next.id())) {
                    // 删除后的同名新建等待前代已有的退场确认，不重复提交移除操作。
                    return;
                }
                if (next != null && actor.body.npcId().equals(next.id()) && next.enabled()) {
                    actor.apply(next, requireReady().require(next));
                    return;
                }
                actor.close();
                retire = actor;
            }
        }
        if (retire != null) {
            remove(retire);
        } else if (next != null) {
            wake(name);
        }
    }

    /** 已加载区域恢复与自然加载共用入口，启动扫描仅枚举已到场的实体，不要求区块加载。 */
    void loaded(Chunk chunk) {
        var key = new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        if (!ready && chunk.isEntitiesLoaded()) {
            for (var entity : chunk.getEntities()) {
                if (entity instanceof Mannequin mannequin) {
                    inspect(mannequin);
                }
            }
        }
        List<String> names;
        synchronized (this) {
            if (closed) {
                return;
            }
            var indexed = anchors.get(key);
            if (indexed == null) {
                return;
            }
            loaded.add(key);
            names = ready ? List.copyOf(indexed) : List.of();
        }
        names.forEach(this::wake);
    }

    /** 无法确认来源的同标识实体只隔离并报告。它离场前禁止同实例再次入世。 */
    synchronized void inspect(Mannequin entity) {
        var id = entity.getUniqueId();
        if (closed || entities.containsKey(id) || quarantined.containsKey(id)) {
            return;
        }
        var marker = entity.getPersistentDataContainer().get(FoliaNpcActor.MARKER, PersistentDataType.STRING);
        if (marker == null) {
            return;
        }
        for (var ticket : spawning.values()) {
            if (marker.equals(ticket.marker) && id.equals(ticket.entity)) {
                return;
            }
        }
        var parts = marker.split("/", -1);
        try {
            if (parts.length != 4) {
                throw new IllegalArgumentException("标记字段数量不符。");
            }
            var npc = UUID.fromString(parts[1]);
            quarantined.put(id, npc);
            logger.warning("发现未完成清退的 NPC 标记，已隔离实例：" + npc);
        } catch (IllegalArgumentException failure) {
            logger.log(Level.WARNING, "无法识别 NPC 标记，保留原实体：" + id, failure);
        }
    }

    /** 锚点卸载只丢弃该区未完成的生成票。跟随到别处的实体仍由实际离场事件回收。 */
    synchronized void unloaded(Chunk chunk) {
        var key = new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        if (loaded.remove(key)) {
            for (var name : anchors.getOrDefault(key, Set.of())) {
                var ticket = spawning.get(name);
                if (ticket != null) {
                    ticket.invalidated = true;
                }
            }
        }
    }

    /** 一次短名只持一张票。失效票等真正退出区域回调后再检查新一轮加载。 */
    private void wake(String name) {
        Spawn ticket;
        synchronized (this) {
            var record = records.get(name);
            if (!ready || closed || record == null || !record.enabled() || live.containsKey(name)
                    || spawning.containsKey(name) || staying.containsKey(name) || quarantined.containsValue(record.id())
                    || !loaded.contains(ChunkKey.of(record.anchor().block()))) {
                return;
            }
            ticket = new Spawn(record, requireReady().require(record), ++epoch);
            spawning.put(name, ticket);
        }
        try {
            execution.runAtBlock(ticket.record.anchor().block(), block -> spawn(ticket, block))
                    .whenComplete((ignored, failure) -> finish(ticket, failure));
        } catch (RuntimeException failure) {
            finish(ticket, failure);
        }
    }

    private void finish(Spawn ticket, @Nullable Throwable failure) {
        boolean changed;
        synchronized (this) {
            if (!spawning.remove(ticket.record.name(), ticket)) {
                return;
            }
            changed = ticket.invalidated;
        }
        if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
            logger.log(Level.WARNING, "NPC 入场失败，保留休眠档案：" + ticket.record.name(),
                    TaskFuture.unwrapException(failure));
        }
        if (changed) {
            wake(ticket.record.name());
        }
    }

    private synchronized boolean current(Spawn ticket) {
        return !closed && !ticket.invalidated && records.get(ticket.record.name()) == ticket.record
                && spawning.get(ticket.record.name()) == ticket && !quarantined.containsValue(ticket.record.id());
    }

    /** 标记写在入世界前，生成事件被取消、跨代或地点不再安全时均不开放交互。 */
    private void spawn(Spawn ticket, Block block) {
        if (!current(ticket)) {
            return;
        }
        var record = ticket.record;
        var feet = record.anchor();
        var world = block.getWorld();
        var location = new Location(world, feet.x(), feet.y(), feet.z(), feet.yaw(), 0);
        if (!FoliaNpcMovement.safeAnchor(location, null)) {
            logger.warning("NPC 锚点暂不可用，保留休眠档案：" + record.name());
            return;
        }
        var entity = world.spawn(location, Mannequin.class, candidate -> {
            synchronized (this) {
                ticket.entity = candidate.getUniqueId();
                ticket.marker = run + "/" + record.id() + "/" + ticket.epoch + "/" + ticket.entity;
            }
            candidate.getPersistentDataContainer().set(FoliaNpcActor.MARKER, PersistentDataType.STRING, ticket.marker);
            candidate.setPersistent(false);
            candidate.setInvulnerable(true);
            candidate.setCanPickupItems(false);
            candidate.setImmovable(true);
            candidate.setDescription(null);
            candidate.setProfile(ticket.role.handler().profile());
            candidate.customName(Component.text(ticket.role.displayName()));
            candidate.setCustomNameVisible(true);
        });
        if (!entity.isValid()) {
            logger.warning("NPC 生成未获准，保留休眠档案：" + record.name());
            return;
        }
        boolean claimed = false;
        try {
            synchronized (this) {
                if (!current(ticket) || !entity.getUniqueId().equals(ticket.entity)
                        || !ticket.marker.equals(entity.getPersistentDataContainer()
                        .get(FoliaNpcActor.MARKER, PersistentDataType.STRING))) {
                    return;
                }
                var body = new FoliaNpcBody(record.id(), ticket.epoch, ticket.entity, entity.getEntityId(),
                        feet.worldId());
                var ref = execution.registerEntity(entity);
                var actor = new FoliaNpcActor(body, ref, ticket.marker, record, ticket.role, execution, render,
                        owners, logger);
                live.put(record.name(), actor);
                entities.put(ticket.entity, actor);
                claimed = true;
                actor.apply(record, ticket.role);
            }
        } finally {
            if (!claimed) {
                entity.remove();
            }
        }
    }

    /** 正常删除必须确认本体已移除才释放名字。未知失败保留认领，禁止另生一个。 */
    private void remove(FoliaNpcActor actor) {
        execution.supplyForEntity(actor.ref, 1, entity -> {
            if (!actor.owns(entity)) {
                throw new IllegalStateException("NPC 退役时原实体身份已改变。");
            }
            entity.remove();
            return !entity.isValid();
        }).whenComplete((removed, failure) -> {
            if (Boolean.TRUE.equals(removed)) {
                departed(actor.body.entityUuid());
            } else if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.log(Level.WARNING, "NPC 退役未确认，保留原认领：" + actor.body.npcId(), failure);
            }
        });
    }

    /** 从真实实体退场事件确认退休，移动后的当前区块与原锚点可以不同。 */
    void departed(UUID entity) {
        String name;
        synchronized (this) {
            var actor = entities.remove(entity);
            if (actor == null) {
                var npc = quarantined.remove(entity);
                if (npc == null) {
                    return;
                }
                name = records.values().stream().filter(row -> row.id().equals(npc))
                        .map(FoliaNpcRecord::name).findFirst().orElse(null);
            } else {
                actor.close();
                name = actor.status().record().name();
                live.remove(name, actor);
                execution.releaseEntity(actor.ref);
            }
        }
        if (name != null) {
            wake(name);
        }
    }

    /** 先撤销本轮视图和动作，非持久实体只在原所属域清退，绝不在关闭线程移除世界实体。 */
    @Override
    public void close() {
        List<FoliaNpcActor> previous;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            previous = new ArrayList<>(live.values());
            live.clear();
            entities.clear();
            records.clear();
            anchors.clear();
            loaded.clear();
            quarantined.clear();
            spawning.clear();
            staying.clear();
        }
        for (var actor : previous) {
            actor.close();
            execution.retireEntity(actor.ref, entity -> {
                if (actor.owns(entity)) {
                    entity.remove();
                }
            }).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger.log(Level.WARNING, "NPC 停用清退失败，重启前须核对旧体：" + actor.body.npcId(), failure);
                }
            });
        }
    }

    /**
     * 保留原档案对象、真身代次与待确认的目标区块。即使本体离场，其他登录和同名重建也不能复用。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Stay(FoliaNpcRecord record, FoliaNpcActor actor, ChunkKey destination) {
    }

    /**
     * 世界内的锚点区块索引。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record ChunkKey(UUID world, int x, int z) {
        static ChunkKey of(FoliaBlockPosition block) {
            return new ChunkKey(block.worldId(), block.chunkX(), block.chunkZ());
        }
    }

    /**
     * 一轮生成持有同一声明和修订。候选只记 UUID 和标记，不持有活体。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private static final class Spawn {
        private final FoliaNpcRecord record;
        private final FoliaNpcCatalog.Role role;
        private final long epoch;
        private boolean invalidated;
        private UUID entity;
        private String marker;

        Spawn(FoliaNpcRecord record, FoliaNpcCatalog.Role role, long epoch) {
            this.record = record;
            this.role = role;
            this.epoch = epoch;
        }
    }
}
