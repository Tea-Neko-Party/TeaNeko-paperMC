package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO_STACKS;

/**
 * 单品仓唯一的实存。首笔实收定品，取空留品，轮转顺序随同一笔库存变更保存。
 *
 * @param sample 已定物品的完整单件样品，空值表示从未定品
 * @param amount 可核实的总件数
 * @param last 最后一次实际交货的栽培盆
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
record SiloStock(@Nullable StackSample sample, int amount, NetworkRoutes.@Nullable Cursor last) {
    static final SiloStock EMPTY = new SiloStock(null, 0, null);
    static final String KEY = "silo_stock";

    /** @throws IllegalArgumentException 读到不可堆叠的品样或数量超界时拒绝覆盖原库存 */
    SiloStock {
        if (amount < 0 || (sample == null ? amount != 0 || last != null
                : sample.maxStackSize() < 2 || amount > Math.multiplyExact(SILO_STACKS, sample.maxStackSize()))) {
            throw new IllegalArgumentException("单品仓品样与实存不一致，须核对原记录。");
        }
    }

    /** @return 该品可存件数上限，未定品时不承诺容量 */
    int limit() {
        return sample == null ? 0 : SILO_STACKS * sample.maxStackSize();
    }

    /**
     * 在仓的方块域或操作者的实体域比对全部物品组件。
     * 改品只在空仓前确认，最多准备接收一件新实物。
     */
    int room(StackSample incoming, boolean changeKind) {
        if (incoming.maxStackSize() < 2) {
            return 0;
        }
        if (changeKind) {
            return amount == 0 && sample != null && !sample.similar(incoming) ? 1 : 0;
        }
        if (sample == null) {
            return SILO_STACKS * incoming.maxStackSize();
        }
        return sample.similar(incoming) ? limit() - amount : 0;
    }

    /** 仅在同笔操作已确定可收量后构造下一版，手存不改变盆的先后顺序。 */
    SiloStock received(StackSample incoming, int delivered, @Nullable MachineRef planter) {
        if (delivered <= 0) {
            throw new IllegalArgumentException("未实收的物品不能定品或推进轮转。");
        }
        return new SiloStock(amount == 0 ? incoming : sample, Math.addExact(amount, delivered),
                planter == null ? last : new NetworkRoutes.Cursor(planter.position(), planter.instanceId()));
    }

    /** 背包实收多少才扣多少，取空不会重置轮转位置。 */
    SiloStock withdrawn(int delivered) {
        if (delivered <= 0 || delivered > amount) {
            throw new IllegalArgumentException("实际取货数量与仓中实存不符。");
        }
        return new SiloStock(sample, amount - delivered, last);
    }
}
