package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.util.Objects;

/**
 * 单格原料与单格成品的共同库存。实存原料包含在制，只有整份到期才同步扣料、入库。
 * 旧库存按原批次锁料，新投逐份锁料，等待空位不累计时间。
 *
 * @param version 1 只续已确认的旧批，2 按机内余料逐份接续
 * @param at 最近一次改变库存或批次的毫秒时刻
 * @param batch 旧批确认的总份数，新投只在加工时为一
 * @param remaining 已锁定的原料份数
 * @param nextAt 下一份结算时刻，空闲或待取时为最大值
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
 */
record ProcessingStock(int version, long at, @Nullable Feed feed, int inputCount,
                       @Nullable StackSample product, int productCount, int batch, int remaining, long nextAt)
        implements IWorkshopProduction.IState {
    /** 物流补到上限，沿用旧批的最大份数。 */
    static final int LIMIT = 8;
    static final int SECONDS = 8;
    private static final long DURATION = SECONDS * 1000L;
    static final ProcessingStock EMPTY = new ProcessingStock(1, 0, null, 0, null, 0, 0, 0, Long.MAX_VALUE);

    /**
     * 原料类型锁定至取空。result 是配方的单件样品，不计入实存数量。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.9.0
     * @version MC-1.11.0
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

        /** 玩家手投从实物取得单件样品。 */
        static Feed of(ProcessingRecipe recipe, ItemStack input, @Nullable StackSample product) {
            return of(recipe, StackSample.of(input), product);
        }

        /** 出口已有同品时沿用已验真的实存编码，避免序列化顺序差异阻止合堆。 */
        static Feed of(ProcessingRecipe recipe, StackSample input, @Nullable StackSample product) {
            var result = ItemStack.of(recipe.output);
            var sample = product != null && product.item(1).isSimilar(result) ? product : StackSample.of(result);
            return new Feed(recipe, input, sample);
        }

        /** 在玩家实体域或受料区域核验整件物品，合堆时沿用既有库存的编码。 */
        boolean matches(@Nullable ProcessingRecipe identified, ItemStack input) {
            return recipe == identified && input.getMaxStackSize() == sample.maxStackSize()
                    && input.isSimilar(sample.item(1));
        }

        /** 同品只需腾出本份缺口，异品须取空原出口。 */
        private int clearance(@Nullable StackSample product, int count) {
            return result.equals(product) ? Math.max(0, count - (result.maxStackSize() - recipe.amount)) : count;
        }
    }

    /** 读档与在线写入共用数量和时序约束，不能用错误的待取状态跳过容量检查。 */
    ProcessingStock {
        if (version != 1 && version != 2 || at < 0 || (feed == null ? inputCount != 0
                : inputCount < 1 || inputCount > feed.sample.maxStackSize())
                || (product == null ? productCount != 0 : productCount < 1 || productCount > product.maxStackSize())) {
            throw new IllegalArgumentException("加工机版本、时刻或库存数量不符。");
        }
        if (remaining < 0 || remaining > inputCount || remaining > batch || batch > LIMIT
                || remaining == 0 && batch != 0) {
            throw new IllegalArgumentException("加工机批次与剩余原料不符。");
        }
        boolean fits = feed != null && feed.clearance(product, productCount) == 0;
        if (version == 2 && (batch != remaining || remaining != (fits ? 1 : 0))) {
            throw new IllegalArgumentException("自动加工的锁料数与出口空间不符。");
        }
        boolean running = remaining > 0 && fits;
        if (running ? nextAt == Long.MAX_VALUE || nextAt <= at || nextAt - at > DURATION
                : nextAt != Long.MAX_VALUE) {
            throw new IllegalArgumentException("加工机截止时刻与出口状态不符。");
        }
    }

    /** 只在原快照生效后、下一份结算前允许改动。离线核账传入封存的变更时刻。 */
    boolean editableAt(long time) {
        return time >= at && time < nextAt;
    }

    /** 旧主料未清空时不扩大原批授权。仅有旧成品时允许按出口余位重新投料。 */
    boolean legacyInput() {
        return version == 1 && inputCount > 0;
    }

    /** 预览和接收都按当前实存计算还须取出的成品件数。 */
    int clearance(Feed selected) {
        return selected.clearance(product, productCount);
    }

    /** 手投和转运共用的实际接收上限。首份放不下时不收新料。 */
    int inputSpace(Feed selected) {
        if (legacyInput() || feed != null && !feed.equals(selected) || clearance(selected) > 0) {
            return 0;
        }
        return selected.sample.maxStackSize() - inputCount;
    }

    /** 手投按原槽整叠或一件报价，受机内空间限制。报价后不得自行缩量。 */
    int depositAmount(Feed selected, int count, boolean single) {
        if (count < 1 || count > selected.sample.maxStackSize()) {
            return 0;
        }
        return Math.min(single ? 1 : count, inputSpace(selected));
    }

    /** 旧批保留已确认的余份，新投堵塞时没有锁料。 */
    int available() {
        return inputCount - remaining;
    }

    /** 旧闲料不因取走成品而启动。 */
    boolean blocked() {
        return (version == 2 ? inputCount : remaining) > 0 && nextAt == Long.MAX_VALUE;
    }

    boolean removable() {
        return inputCount == 0 && productCount == 0;
    }

    /**
     * 首次接收同笔开工，同品追加保留当前份的截止点。
     *
     * @param selected 已验真的主料和对应产物
     * @param amount 依原槽或转运缺口核定的实收份数
     * @param now 本次接收时刻
     * @return 同笔封存原料和截止点的库存
     * @throws IllegalArgumentException 品样、容量或接收时刻不符合当前库存时抛出
     */
    ProcessingStock accept(Feed selected, int amount, long now) {
        if (!editableAt(now) || amount < 1 || amount > inputSpace(selected)) {
            throw new IllegalArgumentException("加工机投料品样、可收数量或操作时间不符。");
        }
        long due = inputCount == 0 ? now + DURATION : nextAt;
        return new ProcessingStock(2, now, selected, inputCount + amount, product, productCount, 1, 1, due);
    }

    /** 按原排期退回余料。正增量仅用于复核旧版投料回执。 */
    ProcessingStock changeInput(Feed selected, int delta, long now) {
        boolean allowed = delta > 0 ? version == 1 && (feed == null || selected.equals(feed))
                && delta <= selected.sample.maxStackSize() - inputCount
                : delta < 0 && selected.equals(feed) && delta >= -available();
        if (!allowed || !editableAt(now)) {
            throw new IllegalArgumentException("加工机原料品样、存取数量或操作时间不符。");
        }
        int count = Math.addExact(inputCount, delta);
        return new ProcessingStock(version, now, count == 0 ? null : selected, count, product, productCount,
                batch, remaining, nextAt);
    }

    /**
     * 到期和解堵均从实际起点安排下一份。旧批只锁原余份，新投在整份能放下时才锁一份。
     *
     * @param from 上份截止或解堵时刻
     * @param input 结算后的主料实存
     * @param output 结算或取货后留下的成品样品
     * @param count 成品实存
     * @param legacyRemaining 旧批尚未完成的份数，新库存按实存接续
     * @return 已更新锁料数和下一份截止的库存
     */
    ProcessingStock schedule(long from, int input, @Nullable StackSample output, int count, int legacyRemaining) {
        boolean run = (version == 2 ? input : legacyRemaining) > 0 && feed.clearance(output, count) == 0;
        int locked = version == 1 ? legacyRemaining : run ? 1 : 0;
        int total = version == 1 && locked > 0 ? batch : locked;
        return new ProcessingStock(version, from, input == 0 ? null : feed, input, output, count,
                total, locked, run ? from + DURATION : Long.MAX_VALUE);
    }

    /** 取走成品后只在首次腾出整份空间时续做。部分取货不会重置正在运行的计时。 */
    ProcessingStock withdraw(int amount, long now) {
        if (!editableAt(now) || amount < 1 || amount > productCount) {
            throw new IllegalArgumentException("加工机取货数量或操作时间不符。");
        }
        int count = productCount - amount;
        var kept = count == 0 ? null : product;
        if (blocked()) {
            return schedule(now, inputCount, kept, count, remaining);
        }
        return new ProcessingStock(version, now, feed, inputCount, kept, count, batch, remaining, nextAt);
    }
}
