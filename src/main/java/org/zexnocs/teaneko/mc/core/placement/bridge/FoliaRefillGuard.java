package org.zexnocs.teaneko.mc.core.placement.bridge;

import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.HexFormat;
import java.util.concurrent.CopyOnWriteArraySet;

/**
 * 持区读取原格标记。引导和插件只共享不可变的字段声明，不缓存格位、区块或插件回调。
 * 声明随引导存活，插件停用后也要保护未清标的原格。清除原标本身就解除保护。
 *
 * @param field 已声明的区块位置字段
 * @param prefix 需要保留原格的标记前缀
 * @param above 同时保护正上格，并禁止两格被清空
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.12.0
 * @version MC-1.13.0
 */
@NullMarked
public record FoliaRefillGuard(NamespacedKey field, String prefix, boolean above) {
    private static final CopyOnWriteArraySet<FoliaRefillGuard> RULES = new CopyOnWriteArraySet<>();
    private static final ScopedValue<Replacement> REPLACING = ScopedValue.newInstance();

    /**
     * 单格拆除保留原生写入普通空气的能力。
     *
     * @param field 原格的持久字段
     * @param prefix 拆除凭据前缀
     */
    public FoliaRefillGuard(NamespacedKey field, String prefix) {
        this(field, prefix, false);
    }

    /** 同一声明可由重启的插件重复提供，不引入第二份格位状态。 */
    public void register() {
        RULES.add(this);
    }

    /** @return 当前引导是否已接收过保护声明 */
    public static boolean registered() {
        return !RULES.isEmpty();
    }

    /**
     * @param data 所属区块当前的原生持久数据
     * @param x 方块横坐标
     * @param y 方块高度
     * @param z 方块纵坐标
     * @return 该格是否受本格或正下格的标记保护
     */
    public static boolean protectedAt(PersistentDataContainer data, int x, int y, int z) {
        return protectedAt(data, x, y, z, false, null, false);
    }

    /**
     * 只有双格声明约束清空操作。上格恢复时原生世界和区块各核准同一写入一次，其他入口仍按标记拒绝。
     *
     * @param data 实际写入区块的持久数据
     * @param x 方块横坐标
     * @param y 方块高度
     * @param z 方块纵坐标
     * @param air 是否清空原格
     * @param target 原生恢复写入的实际目标状态，其他检查为空
     * @param direct 当前是否已进入区块写入
     * @return 是否应拒绝本次操作
     */
    public static boolean protectedAt(PersistentDataContainer data, int x, int y, int z, boolean air,
                                      @Nullable BlockData target, boolean direct) {
        if (RULES.isEmpty() || data.isEmpty()) {
            return false;
        }
        for (var rule : RULES) {
            if (air && !rule.above) {
                continue;
            }
            var value = data.get(keyAt(rule.field, x, y, z), PersistentDataType.STRING);
            if (value != null && value.startsWith(rule.prefix)) {
                return true;
            }
            if (rule.above) {
                var lower = data.get(keyAt(rule.field, x, y - 1, z), PersistentDataType.STRING);
                if (lower != null && lower.startsWith(rule.prefix)) {
                    if (target == null || !REPLACING.isBound()) {
                        return true;
                    }
                    var write = REPLACING.get();
                    if (!rule.field.equals(write.field) || !rule.prefix.equals(write.prefix) || data != write.data
                            || x != write.x || y != write.y || z != write.z
                            || !lower.equals(write.marker) || !target.equals(write.target)
                            || write.step != (direct ? 1 : 0)) {
                        return true;
                    }
                    write.step++;
                }
            }
        }
        return false;
    }

    /** @return 仅在恢复调用栈内需要将原生目标状态转换为 Bukkit 数据核对 */
    public static boolean replacing() {
        return REPLACING.isBound();
    }

    /**
     * 在持区同步恢复上格。始终保留下格原标，不把写入许可交给业务回调或物理更新。
     *
     * @param upper 上格，调用方已核对原田和位置
     * @param marker 下格的完整待办原文
     * @param target 上格需要恢复的状态
     * @throws IllegalStateException 未持区、标记不符、重入或原生写入未生效
     */
    public void replaceUpper(Block upper, String marker, BlockData target) {
        var world = upper.getWorld();
        int x = upper.getX();
        int y = upper.getY();
        int z = upper.getZ();
        if (!above || !RULES.contains(this) || !marker.startsWith(prefix) || REPLACING.isBound()
                || !Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4) || !world.isChunkLoaded(x >> 4, z >> 4)) {
            throw new IllegalStateException("双格恢复未持有已加载区块或当前没有写入资格。");
        }
        var data = upper.getChunk().getPersistentDataContainer();
        var key = keyAt(field, x, y - 1, z);
        if (!marker.equals(data.get(key, PersistentDataType.STRING))) {
            throw new IllegalStateException("恢复上格前下格操作标记已变化。");
        }
        var write = new Replacement(field, prefix, data, x, y, z, marker, target.clone());
        ScopedValue.where(REPLACING, write).run(() -> upper.setBlockData(write.target, false));
        if (!write.target.equals(upper.getBlockData()) || !marker.equals(data.get(key, PersistentDataType.STRING))) {
            throw new IllegalStateException("上格恢复未生效或操作标记已变化。");
        }
    }

    /**
     * 仅在一次同步写块内借用当前区块容器，区分相同局部坐标的不同世界和区块。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private static final class Replacement {
        final NamespacedKey field;
        final String prefix;
        final PersistentDataContainer data;
        final int x;
        final int y;
        final int z;
        final String marker;
        final BlockData target;
        int step;

        Replacement(NamespacedKey field, String prefix, PersistentDataContainer data, int x, int y, int z,
                    String marker, BlockData target) {
            this.field = field;
            this.prefix = prefix;
            this.data = data;
            this.x = x;
            this.y = y;
            this.z = z;
            this.marker = marker;
            this.target = target;
        }
    }

    /**
     * 复用方块字段的原始编码，不改变历史存档。调用者负责确认区块归属。
     *
     * @param field 字段标识
     * @param x 方块横坐标
     * @param y 有符号高度
     * @param z 方块纵坐标
     * @return 当前区块内该格的完整持久键
     */
    public static NamespacedKey keyAt(NamespacedKey field, int x, int y, int z) {
        long packed = (Integer.toUnsignedLong(y) << 8) | ((x & 15) << 4) | (z & 15);
        return new NamespacedKey(field.getNamespace(), "block/" + HexFormat.of().toHexDigits(packed, 10)
                + "/" + field.getKey());
    }
}
