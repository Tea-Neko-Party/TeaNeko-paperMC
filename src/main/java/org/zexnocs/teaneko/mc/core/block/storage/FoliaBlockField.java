package org.zexnocs.teaneko.mc.core.block.storage;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.persistence.PersistentDataType;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.*;

/**
 * 将扩展的一个类型化字段按方块位置保存在所属区块的持久数据容器中。
 * 调用方在目标 Region 内借用已加载的区块，可以在之后的回调中复用字段声明。
 * 区块保存时一并持久化；方块移除或替换时由扩展决定是否清理字段。
 * <p>
 * 每个扩展命名空间的 {@code block/<十位十六进制局部坐标>/<字段路径>} 用于存储这些条目。
 * 对单个位置的操作直接访问对应的键。
 *
 * @param <T> 扩展读写的值类型
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.0.0
 * @version MC-1.12.0
 */
public final class FoliaBlockField<T> {
    private static final String PREFIX = "block/";
    private static final int COORDINATE_DIGITS = 10;

    private final NamespacedKey field;
    private final String suffix;
    private final PersistentDataType<?, T> type;

    /**
     * @param field 扩展拥有的稳定字段标识
     * @param type 字段的持久化类型，同一标识由扩展维护兼容的编码
     * @throws IllegalArgumentException 拼接位置后超出 Bukkit 键长度上限
     */
    public FoliaBlockField(NamespacedKey field, PersistentDataType<?, T> type) {
        Objects.requireNonNull(field, "方块字段标识不能为空。");
        this.type = Objects.requireNonNull(type, "方块字段类型不能为空。");
        this.field = field;
        this.suffix = "/" + field.getKey();
        if (field.getNamespace().length() + 1 + PREFIX.length() + COORDINATE_DIGITS + suffix.length() > Short.MAX_VALUE) {
            throw new IllegalArgumentException("方块字段标识过长，无法生成区块持久化键。");
        }
    }

    /** @return 未附加坐标的持久字段标识，供引导复用同一声明 */
    public NamespacedKey field() {
        return field;
    }

    /**
     * 读取单个位置的字段；持久化数据的类型或解码错误会传回调用方。
     *
     * @param chunk 位置所属的已加载区块
     * @param position 方块位置快照
     * @return 字段值，尚未写入或已清理时为空
     * @throws IllegalArgumentException 位置与区块、世界高度不符或字段解码失败
     * @throws IllegalStateException 当前线程未持有区块或区块已卸载
     */
    public Optional<T> read(Chunk chunk, FoliaBlockPosition position) {
        NamespacedKey key = keyAt(chunk, position);
        return Optional.ofNullable(chunk.getPersistentDataContainer().get(key, type));
    }

    /**
     * 写入指定位置的字段，已有值由本次写入覆盖。
     *
     * @param chunk 位置所属的已加载区块
     * @param position 方块位置快照
     * @param value 要保存的值
     * @throws IllegalArgumentException 位置与区块或世界高度不符
     * @throws IllegalStateException 当前线程未持有区块或区块已卸载
     */
    public void write(Chunk chunk, FoliaBlockPosition position, T value) {
        Objects.requireNonNull(value, "方块字段值不能为空。");
        NamespacedKey key = keyAt(chunk, position);
        chunk.getPersistentDataContainer().set(key, type, value);
    }

    /**
     * 清理指定位置的字段，重复清理不会将区块标记为已修改。
     *
     * @param chunk 位置所属的已加载区块
     * @param position 方块位置快照
     * @return 实际删除了条目时为 {@code true}
     * @throws IllegalArgumentException 位置与区块或世界高度不符
     * @throws IllegalStateException 当前线程未持有区块或区块已卸载
     */
    public boolean remove(Chunk chunk, FoliaBlockPosition position) {
        NamespacedKey key = keyAt(chunk, position);
        var data = chunk.getPersistentDataContainer();
        if (!data.has(key)) {
            return false;
        }
        data.remove(key);
        return true;
    }

    /**
     * 枚举一个已加载区块中带有此字段的位置。适用于区块载入后恢复索引，
     * 耗时取决于区块内的持久化键数。
     *
     * @param chunk 当前区域借用的已加载区块
     * @return 位置的不可变快照
     * @throws IllegalStateException 区块不在当前执行域、已卸载或字段条目的坐标损坏
     */
    public Set<FoliaBlockPosition> positions(Chunk chunk) {
        World world = requireLoaded(chunk);
        UUID worldId = world.getUID();
        int baseX = chunk.getX() << 4;
        int baseZ = chunk.getZ() << 4;
        int minY = world.getMinHeight();
        int maxY = world.getMaxHeight();
        int suffixStart = PREFIX.length() + COORDINATE_DIGITS;
        Set<FoliaBlockPosition> positions = new HashSet<>();
        for (var key : chunk.getPersistentDataContainer().getKeys()) {
            String path = key.getKey();
            if (!field.getNamespace().equals(key.getNamespace()) || !path.startsWith(PREFIX)
                    || path.length() != suffixStart + suffix.length() || !path.endsWith(suffix)
                    || path.indexOf('/', PREFIX.length()) != suffixStart) {
                continue;
            }
            long packed;
            try {
                packed = HexFormat.fromHexDigitsToLong(path, PREFIX.length(), suffixStart);
            } catch (IllegalArgumentException exception) {
                throw new IllegalStateException("区块持久化条目的方块坐标无效：" + key, exception);
            }
            int y = (int) (packed >>> 8);
            if (y < minY || y >= maxY) {
                throw new IllegalStateException("区块持久化条目的方块高度超出世界范围：" + key);
            }
            int x = baseX + (int) ((packed >>> 4) & 15);
            int z = baseZ + (int) (packed & 15);
            positions.add(new FoliaBlockPosition(worldId, x, y, z));
        }
        return Set.copyOf(positions);
    }

    /**
     * 核对借用位置，并把完整的有符号 Y 和区块内的 X、Z 各四位编码为定长键。
     *
     * @param chunk 所属 Region 内借用的区块
     * @param position 字段位置
     * @return 区块持久数据中的完整键，可供正式文件回读核验
     * @throws IllegalArgumentException 位置与区块不匹配或高度越界
     * @throws IllegalStateException 当前线程不持有已加载区块
     */
    public NamespacedKey keyAt(Chunk chunk, FoliaBlockPosition position) {
        if (chunk.getX() != position.chunkX() || chunk.getZ() != position.chunkZ()
                || !chunk.getWorld().getUID().equals(position.worldId())) {
            throw new IllegalArgumentException("方块位置不属于提供的世界和区块。");
        }
        World world = requireLoaded(chunk);
        if (position.y() < world.getMinHeight() || position.y() >= world.getMaxHeight()) {
            throw new IllegalArgumentException("方块 Y 坐标超出世界高度：" + position.y());
        }
        return FoliaRefillGuard.keyAt(field, position.x(), position.y(), position.z());
    }

    /**
     * 获取区块容器前确认归属和加载状态，防止服务端为过期区块句柄发起加载。
     */
    private static World requireLoaded(Chunk chunk) {
        World world = chunk.getWorld();
        if (!Bukkit.isOwnedByCurrentRegion(world, chunk.getX(), chunk.getZ())) {
            throw new IllegalStateException("当前线程未持有区块所属的 Folia 区域。");
        }
        if (!chunk.isLoaded()) {
            throw new IllegalStateException("无法访问已卸载区块内的方块字段。");
        }
        return world;
    }
}
