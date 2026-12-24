package org.zexnocs.teaneko.mc.core.spatial;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.spatial.DynamicKdTree;
import org.zexnocs.teaneko.core.framework.spatial.KdTreeView;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;

/**
 * 由扩展声明为 Spring Bean 的类型化空间索引。每个标识独立按世界建树，原始存档始终由扩展持有。
 * 区块加载和启动恢复共用一个读取入口。存档提交后，在所属 Region 调用更新方法。
 *
 * @param <T> 可跨线程使用的不可变标识或快照
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public final class FoliaSpatialIndex<T> {
    private final NamespacedKey key;
    private final Function<Chunk, ? extends Collection<FoliaSpatialEntry<T>>> source;
    private final KdTreeView<FoliaSpatialEntry<T>> empty = new DynamicKdTree<FoliaSpatialEntry<T>>(3).snapshot();
    private final AtomicReference<@Nullable Session<T>> active = new AtomicReference<>();

    /**
     * 直接从已有的区块持久字段恢复。字段值应当不可变，复杂存档可使用自定义读取器提取标识。
     *
     * @param key 索引标识，各扩展间唯一
     * @param field 业务存档中的方块字段
     */
    public FoliaSpatialIndex(NamespacedKey key, FoliaBlockField<T> field) {
        this(key, chunk -> {
            var entries = new ArrayList<FoliaSpatialEntry<T>>();
            for (var position : field.positions(chunk)) {
                var value = field.read(chunk, position).orElseThrow(() ->
                        new IllegalStateException("空间索引字段缺少已登记的值：" + position));
                entries.add(new FoliaSpatialEntry<>(position, value));
            }
            return entries;
        });
        Objects.requireNonNull(field, "空间索引的持久字段不能为空。");
    }

    /**
     * @param key 索引标识，各扩展间唯一
     * @param source 在所属 Region 同步读取本区块的完整条目，禁止保留区块、阻塞或修改索引
     */
    public FoliaSpatialIndex(NamespacedKey key,
                             Function<Chunk, ? extends Collection<FoliaSpatialEntry<T>>> source) {
        this.key = Objects.requireNonNull(key, "空间索引标识不能为空。");
        this.source = Objects.requireNonNull(source, "空间索引读取器不能为空。");
    }

    /** @return 稳定的索引标识 */
    public NamespacedKey key() {
        return key;
    }

    /**
     * 任意执行域均可获取快照。尚未恢复的区块不参与查询，不访问世界或触发加载。
     *
     * @param worldId 目标世界 UUID
     * @return 本次读取的固定版本，没有已加载条目的世界返回空快照
     * @throws IllegalStateException 索引尚未启动或已关闭
     */
    public FoliaSpatialSnapshot<T> snapshot(UUID worldId) {
        var world = current().worlds.get(Objects.requireNonNull(worldId, "查询世界不能为空。"));
        return world == null ? new FoliaSpatialSnapshot<>(worldId, empty) : world.snapshot();
    }

    /**
     * 重新读取单个区块并原子替换，读取或校验失败时保留上次成功版本。
     *
     * @param chunk 当前 Region 持有的已加载区块
     * @throws IllegalStateException 索引未启动、区块不可访问或读取失败
     * @throws IllegalArgumentException 数据源含有其他区块或无效高度的条目
     */
    public void refresh(Chunk chunk) {
        current().restore(chunk);
    }

    /**
     * 原始数据提交后，在所属 Region 批量同步同一区块的差量。先删后加，快照不会看到中间状态。
     * 首次变更可能早于启动扫描，此时一并恢复同区块内原有的条目。
     *
     * @param chunk 本次变更所属的已加载区块
     * @param removals 需要移除的原条目，按位置和值精确匹配
     * @param additions 需要登记的新条目
     * @throws IllegalStateException 索引未启动或区块不可访问
     * @throws IllegalArgumentException 条目不属于本区块或位置高度无效
     */
    public void update(Chunk chunk, Collection<FoliaSpatialEntry<T>> removals,
                       Collection<FoliaSpatialEntry<T>> additions) {
        var session = current();
        var world = session.owned(chunk);
        var removed = List.copyOf(removals);
        var added = List.copyOf(additions);
        session.validate(chunk, removed);
        session.validate(chunk, added);
        long id = Chunk.getChunkKey(chunk.getX(), chunk.getZ());
        if (world.hasEntries(id)) {
            world.update(id, removed, added);
        } else {
            var entries = session.read(chunk);
            entries.removeAll(removed);
            entries.addAll(added);
            world.replace(id, entries);
        }
    }

    /** 只有本轮已登记的实例可以处理业务查询和变更。 */
    private Session<T> current() {
        var session = active.get();
        if (session == null) {
            throw new IllegalStateException("空间索引尚未启动或已关闭：" + key);
        }
        return session;
    }

    /** 监听器只借用本轮会话，关闭后到达的回调不能通过同一个声明重新取得新会话。 */
    Session<T> open(FoliaExecutionService execution, ILogger logger) {
        var session = new Session<>(active, key, source, execution, logger);
        if (!active.compareAndSet(null, session)) {
            throw new IllegalStateException("空间索引已在使用：" + key);
        }
        return session;
    }

    /**
     * 独占一次启用周期中的世界树和维护任务。区块对象只在当前区域回调期间借用。
     *
     * @param <T> 本轮条目的不可变值类型
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    static final class Session<T> implements AutoCloseable {
        private final AtomicReference<@Nullable Session<T>> active;
        private final NamespacedKey key;
        private final Function<Chunk, ? extends Collection<FoliaSpatialEntry<T>>> source;
        private final ConcurrentMap<UUID, FoliaWorldSpatialIndex<T>> worlds = new ConcurrentHashMap<>();
        private final FoliaExecutionService execution;
        private final ILogger logger;

        private Session(AtomicReference<@Nullable Session<T>> active, NamespacedKey key,
                        Function<Chunk, ? extends Collection<FoliaSpatialEntry<T>>> source,
                        FoliaExecutionService execution, ILogger logger) {
            this.active = active;
            this.key = key;
            this.source = source;
            this.execution = execution;
            this.logger = logger;
        }

        /** 复制来源集合并在发布前验证全部坐标，同位置的不同条目分别保留。 */
        private Set<FoliaSpatialEntry<T>> read(Chunk chunk) {
            var entries = new HashSet<>(source.apply(chunk));
            validate(chunk, entries);
            return entries;
        }

        /** 防止跨区条目随错误的区块被恢复或移除。 */
        private void validate(Chunk chunk, Collection<FoliaSpatialEntry<T>> entries) {
            if (entries.isEmpty()) {
                return;
            }
            var world = chunk.getWorld();
            var id = world.getUID();
            int x = chunk.getX();
            int z = chunk.getZ();
            int minY = world.getMinHeight();
            int maxY = world.getMaxHeight();
            for (var entry : entries) {
                var position = entry.position();
                if (!id.equals(position.worldId()) || x != position.chunkX() || z != position.chunkZ()
                        || position.y() < minY || position.y() >= maxY) {
                    throw new IllegalArgumentException("空间条目超出区块或世界范围：" + key + "，位置 " + position);
                }
            }
        }

        /** 先核对区域所有权，再访问加载状态，避免查询旧句柄时触发区块加载。 */
        private FoliaWorldSpatialIndex<T> owned(Chunk chunk) {
            var world = chunk.getWorld();
            if (!Bukkit.isOwnedByCurrentRegion(world, chunk.getX(), chunk.getZ()) || !chunk.isLoaded()) {
                throw new IllegalStateException("当前线程未持有已加载的空间索引区块。");
            }
            var id = world.getUID();
            var index = worlds.computeIfAbsent(id, uid -> new FoliaWorldSpatialIndex<>(uid, execution, logger));
            // 关闭可能已经遍历完旧世界表。补收在此期间创建的树，避免迟到写入再登记维护任务。
            if (active.get() != this) {
                unload(id);
                throw new CancellationException("空间索引所属的会话已经关闭。");
            }
            return index;
        }

        /** 同区块的事件和启动扫描由同一 Region 串行执行，每次使用回调时的存档内容。 */
        void restore(Chunk chunk) {
            if (active.get() != this) {
                return;
            }
            var world = owned(chunk);
            var entries = read(chunk);
            if (active.get() == this) {
                world.replace(Chunk.getChunkKey(chunk.getX(), chunk.getZ()), entries);
            }
        }

        /** 卸载时只访问成员表，不再读取即将失效的区块存档。 */
        void unload(UUID worldId, long chunk) {
            var world = worlds.get(worldId);
            if (world != null) {
                world.replace(chunk, Set.of());
            }
        }

        /** 卸载整个世界时取消本轮维护，再次加载同一 UUID 也会创建新树。 */
        void unload(UUID worldId) {
            var world = worlds.remove(worldId);
            if (world != null) {
                world.close();
            }
        }

        /** 先撤回查询入口，再释放该轮全部世界树。 */
        @Override
        public void close() {
            if (active.compareAndSet(this, null)) {
                worlds.values().forEach(FoliaWorldSpatialIndex::close);
                worlds.clear();
            }
        }
    }
}
