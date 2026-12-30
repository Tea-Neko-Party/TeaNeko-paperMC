package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * 即时回收与另行领货的持久凭据。离线核账使用确认时由服务端核验的原槽样品和计分依据，
 * 不调用物品解码器，不依赖当前语言或在线注册表。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
@Component
final class RecyclerRecords implements IWorkshopRecords {
    static final NamespacedKey MACHINE = new NamespacedKey("teaneko", "recycler");
    static final NamespacedKey AMBER = new NamespacedKey("teaneko", "bud_amber");
    static final String FIELD = "recycler";
    static final String PUT = "recycler.put";
    static final String TAKE = "recycler.take";
    static final String DISCARD = "recycler.discard";

    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> machines() {
        return Set.of(MACHINE);
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, Field<?>> fields(NamespacedKey type) {
        return MACHINE.equals(type) ? Map.of(FIELD, Field.inventory(RecyclerStock.class,
                RecyclerStock::empty, RecyclerStock::removable)) : Map.of();
    }

    /** 确认封存的是原始数据，不能由界面传入单价或预计产量。 */
    static WorkshopRequest put(UUID id, long revision, int slot, int count, int amount,
                               StackSample input, RecyclerValue value, StackSample amber) {
        return WorkshopRequest.of(id, PUT, Long.toString(revision), Integer.toString(RecyclerStock.VERSION),
                Integer.toString(slot), Integer.toString(count), Integer.toString(amount),
                input.encoded(), Integer.toString(input.maxStackSize()), Integer.toString(value.tier()),
                Integer.toString(value.growth()), Integer.toString(value.yield()), Integer.toString(value.resistance()),
                amber.encoded(), Integer.toString(amber.maxStackSize()));
    }

    /** 领取可部分成交，原请求固定选定的上限。 */
    static WorkshopRequest take(UUID id, long revision, StackSample amber, int max) {
        return WorkshopRequest.of(id, TAKE, Long.toString(revision), Integer.toString(RecyclerStock.VERSION),
                amber.encoded(), Integer.toString(amber.maxStackSize()), Integer.toString(max));
    }

    /** 只允许本机入口操作本机实存，弃余不能附带玩家交付。 */
    @Override
    public boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
        var args = request.arguments();
        return entry.equals(source) && (PUT.equals(request.action()) && args.size() == 13
                || TAKE.equals(request.action()) && args.size() == 5)
                && args.getFirst().equals(Long.toString(revision))
                && args.get(1).equals(Integer.toString(RecyclerStock.VERSION));
    }

    /** 根据已验证的玩家槽位变化重建请求，并按本机前像重算完整后像。 */
    @Override
    public boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                   WorkshopRequest request) {
        if (!FIELD.equals(key) || !(before instanceof RecyclerStock stock) || !(after instanceof RecyclerStock next)
                || !plan.endpoint().startsWith("player:")) {
            return false;
        }
        var slot = plan.slots().getFirst();
        var args = request.arguments();
        int amount = plan.amount();
        try {
            if (PUT.equals(request.action()) && args.size() == 13 && slot.beforeCount() > slot.afterCount()) {
                var value = new RecyclerValue(Integer.parseInt(args.get(7)), Integer.parseInt(args.get(8)),
                        Integer.parseInt(args.get(9)), Integer.parseInt(args.get(10)));
                // 原协议已核单格实扣。保留旧单件与整叠，只为产物放行恰好凑到下一枚的中间数。
                if (amount != 1 && amount != slot.beforeCount() && amount != stock.amountToNext(value)) {
                    return false;
                }
                var amber = new StackSample(1, args.get(11), Integer.parseInt(args.get(12)));
                var expected = put(request.opId(), Long.parseLong(args.getFirst()), slot.index(),
                        slot.beforeCount(), amount, slot.before(), value, amber);
                return expected.equals(request) && next.equals(stock.recycle(value, amount, amber));
            }
            if (TAKE.equals(request.action()) && args.size() == 5 && slot.afterCount() > slot.beforeCount()
                    && slot.after().equals(stock.product())) {
                int max = Integer.parseInt(args.get(4));
                var expected = take(request.opId(), Long.parseLong(args.getFirst()), slot.after(), max);
                return (max == 1 || max == stock.productCount()) && amount <= max
                        && expected.equals(request) && next.equals(stock.withdraw(amount));
            }
            return false;
        } catch (IllegalArgumentException invalid) {
            // 持久凭据中损坏的数值或不合法的样品不能通过改槽授权。
            return false;
        }
    }
}
