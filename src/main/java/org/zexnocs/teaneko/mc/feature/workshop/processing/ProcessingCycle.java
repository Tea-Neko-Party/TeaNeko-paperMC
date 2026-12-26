package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.DURATION;

/**
 * 按机型核验已封存的实物，在同主队列按原批次截止点推进。未安排的余料不自动开工。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
record ProcessingCycle(NamespacedKey machine, IFoliaItemRegistry items)
        implements IWorkshopProduction<ProcessingStock> {
    /** {@inheritDoc} */
    @Override
    public String field() {
        return ProcessingRecords.FIELD;
    }

    /** {@inheritDoc} */
    @Override
    public Class<ProcessingStock> type() {
        return ProcessingStock.class;
    }

    /** 只在机器所属区域还原样品。出口可能属于上一批，须单独核对。 */
    @Override
    public void validateLoad(ProcessingStock state) {
        try {
            var feed = state.feed();
            if (feed != null && (ProcessingRecipe.identify(machine, restore(feed.sample()), items) != feed.recipe()
                    || !restore(feed.result()).isSimilar(ItemStack.of(feed.recipe().output)))) {
                throw new IllegalArgumentException("加工机原料、配方或预期产物不符。");
            }
            if (state.product() == null) {
                return;
            }
            var product = restore(state.product());
            for (var recipe : ProcessingRecipe.values()) {
                if (recipe.machine.equals(machine) && product.isSimilar(ItemStack.of(recipe.output))) {
                    return;
                }
            }
        } catch (IllegalArgumentException invalid) {
            throw new InvalidStateException("加工机的持久样品已失效。", invalid);
        }
        throw new InvalidStateException("加工机出口存在该机型无法生产的物品。");
    }

    /** 样品解码失败只隔离本机，物品注册表等基础设施异常仍向上传播。 */
    private static ItemStack restore(StackSample sample) {
        try {
            return sample.item(1);
        } catch (IllegalStateException invalid) {
            throw new IllegalArgumentException("加工机物品堆叠上限或原始数据不符。", invalid);
        }
    }

    /** 迟到唤醒最多结算本批，逐份保留原截止时刻；遇满仓立即停时。 */
    @Override
    public ProcessingStock advanceTo(ProcessingStock state, long now) {
        while (state.nextAt() != Long.MAX_VALUE && state.nextAt() <= now) {
            var feed = state.feed();
            var result = feed.result();
            int count = state.productCount() + feed.recipe().amount;
            int input = state.inputCount() - 1;
            int left = state.remaining() - 1;
            long due = left > 0 && feed.fits(result, count) ? state.nextAt() + DURATION : Long.MAX_VALUE;
            state = new ProcessingStock(state.version(), state.nextAt(), input == 0 ? null : feed, input,
                    result, count, left == 0 ? 0 : state.batch(), left, due);
        }
        return state;
    }

    /** {@inheritDoc} */
    @Override
    public ProcessingStock takeProduct(ProcessingStock state, int amount, long now) {
        return state.withdraw(amount, now);
    }
}
