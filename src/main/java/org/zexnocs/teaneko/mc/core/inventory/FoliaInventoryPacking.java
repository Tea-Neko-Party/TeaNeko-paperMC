package org.zexnocs.teaneko.mc.core.inventory;

import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * 在所属执行域的槽位副本上计算可容纳的成品数量，不接触真实库存。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaInventoryPacking {
    private FoliaInventoryPacking() {
    }

    /**
     * 先补齐同类物品堆，再按槽位顺序使用空槽。只替换能完整装入的份数对应的槽位，
     * 不修改原物品对象；没有一份能装入时保留整个数组。
     *
     * @param contents 本次操作独占的槽位计划，可包含之前已经分配的产物
     * @param product 成品样本，数量由每份产量单独指定
     * @param inventoryLimit 容器堆叠上限
     * @param perBatch 每份产量
     * @param maxBatches 本次最多允许的份数
     * @return 实际装入的完整份数
     * @throws IllegalArgumentException 每份产量非正或份数上限为负
     */
    public static int fitBatches(@Nullable ItemStack[] contents, ItemStack product, int inventoryLimit,
                                 int perBatch, int maxBatches) {
        if (perBatch <= 0 || maxBatches < 0) {
            throw new IllegalArgumentException("每份产量必须为正数，份数上限不能为负数。");
        }
        int limit = Math.min(inventoryLimit, product.getMaxStackSize());
        if (limit <= 0 || maxBatches == 0) {
            return 0;
        }

        long requested = (long) perBatch * maxBatches;
        long capacity = 0;
        int[] order = new int[contents.length];
        int count = 0;
        for (int slot = 0; slot < contents.length && capacity < requested; slot++) {
            ItemStack stack = contents[slot];
            if (stack != null && !stack.isEmpty() && stack.getAmount() < limit && product.isSimilar(stack)) {
                order[count++] = slot;
                capacity += limit - stack.getAmount();
            }
        }
        for (int slot = 0; slot < contents.length && capacity < requested; slot++) {
            ItemStack stack = contents[slot];
            if (stack == null || stack.isEmpty()) {
                order[count++] = slot;
                capacity += limit;
            }
        }

        int batches = Math.toIntExact(Math.min(maxBatches, capacity / perBatch));
        long remaining = (long) batches * perBatch;
        for (int index = 0; index < count && remaining > 0; index++) {
            int slot = order[index];
            ItemStack stack = contents[slot];
            int present = stack == null || stack.isEmpty() ? 0 : stack.getAmount();
            int added = (int) Math.min(remaining, limit - present);
            contents[slot] = product.asQuantity(present + added);
            remaining -= added;
        }
        return batches;
    }
}
