package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

/**
 * 原料只在确认时扣除。余数和全部已产芽珀共用一个库存字段，一起提交或一起撤销。
 *
 * @param version 计分与库存格式版本
 * @param progress 本机尚未兑换的进度
 * @param product 出口实物的单件样品，取空后清除
 * @param productCount 出口实存的芽珀枚数
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
record RecyclerStock(int version, long progress, @Nullable StackSample product, int productCount)
        implements IWorkshopProduction.IState {
    static final int VERSION = 1;
    static final long THRESHOLD = 1_000_000L;
    static final int CAPACITY = 64;

    /** 已有样品须与已存件数及本机容量一致，不能靠截断恢复。 */
    RecyclerStock {
        if (version != VERSION || progress < 0 || progress >= THRESHOLD || (product == null
                ? productCount != 0
                : productCount <= 0 || productCount > CAPACITY || product.maxStackSize() != CAPACITY)) {
            throw new IllegalArgumentException("回收机版本、进度或芽珀库存无效。");
        }
    }

    static RecyclerStock empty() {
        return new RecyclerStock(VERSION, 0, null, 0);
    }

    boolean removable() {
        return progress == 0 && productCount == 0;
    }

    /** @return 即时回收没有后续结算时间 */
    @Override
    public long nextAt() {
        return Long.MAX_VALUE;
    }

    /**
     * 按投料前的余点计算，不按原槽件数截断，避免把不足一枚的整叠当成凑足。
     *
     * @param value 原槽核定的单件计分依据
     * @return 凑足下一枚所需的最少产物件数，种袋不适用时返回零
     */
    int amountToNext(RecyclerValue value) {
        return value.tier() < 0 ? 0 : Math.toIntExact(Math.ceilDiv(THRESHOLD - progress, value.points()));
    }

    /** @return 兑换前总进度，供超容预览和实际结算共用 */
    long total(RecyclerValue value, int amount) {
        if (amount <= 0 || amount > 64) {
            throw new IllegalArgumentException("回收数量必须在 1 至 64 之间。");
        }
        return Math.addExact(progress, Math.multiplyExact(value.points(), amount));
    }

    /** @return 整笔投料后的实存。已满或本次超容时拒绝整笔，不吞原料或余数 */
    @Nullable RecyclerStock recycle(RecyclerValue value, int amount, StackSample amber) {
        if (amber.maxStackSize() != CAPACITY || product != null && !product.equals(amber)) {
            throw new IllegalArgumentException("出口样品与本机不符。");
        }
        long total = total(value, amount);
        long count = productCount + total / THRESHOLD;
        if (productCount == CAPACITY || count > CAPACITY) {
            return null;
        }
        return new RecyclerStock(version, total % THRESHOLD, count == 0 ? null : amber, (int) count);
    }

    /** 只扣背包实际接纳的件数，保留尚未达标的进度。 */
    RecyclerStock withdraw(int amount) {
        if (amount <= 0 || amount > productCount) {
            throw new IllegalArgumentException("取出的芽珀数量超出本机实存。");
        }
        int remaining = productCount - amount;
        return new RecyclerStock(version, progress, remaining == 0 ? null : product, remaining);
    }
}
