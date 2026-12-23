package org.zexnocs.teaneko.mc.core.recipe;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaInventorySlots;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 一次加工的不可变槽位决策与单次提交凭据。计划不持有库存活对象，
 * 提交由配方服务复核注册版本、所有观察槽及输出容量上限后执行。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaRecipePlan {
    private final NamespacedKey recipeId;
    private final Object registrySnapshot;
    private final List<Integer> inputSlots;
    private final List<Integer> outputSlots;
    private final @Nullable ItemStack[] inputBefore;
    private final @Nullable ItemStack[] outputBefore;
    private final @Nullable ItemStack[] inputAfter;
    private final @Nullable ItemStack[] outputAfter;
    private final int outputLimit;
    private final List<Integer> consumedAmounts;
    private final AtomicBoolean attempted = new AtomicBoolean();

    FoliaRecipePlan(NamespacedKey recipeId, Object registrySnapshot,
                     List<Integer> inputSlots, List<Integer> outputSlots,
                     @Nullable ItemStack[] inputBefore, @Nullable ItemStack[] outputBefore,
                     @Nullable ItemStack[] inputAfter, @Nullable ItemStack[] outputAfter,
                     int outputLimit, List<Integer> consumedAmounts) {
        this.recipeId = recipeId;
        this.registrySnapshot = registrySnapshot;
        this.inputSlots = inputSlots;
        this.outputSlots = outputSlots;
        this.inputBefore = inputBefore;
        this.outputBefore = outputBefore;
        this.inputAfter = inputAfter;
        this.outputAfter = outputAfter;
        this.outputLimit = outputLimit;
        this.consumedAmounts = List.copyOf(consumedAmounts);
    }

    /** @return 此计划使用的配方标识 */
    public NamespacedKey recipeId() {
        return recipeId;
    }

    /** @return 与输入视图顺序对应的扣除数量，催化剂占用不计入扣除 */
    public List<Integer> consumedAmounts() {
        return consumedAmounts;
    }

    /**
     * 在所有读取条件仍成立时提交，每个计划最多尝试一次。部分写入失败时恢复已经触碰的槽。
     */
    boolean commit(Object currentSnapshot, FoliaInventorySlots input, FoliaInventorySlots output) {
        if (registrySnapshot != currentSnapshot) {
            throw new IllegalStateException("配方注册表已经变化，请重新计算加工计划。");
        }
        if (!inputSlots.equals(input.slots()) || !outputSlots.equals(output.slots())) {
            throw new IllegalArgumentException("提交使用的槽位与加工计划不一致。");
        }
        if (!attempted.compareAndSet(false, true)) {
            throw new IllegalStateException("加工计划已经提交过，不能重复使用。");
        }
        if (output.inventory().getMaxStackSize() != outputLimit
                || !unchanged(input, inputBefore) || !unchanged(output, outputBefore)) {
            return false;
        }
        var changes = new FoliaInventoryChanges();
        collectChanges(changes, input, inputBefore, inputAfter);
        collectChanges(changes, output, outputBefore, outputAfter);
        changes.commit();
        return true;
    }

    private static boolean unchanged(FoliaInventorySlots view, @Nullable ItemStack[] expected) {
        for (int index = 0; index < expected.length; index++) {
            if (!same(view.inventory().getItem(view.slots().get(index)), expected[index])) {
                return false;
            }
        }
        return true;
    }

    private static void collectChanges(FoliaInventoryChanges changes, FoliaInventorySlots view,
                                       @Nullable ItemStack[] before, @Nullable ItemStack[] after) {
        for (int index = 0; index < before.length; index++) {
            if (!same(before[index], after[index])) {
                changes.add(view.inventory(), view.slots().get(index), copy(before[index]), copy(after[index]));
            }
        }
    }

    private static boolean same(@Nullable ItemStack first, @Nullable ItemStack second) {
        if (first == null || first.isEmpty()) {
            return second == null || second.isEmpty();
        }
        return second != null && first.getAmount() == second.getAmount() && first.isSimilar(second);
    }

    private static @Nullable ItemStack copy(@Nullable ItemStack stack) {
        return stack == null ? null : stack.clone();
    }
}
