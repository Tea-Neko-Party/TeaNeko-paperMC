package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.util.Objects;

/**
 * 单格原料与单格成品的共同库存。未完份数仍包含在原料数量内，只有整份到期才同步扣料、入库。
 * 等待空位时没有截止点，腾出足够空间才从该时刻重新计满一份。
 *
 * @param at 最近一次改变库存或批次的毫秒时刻
 * @param batch 本次确认的总份数，空闲时为零
 * @param remaining 包含正在加工的一份
 * @param nextAt 下一份结算时刻，空闲或待取时为最大值
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
record ProcessingStock(int version, long at, @Nullable Feed feed, int inputCount,
                       @Nullable StackSample product, int productCount, int batch, int remaining, long nextAt)
        implements IWorkshopProduction.IState {
    static final int LIMIT = 8;
    static final int SECONDS = 8;
    static final long DURATION = SECONDS * 1000L;
    static final ProcessingStock EMPTY = new ProcessingStock(1, 0, null, 0, null, 0, 0, 0, Long.MAX_VALUE);

    /**
     * 原料类型锁定至取空。result 是配方的单件样品，不计入实存数量。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    record Feed(ProcessingRecipe recipe, StackSample sample, StackSample result) {
        Feed {
            Objects.requireNonNull(recipe);
            Objects.requireNonNull(sample);
            Objects.requireNonNull(result);
            if (result.maxStackSize() < recipe.amount) {
                throw new IllegalArgumentException("加工产物无法容纳一整份。");
            }
        }

        /** 出口已有同品时沿用已验真的实存编码，避免序列化顺序差异阻止合堆。 */
        static Feed of(ProcessingRecipe recipe, ItemStack input, @Nullable StackSample product) {
            var result = ItemStack.of(recipe.output);
            var sample = product != null && product.item(1).isSimilar(result) ? product : StackSample.of(result);
            return new Feed(recipe, StackSample.of(input), sample);
        }

        /** 只能向空出口或能装下整份的同品出口交付。 */
        boolean fits(@Nullable StackSample product, int count) {
            return product == null || result.equals(product) && count <= result.maxStackSize() - recipe.amount;
        }
    }

    /** 读档与在线写入共用数量和时序约束，不能用错误的待取状态跳过容量检查。 */
    ProcessingStock {
        if (version != 1 || at < 0 || (feed == null ? inputCount != 0
                : inputCount < 1 || inputCount > feed.sample.maxStackSize())
                || (product == null ? productCount != 0 : productCount < 1 || productCount > product.maxStackSize())) {
            throw new IllegalArgumentException("加工机版本、时刻或库存数量不符。");
        }
        if (remaining < 0 || remaining > inputCount || remaining > batch || batch > LIMIT
                || remaining == 0 && batch != 0) {
            throw new IllegalArgumentException("加工机批次与剩余原料不符。");
        }
        boolean running = remaining > 0 && feed.fits(product, productCount);
        if (running ? nextAt == Long.MAX_VALUE || nextAt <= at || nextAt - at > DURATION
                : nextAt != Long.MAX_VALUE) {
            throw new IllegalArgumentException("加工机截止时刻与出口状态不符。");
        }
    }

    /** 已排入的原料在满仓时也不可取出。 */
    int available() {
        return inputCount - remaining;
    }

    boolean removable() {
        return inputCount == 0 && productCount == 0;
    }

    /** 开批仅锁定份数，出口已满也保留本次安排。 */
    ProcessingStock start(int count, long now) {
        if (remaining != 0 || count < 1 || count > Math.min(inputCount, LIMIT)) {
            throw new IllegalArgumentException("本次加工份数不在可用范围内。");
        }
        long due = feed.fits(product, productCount) ? now + DURATION : Long.MAX_VALUE;
        return new ProcessingStock(version, now, feed, inputCount, product, productCount, count, count, due);
    }

    /** 选入的样品由玩家域核验。存取余料均保留原排期，原料取空才解除品种锁定。 */
    ProcessingStock changeInput(Feed selected, int delta, long now) {
        if (feed != null && !feed.equals(selected)) {
            throw new IllegalArgumentException("加工机原料必须与实存同品。");
        }
        int count = Math.addExact(inputCount, delta);
        return new ProcessingStock(version, now, count == 0 ? null : selected, count, product, productCount,
                batch, remaining, nextAt);
    }

    /** 取走成品后只在首次腾出整份空间时续做。部分取货不会重置正在运行的计时。 */
    ProcessingStock withdraw(int amount, long now) {
        if (amount < 1 || amount > productCount) {
            throw new IllegalArgumentException("取货量超过加工机实存。");
        }
        int count = productCount - amount;
        var kept = count == 0 ? null : product;
        long due = remaining > 0 && nextAt == Long.MAX_VALUE && feed.fits(kept, count) ? now + DURATION : nextAt;
        return new ProcessingStock(version, now, feed, inputCount, kept, count, batch, remaining, due);
    }
}
