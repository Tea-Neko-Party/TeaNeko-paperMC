package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.inventory.Inventory;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

/**
 * 在一次区域回调中借用的库存及槽位。调用方选择允许读写的槽位，
 * 可用于工作站中互不重叠的输入区与输出区，不能缓存到异步业务。
 *
 * @param inventory 当前执行域拥有的库存
 * @param slots 顺序明确且不重复的槽位编号
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaInventorySlots(Inventory inventory, List<Integer> slots) {
    /** @throws IllegalArgumentException 槽位重复或越界时抛出 */
    public FoliaInventorySlots {
        Objects.requireNonNull(inventory, "库存不能为空。");
        slots = List.copyOf(slots);
        if (new HashSet<>(slots).size() != slots.size()
                || slots.stream().anyMatch(slot -> slot < 0 || slot >= inventory.getSize())) {
            throw new IllegalArgumentException("配方库存槽位存在重复或超出库存范围。");
        }
    }

    /**
     * @param inventory 当前回调的库存
     * @param slots 允许加工使用的槽位
     * @return 槽位借用视图
     */
    public static FoliaInventorySlots of(Inventory inventory, int... slots) {
        return new FoliaInventorySlots(inventory, Arrays.stream(slots).boxed().toList());
    }

    /**
     * @param inventory 所有槽位均可自由存放物品的普通容器
     * @return 普通容器的所有储物槽
     * @throws IllegalArgumentException 储物槽不是库存全部槽位时抛出
     */
    public static FoliaInventorySlots storage(Inventory inventory) {
        if (inventory.getStorageContents().length != inventory.getSize()) {
            throw new IllegalArgumentException("需要为包含专用槽位的库存显式选择可用槽。");
        }
        return new FoliaInventorySlots(inventory, IntStream.range(0, inventory.getSize()).boxed().toList());
    }
}
