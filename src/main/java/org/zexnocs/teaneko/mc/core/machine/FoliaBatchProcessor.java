package org.zexnocs.teaneko.mc.core.machine;

import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;

import java.util.*;

/**
 * 在两个独立容器共同所属的区域线程上按完整配方份数转换普通物品。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaBatchProcessor {
    private final Map<Material, FoliaBatchRecipe> recipes;

    /**
     * 从玩法提供的配方建立不可变索引。此后同一处理器可供不同区域并发使用。
     *
     * @param recipes 当前加工方式支持的全部配方
     * @throws IllegalArgumentException 同一原料存在多个配方时抛出
     */
    public FoliaBatchProcessor(Collection<FoliaBatchRecipe> recipes) {
        Map<Material, FoliaBatchRecipe> indexed = new HashMap<>();
        for (FoliaBatchRecipe recipe : recipes) {
            if (indexed.putIfAbsent(recipe.input(), recipe) != null) {
                throw new IllegalArgumentException("同一加工方式重复声明了原料：" + recipe.input());
            }
        }
        this.recipes = Map.copyOf(indexed);
    }

    /**
     * 在原料和成品空间允许的范围内尽量加工。
     *
     * @param input 原料容器，所有储物槽均可提供原料
     * @param output 成品容器，须与输入容器的储物空间完全独立
     * @return 本次完成的配方总份数
     * @see #process(Inventory, Inventory, int)
     */
    public int process(Inventory input, Inventory output) {
        return process(input, output, Integer.MAX_VALUE);
    }

    /**
     * 按可用原料首次出现的槽位顺序分配成品空间和本次加工额度。相同物品可跨槽凑齐一份，
     * 带自定义数据或已超出堆叠上限的物品保留原样，避免回写时被服务端裁剪。
     * 调用方须在两个容器共同所属的执行域中操作，并提供槽位均可自由储物的容器，
     * 例如两个不同的木桶。熔炉、合成界面、玩家背包等带专用槽位的库存不适用。
     *
     * @param input 原料容器，所有储物槽均可提供原料
     * @param output 成品容器，须与输入容器的储物空间完全独立
     * @param maxBatches 本次所有配方合计最多完成的份数，为零时不读取库存槽位
     * @return 本次完成的配方总份数
     * @throws IllegalArgumentException 份数上限为负数、两个参数是同一库存，或库存含额外视图槽位时抛出
     */
    public int process(Inventory input, Inventory output, int maxBatches) {
        if (maxBatches < 0) {
            throw new IllegalArgumentException("加工份数上限不能为负数");
        }
        if (input.equals(output)) {
            throw new IllegalArgumentException("批量转换需要两个独立的储物空间");
        }
        if (maxBatches == 0 || recipes.isEmpty()) {
            return 0;
        }
        ItemStack[] inputs = storageSlots(input);
        int inputLimit = input.getMaxStackSize();
        Map<Material, ItemStack> plainItems = new HashMap<>();
        Map<FoliaBatchRecipe, List<Integer>> sourceSlots = new LinkedHashMap<>();
        for (int slot = 0; slot < inputs.length; slot++) {
            ItemStack stack = inputs[slot];
            if (stack == null || stack.isEmpty()) {
                continue;
            }
            FoliaBatchRecipe recipe = recipes.get(stack.getType());
            if (recipe != null && stack.getAmount() <= Math.min(inputLimit, stack.getMaxStackSize())
                    && stack.isSimilar(plainItems.computeIfAbsent(recipe.input(), ItemStack::of))) {
                sourceSlots.computeIfAbsent(recipe, ignored -> new ArrayList<>()).add(slot);
            }
        }
        if (sourceSlots.isEmpty()) {
            return 0;
        }

        var changes = new FoliaInventoryChanges();
        ItemStack[] outputs = storageSlots(output);
        ItemStack[] plannedOutput = outputs.clone();
        int outputLimit = output.getMaxStackSize();
        int totalBatches = 0;
        for (var entry : sourceSlots.entrySet()) {
            FoliaBatchRecipe recipe = entry.getKey();
            List<Integer> slots = entry.getValue();
            int budget = maxBatches - totalBatches;
            long requested = (long) budget * recipe.inputAmount();
            long available = 0;
            for (int slot : slots) {
                available += inputs[slot].getAmount();
                if (available >= requested) {
                    break;
                }
            }
            if (available < recipe.inputAmount()) {
                continue;
            }
            ItemStack product = plainItems.computeIfAbsent(recipe.output(), ItemStack::of);
            int supplied = Math.toIntExact(Math.min(budget, available / recipe.inputAmount()));
            int batches = FoliaInventoryPacking.fitBatches(plannedOutput, product, outputLimit,
                    recipe.outputAmount(), supplied);
            long remaining = (long) batches * recipe.inputAmount();
            for (int slot : slots) {
                if (remaining == 0) {
                    break;
                }
                ItemStack stack = inputs[slot];
                int used = (int) Math.min(remaining, stack.getAmount());
                int left = stack.getAmount() - used;
                changes.add(input, slot, stack, left == 0 ? null : stack.asQuantity(left));
                remaining -= used;
            }
            totalBatches += batches;
            if (totalBatches == maxBatches) {
                break;
            }
        }
        for (int slot = 0; slot < outputs.length; slot++) {
            if (outputs[slot] != plannedOutput[slot]) {
                changes.add(output, slot, outputs[slot], plannedOutput[slot]);
            }
        }
        changes.commit();
        return totalBatches;
    }

    /**
     * 普通容器的储物槽即其全部槽位，可直接按储物槽号写回。
     *
     * @param inventory 调用方提供的普通储物容器
     * @return 按槽位排列的物品
     * @throws IllegalArgumentException 库存还包含装备等额外槽位时抛出
     */
    private static ItemStack[] storageSlots(Inventory inventory) {
        ItemStack[] slots = inventory.getStorageContents();
        if (slots.length != inventory.getSize()) {
            throw new IllegalArgumentException("批量转换仅适用于所有槽位均可自由储物的普通容器");
        }
        return slots;
    }
}
