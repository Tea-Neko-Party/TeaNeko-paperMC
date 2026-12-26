package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;

import java.io.IOException;

/**
 * 在区域装载阶段核实芽珀原件。即时回收没有计时任务，领取始终使用库存中的原样品。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@Component
record RecyclerCycle(IFoliaItemRegistry items) implements IWorkshopProduction<RecyclerStock> {
    /** {@inheritDoc} */
    @Override
    public NamespacedKey machine() {
        return RecyclerRecords.MACHINE;
    }

    /** {@inheritDoc} */
    @Override
    public String field() {
        return RecyclerRecords.FIELD;
    }

    /** {@inheritDoc} */
    @Override
    public Class<RecyclerStock> type() {
        return RecyclerStock.class;
    }

    /** 样品失效只隔离当前机器。注册服务故障仍交给上层处理。 */
    @Override
    public void validateLoad(RecyclerStock state) {
        var sample = state.product();
        if (sample == null) {
            return;
        }
        ItemStack item;
        try {
            item = sample.item(1);
        } catch (IllegalStateException | IllegalArgumentException invalid) {
            throw new InvalidStateException("回收机封存的芽珀样品无法还原。", invalid);
        } catch (RuntimeException failure) {
            if (failure.getClass() == RuntimeException.class && failure.getCause() instanceof IOException) {
                throw new InvalidStateException("回收机样品压缩数据损坏。", failure);
            }
            throw failure;
        }
        try {
            if (items.keyOf(item).filter(RecyclerRecords.AMBER::equals).isPresent()) {
                return;
            }
        } catch (IllegalArgumentException invalid) {
            throw new InvalidStateException("回收机芽珀物品身份无效。", invalid);
        }
        throw new InvalidStateException("回收机内含有非芽珀物品。");
    }

    /** {@inheritDoc} */
    @Override
    public RecyclerStock advanceTo(RecyclerStock state, long now) {
        return state;
    }

    /** {@inheritDoc} */
    @Override
    public RecyclerStock takeProduct(RecyclerStock state, int amount, long now) {
        return state.withdraw(amount);
    }
}
