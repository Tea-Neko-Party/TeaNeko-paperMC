package org.zexnocs.folia.storage;

import java.util.BitSet;
import java.util.function.BooleanSupplier;

/**
 * 一次不可重入的储物槽写入。只允许既定顺序的前进和包含当前失败槽的逆向恢复。
 * 玩家和容器各自在其拥有域建立独立窗口，窗口结束后不再允许任何槽位写入。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
public final class FoliaSlotMutation {
    private final Thread owner = Thread.currentThread();
    private final int[] slots;
    private int position;
    private boolean restoring;
    private boolean entered;
    private boolean active;

    /**
     * @param slots 正向提交的完整有序槽位
     * @param size 槽号上界，普通背包为 36，单箱和木桶为 27。仅已核实副手票的玩家写者传入 41
     * @throws IllegalArgumentException 槽表为空、重复或越界
     */
    public FoliaSlotMutation(int[] slots, int size) {
        this.slots = slots.clone();
        var used = new BitSet();
        for (int slot : this.slots) {
            if (slot < 0 || slot >= size || used.get(slot)) {
                throw new IllegalArgumentException("改槽计划包含重复或无效的储物槽：" + slot);
            }
            used.set(slot);
        }
        if (slots.length == 0) {
            throw new IllegalArgumentException("改槽计划为空");
        }
    }

    /**
     * 在真正触碰当前槽之前记账，转换物品或赋值失败时仍可逆向恢复当前槽。
     *
     * @param slot 本次实际储物槽号
     * @throws IllegalStateException 越权、跨线程或写入顺序不符
     */
    public void claim(int slot) {
        if (owner == Thread.currentThread() && active) {
            if (!restoring && position < slots.length && slots[position] == slot) {
                position++;
                return;
            }
            if (position > 0 && slots[position - 1] == slot) {
                restoring = true;
                position--;
                return;
            }
        }
        throw new IllegalStateException("写入越过授权储物槽：" + slot);
    }

    /**
     * @param action 闭合在本次窗口内的认领、写入和逆向恢复
     * @return 完整提交返回真，零写或完整恢复返回假
     * @throws IllegalStateException 窗口重复使用或结果与实际写入不符
     */
    public boolean execute(BooleanSupplier action) {
        if (owner != Thread.currentThread() || entered) {
            throw new IllegalStateException("改槽窗口已使用或不在原执行域");
        }
        entered = true;
        active = true;
        try {
            boolean changed = action.getAsBoolean();
            if (changed ? restoring || position != slots.length : position != 0) {
                throw new IllegalStateException("改槽结果与实际提交或回滚顺序不符");
            }
            return changed;
        } finally {
            active = false;
        }
    }
}
