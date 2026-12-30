package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Barrel;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.Hopper;
import org.bukkit.inventory.Inventory;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;

import java.util.Arrays;
import java.util.Objects;
import java.util.UUID;

/**
 * 原版容器所属区域内的实例封签和最后一次实际改槽回执。撤销封签时保留旧回执供核账，
 * 新实例不会沿用旧游标。单条现场回执不能证明数据库和区块已经共同存盘。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
final class ContainerSeal {
    static final NamespacedKey ID = new NamespacedKey("teaneko", "workshop/container");
    static final NamespacedKey RECEIPT = new NamespacedKey("teaneko", "workshop/receipt");

    private ContainerSeal() {
    }

    /**
     * 跨重启持久化的箱桶引用，不带玩家授权。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Ref(FoliaBlockPosition position, Material type, UUID instanceId) {
    }

    /**
     * 仅在方块所属区域内借用已核验的实物，拒绝时只返回原因键。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Access(@Nullable Container value, @Nullable String reason) {
    }

    /** 仅仓储接口可从朝下且启用的原版漏斗取货，普通收集器的预览仍只接受箱桶。 */
    static @Nullable Hopper hopper(Block block) {
        if (block.getType() != Material.HOPPER
                || !(block.getBlockData() instanceof org.bukkit.block.data.type.Hopper data)
                || data.getFacing() != BlockFace.DOWN || !data.isEnabled()
                || !(block.getState(false) instanceof Hopper hopper) || hopper.isSnapshot()
                || hopper.isLocked() || hopper.hasLootTable()) {
            return null;
        }
        return hopper;
    }

    /** 普通预览只接收可访问的单箱和木桶。原版未生成的战利品不能由自动交付触发。 */
    static Access access(Block block, @Nullable Ref expected) {
        var type = block.getType();
        if (expected != null && expected.type() != type) {
            return new Access(null, "replaced");
        }
        if (expected != null && type == Material.HOPPER) {
            var input = hopper(block);
            return input == null ? new Access(null, "container_denied") : new Access(input, null);
        }
        if (type != Material.CHEST && type != Material.BARREL) {
            return new Access(null, "no_container");
        }
        if (!(block.getState(false) instanceof Container container) || container.isSnapshot()) {
            return new Access(null, "container_denied");
        }
        if (type == Material.CHEST && container instanceof Chest chest) {
            if (!(block.getBlockData() instanceof org.bukkit.block.data.type.Chest shape)
                    || shape.getType() != org.bukkit.block.data.type.Chest.Type.SINGLE) {
                return new Access(null, "double_chest");
            }
            if (chest.isBlocked() || chest.hasLootTable()) {
                return new Access(null, "container_denied");
            }
        } else if (type != Material.BARREL || !(container instanceof Barrel barrel) || barrel.hasLootTable()) {
            return new Access(null, "container_denied");
        }
        return container.isLocked() ? new Access(null, "container_denied") : new Access(container, null);
    }

    /** 只取已验证单箱的本体，不能借双箱组合视图跨区访问另一半。 */
    static Inventory inventory(Container container) {
        return container instanceof Chest chest ? chest.getBlockInventory() : container.getInventory();
    }

    /** 只读实物身份，不把损坏的封签当作尚未登记的新箱。 */
    static @Nullable UUID identity(Container container) {
        var data = container.getPersistentDataContainer();
        var value = data.get(ID, PersistentDataType.STRING);
        if (value == null && !data.has(ID)) {
            return null;
        }
        if (value == null || !UUID.fromString(value).toString().equals(value)) {
            throw new IllegalStateException("原版箱桶封签格式无效。");
        }
        return UUID.fromString(value);
    }

    /** 仅在预览新目标且已取得改签票后调用。 */
    static void sign(Container container) {
        var id = UUID.randomUUID();
        container.getPersistentDataContainer().set(ID, PersistentDataType.STRING, id.toString());
        if (!container.update(false, false) || !id.equals(identity(container))) {
            throw new IllegalStateException("箱桶已被替换，无法登记封签。");
        }
    }

    /** 在已确认的放置、合箱或拆箱事件内立即撤销，避免同一刻又拆回单箱而遗漏。 */
    static void revoke(Container container) {
        var data = container.getPersistentDataContainer();
        if (data.has(ID)) {
            data.remove(ID);
            if (!container.update(false, false)) {
                throw new IllegalStateException("无法撤销旧箱桶封签。");
            }
        }
    }

    /**
     * 回执保留提交时的封签和来源位置，供同一实物的轮转和失败回滚使用。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Receipt(UUID target, long sequence, UUID operation, UUID planter, int x, int y, int z) {
    }

    /** 按版本、容器 UUID、序号、操作 UUID、盆 UUID、盆的 X/Y/Z 读取原回执。 */
    static @Nullable Receipt receipt(Container container) {
        var pdc = container.getPersistentDataContainer();
        var data = pdc.get(RECEIPT, PersistentDataType.LONG_ARRAY);
        if (data == null && !pdc.has(RECEIPT)) {
            return null;
        }
        if (data == null || data.length != 11 || data[0] != 1 || data[3] <= 0) {
            throw new IllegalStateException("箱桶交付回执损坏或版本无法识别。");
        }
        return new Receipt(new UUID(data[1], data[2]), data[3], new UUID(data[4], data[5]),
                new UUID(data[6], data[7]), Math.toIntExact(data[8]),
                Math.toIntExact(data[9]), Math.toIntExact(data[10]));
    }

    /** 同一端点重复收到最新操作号时交由上层核账，禁止凭现场库存猜测成败或再次改槽。 */
    static @Nullable Receipt next(@Nullable Receipt previous, UUID id, UUID opId, MachineRef planter) {
        long sequence = 1;
        if (previous != null && id.equals(previous.target())) {
            if (opId.equals(previous.operation())) {
                return null;
            }
            sequence = Math.incrementExact(previous.sequence());
        }
        var pos = planter.position();
        return new Receipt(id, sequence, opId, planter.instanceId(), pos.x(), pos.y(), pos.z());
    }

    /** 冷读和原生写者均使用有序长整数数组的完整原文，不能只比较上次操作号。 */
    static String raw(@Nullable Receipt value) {
        return value == null ? "" : Arrays.toString(encoded(value));
    }

    private static long[] encoded(Receipt value) {
        return new long[]{1, value.target().getMostSignificantBits(), value.target().getLeastSignificantBits(),
                value.sequence(), value.operation().getMostSignificantBits(), value.operation().getLeastSignificantBits(),
                value.planter().getMostSignificantBits(), value.planter().getLeastSignificantBits(),
                value.x(), value.y(), value.z()};
    }

    /** 非快照方块只借用本次回调的活数据，避免用未改槽前的库存覆盖新结果。 */
    static void write(Container container, @Nullable Receipt value) {
        var data = container.getPersistentDataContainer();
        if (value == null) {
            data.remove(RECEIPT);
        } else {
            data.set(RECEIPT, PersistentDataType.LONG_ARRAY, encoded(value));
        }
        if (!container.update(false, false) || !Objects.equals(value, receipt(container))) {
            throw new IllegalStateException("箱桶交付回执未能完整写入。");
        }
    }
}
