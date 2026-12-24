package org.zexnocs.teaneko.mc.core.inventory;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次同步库存提交的修改集。只在同时持有相关库存的执行域内创建和使用，不跨回调保存。
 * 调用方负责核对库存版本和槽位归属，本类负责写入及失败时的逆序恢复。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.0.0
 * @version MC-1.6.0
 */
public final class FoliaInventoryChanges {
    private final List<Change> changes = new ArrayList<>();

    /**
     * 借用槽位的前后值，提交结束前调用方不得再修改它们。
     *
     * @param inventory 所属库存
     * @param slot 实际库存槽号
     * @param before 原值，空槽为 null
     * @param after 待写入值，清空时为 null
     */
    public void add(Inventory inventory, int slot, @Nullable ItemStack before, @Nullable ItemStack after) {
        changes.add(new Change(inventory, slot, before, after));
    }

    /**
     * 按登记顺序写入，失败时也恢复可能已部分写入的当前槽。无论结果如何，均释放库存引用。
     *
     * @throws RuntimeException 写入失败时抛出原始异常，恢复异常附加在原始异常上
     */
    public void commit() {
        commit(null);
    }

    /**
     * 与同一执行域内的最后一步操作一起提交。该操作失败时也还原库存，不能在成功后异步抛错。
     *
     * @param finish 槽位全部写入后执行的同步操作，空值表示只写库存
     * @throws RuntimeException 写入或最后一步操作失败时抛出原始异常
     */
    public void commit(@Nullable Runnable finish) {
        int touched = 0;
        try {
            for (var change : changes) {
                touched++;
                change.inventory().setItem(change.slot(), change.after());
            }
            if (finish != null) {
                finish.run();
            }
        } catch (RuntimeException failure) {
            for (int index = touched - 1; index >= 0; index--) {
                var change = changes.get(index);
                try {
                    change.inventory().setItem(change.slot(), change.before());
                } catch (RuntimeException restoreFailure) {
                    if (restoreFailure != failure) {
                        failure.addSuppressed(restoreFailure);
                    }
                }
            }
            throw failure;
        } finally {
            changes.clear();
        }
    }

    /**
     * 同一执行域内临时借用的槽位及其前后值。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.0.0
     * @version MC-1.6.0
     */
    private record Change(Inventory inventory, int slot, @Nullable ItemStack before, @Nullable ItemStack after) {
    }
}
