package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.event.HandlerList;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.content.FoliaContentCatalog;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;

/**
 * 将物品定义接入单格方块身份、区域生命周期和按实例合并的到期唤醒。
 * 依赖内容目录、物品和执行域服务，在声明收集完成后校验载体并接入世界事件。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 600, dependsOn = {
        FoliaContentCatalog.class, FoliaItemService.class, FoliaExecutionService.class
})
public final class FoliaBlockService implements ITeaNekoInitializer {
    private final FoliaContentCatalog catalog;
    private final FoliaItemService items;
    private final FoliaExecutionService execution;
    private final ConcurrentMap<ChunkKey, ConcurrentMap<FoliaBlockPosition, CompletableFuture<Void>>> wakes =
            new ConcurrentHashMap<>();
    private final ConcurrentMap<ChunkKey, ConcurrentMap<FoliaBlockPosition, FoliaBlockInstance>> active =
            new ConcurrentHashMap<>();
    private volatile Map<NamespacedKey, IFoliaBlockDefinition> registered;
    private FoliaBlockField<String> identities;
    private FoliaBlockListener listener;
    private JavaPlugin plugin;
    private CompletableFuture<Void> recovery;

    /**
     * @param catalog 初始化阶段发布的内容声明目录
     * @param items 同键物品服务
     * @param execution 统一执行域
     */
    public FoliaBlockService(FoliaContentCatalog catalog, FoliaItemService items,
                             FoliaExecutionService execution) {
        this.catalog = catalog;
        this.items = items;
        this.execution = execution;
    }

    /** 在完整校验后发布注册表并接收方块事件，已加载区块随后在所属区域恢复。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (registered != null) {
            throw new IllegalStateException("方块服务已经初始化。");
        }
        Map<NamespacedKey, IFoliaBlockDefinition> indexed = new HashMap<>();
        for (var definition : catalog.blockDefinitions()) {
            NamespacedKey key = Objects.requireNonNull(definition.key(), "方块标识不能为空。");
            Material carrier = definition.carrier();
            if (carrier == null || !carrier.isBlock() || carrier.isAir()
                    || items.create(key, 1).getType() != carrier) {
                throw new IllegalArgumentException("方块与同键物品的载体不一致：" + key);
            }
            if (indexed.putIfAbsent(key, definition) != null) {
                throw new IllegalArgumentException("重复的方块标识：" + key);
            }
        }
        this.plugin = plugin;
        identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"), PersistentDataType.STRING);
        registered = Map.copyOf(indexed);
        try {
            if (!indexed.isEmpty() || !items.keys().isEmpty()) {
                listener = new FoliaBlockListener(this, items);
                plugin.getServer().getPluginManager().registerEvents(listener, plugin);
            }
            if (!indexed.isEmpty()) {
                recovery = execution.forEachLoadedChunk(this::loaded).toCompletableFuture();
                recovery.whenComplete((ignored, failure) -> {
                    if (failure != null && registered != null) {
                        plugin.getLogger().log(Level.SEVERE, "恢复已加载区块的扩展方块失败。", failure);
                    }
                });
            }
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    /** @return 完整注册表中方块类型的不可变集合 */
    public Set<NamespacedKey> keys() {
        return registry().keySet();
    }

    /**
     * 给已经放置的原版载体登记身份。调用方须处于所属区域并已完成放置权限校验。
     *
     * @param block 当前区域借用的载体
     * @param type 已注册的方块类型
     * @param sourceItem 实际放置物，程序化登记时传 null；平台校验身份并复制为单件后传给定义
     * @return 新身份
     */
    public FoliaBlockInstance attach(Block block, NamespacedKey type, @Nullable ItemStack sourceItem) {
        var definition = registry().get(type);
        if (definition == null || block.getType() != definition.carrier()) {
            throw new IllegalArgumentException("方块载体与注册类型不符：" + type);
        }
        ItemStack placedItem = null;
        if (sourceItem != null) {
            if (items.keyOf(sourceItem).filter(type::equals).isEmpty()) {
                throw new IllegalArgumentException("放置物身份与登记的方块类型不符：" + type);
            }
            placedItem = sourceItem.clone();
            placedItem.setAmount(1);
        }
        var position = FoliaBlockPosition.capture(block);
        if (identities.read(block.getChunk(), position).isPresent()) {
            throw new IllegalStateException("当前位置已存在扩展方块身份：" + position);
        }
        var instance = new FoliaBlockInstance(type, UUID.randomUUID(), definition.carrier());
        identities.write(block.getChunk(), position, "1|" + type + "|" + instance.instanceId()
                + "|" + instance.carrier().name());
        var activated = active.computeIfAbsent(
                new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ()),
                ignored -> new ConcurrentHashMap<>());
        activated.put(position, instance);
        try {
            definition.onPlaced(block, instance, placedItem);
            return instance;
        } catch (RuntimeException | Error failure) {
            identities.remove(block.getChunk(), position);
            cancelWake(position);
            activated.remove(position, instance);
            throw failure;
        }
    }

    /**
     * 读取原始持久身份，包括暂时没有定义的类型。读取失败会保留原数据并抛出。
     *
     * @param block 当前区域借用的方块
     * @return 此位置的可选身份
     */
    public Optional<FoliaBlockInstance> find(Block block) {
        registry();
        return identities.read(block.getChunk(), FoliaBlockPosition.capture(block)).map(FoliaBlockService::decode);
    }

    /**
     * 解除身份并调用一次移除回调。实际方块与默认掉落由调用方的操作处理。
     *
     * @param block 当前区域借用的方块
     * @param reason 解除原因
     * @return 被解除的可选身份
     */
    public Optional<FoliaBlockInstance> detach(Block block, FoliaBlockRemoval reason) {
        var found = find(block);
        if (found.isEmpty()) {
            return found;
        }
        var position = FoliaBlockPosition.capture(block);
        var instance = found.get();
        identities.remove(block.getChunk(), position);
        cancelWake(position);
        var activated = active.get(new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ()));
        if (activated != null) {
            activated.remove(position, instance);
        }
        var definition = registry().get(instance.type());
        if (definition != null) {
            try {
                definition.onRemoved(block, instance, reason);
            } catch (RuntimeException failure) {
                report("方块身份已解除，但扩展资源清理失败 " + position, failure);
            }
        }
        return found;
    }

    /**
     * 在当前区域为同一实例安排一次唤醒，同位置的新请求取消前一个请求。
     *
     * @param block 当前区域借用的方块
     * @param instance 安排时确认的身份
     * @param delayTicks 至少一 tick 的延迟
     * @return 到期回调结果；被替换、卸载或关闭时以取消结束
     */
    public CompletionStage<Void> wakeAfter(Block block, FoliaBlockInstance instance, long delayTicks) {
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

    /**
     * 停止接收事件并取消恢复和唤醒，持久身份由世界存档保留。
     */
    @Override
    public void close() {
        Map<NamespacedKey, IFoliaBlockDefinition> previous;
        CompletableFuture<Void> pendingRecovery;
        List<CompletableFuture<Void>> pending;
        synchronized (this) {
            previous = registered;
            registered = null;
            if (listener != null) {
                HandlerList.unregisterAll(listener);
                listener.close();
                listener = null;
            }
            pendingRecovery = recovery;
            recovery = null;
            pending = wakes.values().stream().flatMap(bucket -> bucket.values().stream()).toList();
            wakes.clear();
            active.clear();
        }
        if (pendingRecovery != null) {
            pendingRecovery.cancel(false);
        }
        pending.forEach(future -> future.cancel(false));
        if (previous != null) {
            for (var definition : previous.values()) {
                try {
                    definition.close();
                } catch (RuntimeException failure) {
                    report("关闭扩展方块定义失败 " + definition.key(), failure);
                }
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
                } else {
                    var bucket = active.computeIfAbsent(
                            new ChunkKey(position.worldId(), position.chunkX(), position.chunkZ()),
                            ignored -> new ConcurrentHashMap<>());
                    var previous = bucket.put(position, instance);
                    if (!instance.equals(previous)) {
                        try {
                            definition.onLoaded(block, instance);
                        } catch (RuntimeException failure) {
                            bucket.remove(position, instance);
                            cancelWake(position);
                            throw failure;
                        }
                    }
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
        plugin.getLogger().log(Level.SEVERE, action, failure);
    }

    private Map<NamespacedKey, IFoliaBlockDefinition> registry() {
        var snapshot = registered;
        if (snapshot == null) {
            throw new IllegalStateException("方块服务尚未就绪或已经关闭。");
        }
        return snapshot;
    }

    private void cancelWake(FoliaBlockPosition position) {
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
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record ChunkKey(UUID worldId, int x, int z) {
    }
}
