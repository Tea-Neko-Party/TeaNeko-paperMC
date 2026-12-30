package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.Chunk;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockGuard;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaPaidPlacement;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaRemoval;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 一次启用期间的方块身份、激活记录与唤醒队列。事件和恢复任务绑定本次实例，
 * 关闭后到达的旧回调不能通过重新初始化的服务访问下一批定义。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.13.0
 */
final class FoliaBlockRuntime implements AutoCloseable {
    private final IFoliaItemRegistry items;
    private final FoliaExecutionService execution;
    private final FoliaBlockViews views;
    private final ConcurrentMap<ChunkKey, ConcurrentMap<FoliaBlockPosition, CompletableFuture<Void>>> wakes =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<ChunkKey, ConcurrentMap<FoliaBlockPosition, FoliaBlockInstance>> active =
            new ConcurrentHashMap<>();
    private final Set<FoliaBlockPosition> changing = ConcurrentHashMap.newKeySet();
    final FoliaBlockField<String> identities;
    private final Logger logger;
    private volatile @Nullable Map<NamespacedKey, IFoliaBlockDefinition> registered;

    FoliaBlockRuntime(Map<NamespacedKey, IFoliaBlockDefinition> definitions, FoliaBlockField<String> identities,
                      IFoliaItemRegistry items, FoliaExecutionService execution, FoliaBlockViews views, Logger logger) {
        this.identities = identities;
        this.items = items;
        this.execution = execution;
        this.views = views;
        this.logger = logger;
        registered = Map.copyOf(definitions);
    }

    /** 登记前验证载体和物品，扩展拒绝放置时撤回持久身份和新建的运行记录。 */
    FoliaBlockInstance attach(Block block, NamespacedKey type, @Nullable ItemStack sourceItem) {
        return attach(block, type, sourceItem, null, -1);
    }

    /** 扣件接管只借用本次真实事件，在同一个身份回滚边界内登记预留。 */
    FoliaBlockInstance attach(Block block, NamespacedKey type, @Nullable ItemStack sourceItem,
                              @Nullable BlockPlaceEvent event, int slot) {
        var position = FoliaBlockPosition.capture(block);
        if (refillPending(block)) {
            throw new IllegalStateException("原格的拆除凭据尚未清除：" + position);
        }
        beginChange(position);
        try {
            var definition = registry().get(type);
            if (definition == null || block.getType() != definition.carrier()) {
                throw new IllegalArgumentException("方块载体与注册类型不符：" + type);
            }
            ItemStack placedItem = null;
            if (sourceItem != null) {
                if (definition.programmaticOnly() || items.keyOf(sourceItem).filter(type::equals).isEmpty()) {
                    throw new IllegalArgumentException("放置物身份与登记的方块类型不符：" + type);
                }
                placedItem = sourceItem.clone();
                placedItem.setAmount(1);
            }
            if (identities.read(block.getChunk(), position).isPresent()) {
                throw new IllegalStateException("当前位置已存在扩展方块身份：" + position);
            }
            var data = definition.installedData(block, null);
            var original = data == null ? null : block.getBlockData();
            var identity = new FoliaBlockInstance(type, UUID.randomUUID(), definition.carrier());
            var instance = install(block, position, identity, data, original);
            var activated = active.computeIfAbsent(
                    new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ()),
                    ignored -> new ConcurrentHashMap<>());
            activated.put(position, instance);
            try {
                if (event == null) {
                    definition.onPlaced(block, instance, placedItem);
                } else {
                    ((IFoliaPaidPlacement) definition).reserve(event, instance, slot, Objects.requireNonNull(sourceItem));
                }
            } catch (RuntimeException | Error failure) {
                cancelWake(position);
                activated.remove(position, instance);
                try {
                    identities.remove(block.getChunk(), position);
                } catch (RuntimeException rollback) {
                    failure.addSuppressed(rollback);
                }
                restoreCarrier(block, original, failure);
                throw failure;
            }
            if (event == null) {
                views.refresh(block, instance);
            } else {
                // 扣件已交给持久预留，渲染失败不能令原版回滚已经受理的真实放置。
                try {
                    views.refresh(block, instance);
                } catch (RuntimeException failure) {
                    report("预留方块的外观刷新失败 " + position, failure);
                }
            }
            return instance;
        } finally {
            changing.remove(position);
        }
    }

    /** 新登记与旧载体升级使用同一持久化格式。写入失败时恢复原方块，不发布半完成的身份。 */
    private FoliaBlockInstance install(Block block, FoliaBlockPosition position, FoliaBlockInstance identity,
                                       @Nullable BlockData data, @Nullable BlockData original) {
        var stored = identity;
        if (data != null) {
            if (data.getMaterial().isAir() || data.getMaterial() == identity.carrier()) {
                throw new IllegalArgumentException("安装载体必须是另一种非空气方块：" + identity.type());
            }
            stored = new FoliaBlockInstance(identity.type(), identity.instanceId(), data.getMaterial());
        }
        try {
            if (data != null) {
                block.setBlockData(data, false);
            }
            identities.write(block.getChunk(), position, "1|" + stored.type() + "|" + stored.instanceId()
                    + "|" + stored.carrier().name());
            return stored;
        } catch (RuntimeException | Error failure) {
            restoreCarrier(block, original, failure);
            throw failure;
        }
    }

    /** 身份写入和放置回调失败时都要还原同一份原始载体，保留最初的失败原因。 */
    private static void restoreCarrier(Block block, @Nullable BlockData original, Throwable failure) {
        if (original != null) {
            try {
                block.setBlockData(original, false);
            } catch (RuntimeException rollback) {
                failure.addSuppressed(rollback);
            }
        }
    }

    /** 同步移块中由当前变更持有原格，随后只认所属区块里的未清凭据，复载时不依赖补扫顺序。 */
    boolean refillPending(Block block) {
        if (!FoliaRefillGuard.registered()) {
            return false;
        }
        if (!changing.isEmpty() && changing.contains(FoliaBlockPosition.capture(block))) {
            return true;
        }
        return FoliaRefillGuard.protectedAt(block.getChunk().getPersistentDataContainer(),
                block.getX(), block.getY(), block.getZ());
    }

    /** 读取区域内的持久身份，解码失败时保留原数据。 */
    Optional<FoliaBlockInstance> find(Block block) {
        registry();
        return identities.read(block.getChunk(), FoliaBlockPosition.capture(block)).map(FoliaBlockRuntime::decode);
    }

    /** 批量核对以区块字段为准。任一身份无法辨认时不发布残缺的位置集合。 */
    Map<FoliaBlockPosition, FoliaBlockInstance> findAll(Chunk chunk, NamespacedKey type) {
        registry();
        var result = new HashMap<FoliaBlockPosition, FoliaBlockInstance>();
        for (var position : identities.positions(chunk)) {
            try {
                var encoded = identities.read(chunk, position)
                        .orElseThrow(() -> new IllegalStateException("方块身份在核对时消失。"));
                var instance = decode(encoded);
                if (type.equals(instance.type())) {
                    result.put(position, instance);
                }
            } catch (IllegalArgumentException | IllegalStateException failure) {
                throw new IllegalStateException("无法核对持久方块身份：" + position, failure);
            }
        }
        return Map.copyOf(result);
    }

    /** 先清除身份和唤醒，再通知该身份的所属扩展。 */
    Optional<FoliaBlockInstance> detach(Block block, FoliaBlockRemoval reason) {
        var found = find(block);
        if (found.isEmpty()) {
            return found;
        }
        var position = FoliaBlockPosition.capture(block);
        var instance = found.get();
        if (reason == FoliaBlockRemoval.REPLACED && block.getType() != instance.carrier() && refillPending(block)) {
            // 异常复载不能把待核格位当作普通覆盖，连同原身份一起删掉。
            throw new IllegalStateException("待核方块载体不符，保留原有身份：" + position);
        }
        beginChange(position);
        try {
            forget(block, position, instance);
            var definition = registry().get(instance.type());
            if (definition != null) {
                try {
                    definition.onRemoved(block, instance, reason);
                } catch (RuntimeException failure) {
                    report("方块身份已解除，但扩展资源清理失败 " + position, failure);
                }
            }
            return found;
        } finally {
            changing.remove(position);
        }
    }

    /** 持有位置变更权时清除实物身份、唤醒和展示，异常由所属操作决定如何收尾。 */
    private void forget(Block block, FoliaBlockPosition position, FoliaBlockInstance instance) {
        identities.remove(block.getChunk(), position);
        cancelWake(position);
        var activated = active.get(new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ()));
        if (activated != null) {
            activated.remove(position, instance);
        }
        views.remove(block, instance);
    }

    /**
     * 仅由本次主手原生调用栈持有。物理移块前锁住原格，撤除旧身份和扩展同步记账结束后才释放。
     * 普通破坏的预备掉落和 MONITOR 清理不参与该路径。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.12.0
     * @version MC-1.12.0
     */
    final class Removal implements IFoliaRemoval {
        private final Block block;
        private final FoliaBlockPosition position;
        private final FoliaBlockInstance instance;
        private final IFoliaBlockGuard guard;
        private final Player actor;
        private final GameMode mode;
        private final int slot;
        private boolean started;
        private boolean reserved;
        private boolean locked;

        Removal(Block block, FoliaBlockInstance instance, IFoliaBlockGuard guard, Player actor) {
            this.block = block;
            this.position = FoliaBlockPosition.capture(block);
            this.instance = instance;
            this.guard = guard;
            this.actor = actor;
            this.mode = actor.getGameMode();
            this.slot = actor.getInventory().getHeldItemSlot();
        }

        /** 原生侧另核对原始命中和完整手栈。平台只认当前注册的实物和当前实例。 */
        private boolean unchanged() {
            return actor.isConnected() && actor.getWorld() == block.getWorld() && mode == actor.getGameMode()
                    && actor.getInventory().getHeldItemSlot() == slot
                    && items.keyOf(actor.getInventory().getItemInMainHand()).filter(guard.breakTool()::equals).isPresent()
                    && definition(instance.type()) == guard && block.getType() == instance.carrier()
                    && find(block).filter(instance::equals).isPresent();
        }

        @Override
        public boolean begin() {
            if (started) {
                return false;
            }
            started = true;
            if (!unchanged() || changing.contains(position)) {
                denied(false);
                return false;
            }
            reserved = guard.beginBreak(block, instance, actor);
            return reserved;
        }

        @Override
        public boolean owns(BlockBreakEvent event, UUID id) {
            return reserved && !locked && actor == event.getPlayer() && instance.instanceId().equals(id)
                    && event.getBlock().getWorld() == block.getWorld()
                    && position.equals(FoliaBlockPosition.capture(event.getBlock()));
        }

        @Override
        public boolean verify() {
            if (!reserved || locked || !unchanged() || !changing.add(position)) {
                denied(false);
                return false;
            }
            locked = true;
            return guard.verifyBreak(block, instance, actor);
        }

        /** 移块后的身份清理失败必须上抛，扩展一旦接手则由其负责停写，禁止二次终结。 */
        @Override
        public void removed() {
            if (!reserved || !locked) {
                throw new IllegalStateException("移块未持有原实例的拆除许可：" + position);
            }
            reserved = false;
            try {
                IFoliaBlockDefinition definition;
                try {
                    definition = definition(instance.type());
                    if (definition != guard || block.getType() != Material.AIR
                            || find(block).filter(instance::equals).isEmpty()) {
                        throw new IllegalStateException("移块后实物或原身份不符：" + position);
                    }
                    forget(block, position, instance);
                } catch (RuntimeException | Error failure) {
                    guard.failBreak(instance, failure);
                    throw failure;
                }
                definition.onRemoved(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
            } finally {
                changing.remove(position);
            }
        }

        @Override
        public void abort() {
            if (reserved) {
                reserved = false;
                if (locked) {
                    changing.remove(position);
                }
                guard.abortBreak(position, instance);
            }
        }

        @Override
        public void failed(Throwable failure) {
            if (reserved) {
                reserved = false;
                try {
                    guard.failBreak(instance, failure);
                } finally {
                    if (locked) {
                        changing.remove(position);
                    }
                }
            }
        }

        @Override
        public void denied(boolean permission) {
            if (actor.isConnected()) {
                guard.breakRejected(actor, permission ? IFoliaBlockGuard.Rejection.DENIED
                        : IFoliaBlockGuard.Rejection.BLOCKED);
            }
        }
    }

    /** 放置、撤销唤醒和移除回调都可能重新进入同一位置，必须等原身份变更结束。 */
    private void beginChange(FoliaBlockPosition position) {
        if (!changing.add(position)) {
            throw new IllegalStateException("同一位置的方块身份变更尚未结束：" + position);
        }
    }

    /** 同位置的新唤醒取代旧请求，执行前再次核对区域内的实例身份。 */
    CompletionStage<Void> wakeAfter(Block block, FoliaBlockInstance instance, long delayTicks) {
        if (delayTicks < 1) {
            throw new IllegalArgumentException("方块唤醒延迟至少为一 tick。");
        }
        var snapshot = registry();
        var definition = snapshot.get(instance.type());
        if (definition == null || !find(block).filter(instance::equals).isPresent()) {
            return CompletableFuture.failedFuture(new CancellationException("方块实例已经失效。"));
        }
        var position = FoliaBlockPosition.capture(block);
        var key = new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ());
        var result = new CompletableFuture<Void>();
        ConcurrentMap<FoliaBlockPosition, CompletableFuture<Void>> bucket;
        CompletableFuture<Void> previous;
        synchronized (this) {
            if (registered != snapshot) {
                return CompletableFuture.failedFuture(new CancellationException("方块服务已经关闭。"));
            }
            bucket = wakes.computeIfAbsent(key, ignored -> new ConcurrentHashMap<>());
            previous = bucket.put(position, result);
        }
        if (previous != null) {
            previous.cancel(false);
        }
        result.whenComplete((ignored, failure) -> bucket.remove(position, result));
        if (registered != snapshot) {
            result.cancel(false);
            return result;
        }
        try {
            var scheduled = execution.runAtBlockLater(block, delayTicks, current -> {
                if (!bucket.remove(position, result) || result.isDone()) {
                    throw new CancellationException("方块唤醒请求已被取消或替换。");
                }
                if (registered != snapshot || !find(current).filter(instance::equals).isPresent()) {
                    throw new CancellationException("待唤醒的方块已经被替换。");
                }
                if (current.getType() != instance.carrier()) {
                    detach(current, FoliaBlockRemoval.REPLACED);
                    throw new CancellationException("待唤醒的方块载体已经消失。");
                }
                definition.onWake(current, instance);
            }).toCompletableFuture();
            result.whenComplete((ignored, failure) -> {
                if (result.isCancelled()) {
                    scheduled.cancel(false);
                }
            });
            scheduled.whenComplete((ignored, failure) -> {
                if (failure == null) {
                    result.complete(null);
                } else {
                    result.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException failure) {
            result.completeExceptionally(failure);
        }
        return result;
    }

    /** 停用本次定义并取消尚未执行的唤醒，保留世界中的持久身份。 */
    @Override
    public void close() {
        Map<NamespacedKey, IFoliaBlockDefinition> previous;
        List<CompletableFuture<Void>> pending;
        synchronized (this) {
            previous = registered;
            if (previous == null) {
                return;
            }
            registered = null;
            pending = wakes.values().stream().flatMap(bucket -> bucket.values().stream()).toList();
            wakes.clear();
            active.clear();
        }
        pending.forEach(future -> future.cancel(false));
        for (var definition : previous.values()) {
            try {
                definition.close();
            } catch (RuntimeException failure) {
                report("关闭扩展方块定义失败 " + definition.key(), failure);
            }
        }
    }

    /** 将区块的持久身份恢复到区域回调，单条失败记录后继续恢复其他方块。 */
    void loaded(Chunk chunk) {
        if (registered == null) {
            return;
        }
        for (var position : identities.positions(chunk)) {
            try {
                Block block = chunk.getBlock(position.x() & 15, position.y(), position.z() & 15);
                var instance = find(block).orElseThrow();
                var definition = registry().get(instance.type());
                if (definition == null) {
                    continue;
                }
                if (block.getType() != instance.carrier()) {
                    detach(block, FoliaBlockRemoval.REPLACED);
                    continue;
                }
                if (instance.carrier() == definition.carrier()) {
                    var data = definition.installedData(block, instance);
                    if (data != null) {
                        instance = install(block, position, instance, data, block.getBlockData());
                    }
                }
                var bucket = active.computeIfAbsent(
                        new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ()),
                        ignored -> new ConcurrentHashMap<>());
                if (instance.equals(bucket.put(position, instance))) {
                    continue;
                }
                try {
                    definition.onLoaded(block, instance);
                } catch (RuntimeException failure) {
                    bucket.remove(position, instance);
                    cancelWake(position);
                    throw failure;
                }
                if (instance.equals(bucket.get(position))) {
                    views.refresh(block, instance);
                }
            } catch (RuntimeException failure) {
                report("恢复扩展方块失败 " + position, failure);
            }
        }
    }

    /** 卸载当前区块的任务与运行期资源，不清理持久身份。 */
    void unloaded(Chunk chunk) {
        var key = new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        var activated = active.remove(key);
        var bucket = wakes.remove(key);
        if (bucket != null) {
            bucket.values().forEach(future -> future.cancel(false));
        }
        var snapshot = registered;
        if (snapshot == null || activated == null) {
            return;
        }
        for (var entry : activated.entrySet()) {
            try {
                var instance = entry.getValue();
                var definition = snapshot.get(instance.type());
                if (definition != null) {
                    definition.onUnloaded(entry.getKey(), instance);
                }
            } catch (RuntimeException failure) {
                report("卸载扩展方块失败 " + entry.getKey(), failure);
            }
        }
    }

    @Nullable IFoliaBlockDefinition definition(NamespacedKey type) {
        return registry().get(type);
    }

    void report(String action, Throwable failure) {
        logger.log(Level.SEVERE, action, failure);
    }

    Map<NamespacedKey, IFoliaBlockDefinition> registry() {
        var snapshot = registered;
        if (snapshot == null) {
            throw new IllegalStateException("方块服务尚未就绪或已经关闭。");
        }
        return snapshot;
    }

    /** 在当前区域撤销已核对归属的唤醒，回调结束后仍允许同一位置安排新工作。 */
    void cancelWake(FoliaBlockPosition position) {
        var bucket = wakes.get(new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ()));
        if (bucket != null) {
            var pending = bucket.remove(position);
            if (pending != null) {
                pending.cancel(false);
            }
        }
    }

    /** 只解码平台拥有的版本化身份，未知格式明确报告并保留原值。 */
    private static FoliaBlockInstance decode(String encoded) {
        String[] parts = encoded.split("\\|", -1);
        try {
            if (parts.length != 4 || !parts[0].equals("1")) {
                throw new IllegalArgumentException("方块身份的格式版本无法识别。");
            }
            return new FoliaBlockInstance(Objects.requireNonNull(NamespacedKey.fromString(parts[1])),
                    UUID.fromString(parts[2]), Material.valueOf(parts[3]));
        } catch (IllegalArgumentException | NullPointerException failure) {
            throw new IllegalStateException("持久方块身份损坏或版本不受支持。", failure);
        }
    }

    /**
     * 不依赖世界对象的区块任务索引。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.0.0
     * @version MC-1.8.0
     */
    record ChunkKey(UUID worldId, int x, int z) {
    }
}
