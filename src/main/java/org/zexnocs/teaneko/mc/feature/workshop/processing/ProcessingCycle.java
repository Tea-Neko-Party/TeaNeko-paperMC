package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;

import java.util.concurrent.CancellationException;

import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingProduct.restore;

/**
 * 按机型核验已封存的实物，在同主队列按已存截止逐份结算。旧库存只续已确认的批次。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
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
            if (state.product() == null || ProcessingProduct.matches(machine, state.product())) {
                return;
            }
        } catch (IllegalArgumentException invalid) {
            throw new InvalidStateException("加工机的持久样品已失效。", invalid);
        }
        throw new InvalidStateException("加工机出口存在该机型无法生产的物品。");
    }

    /** 重启或迟到唤醒时按原截止接续，料尽、旧批结束或无法再容纳整份即停止。 */
    @Override
    public ProcessingStock advanceTo(ProcessingStock state, long now) {
        while (state.nextAt() != Long.MAX_VALUE && state.nextAt() <= now) {
            var feed = state.feed();
            int count = state.productCount() + feed.recipe().amount;
            state = state.schedule(state.nextAt(), state.inputCount() - 1, feed.result(), count,
                    state.remaining() - 1);
        }
        return state;
    }

    /** 时钟回拨时取消本次成品报价，不能在原快照生效前扣取或重置加工时间。 */
    @Override
    public ProcessingStock takeProduct(ProcessingStock state, int amount, long now) {
        if (now < state.at()) {
            throw new CancellationException("加工机成品快照尚未生效，请重新核对交付。");
        }
        return state.withdraw(amount, now);
    }
}
