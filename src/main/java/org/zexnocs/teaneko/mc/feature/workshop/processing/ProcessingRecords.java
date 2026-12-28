package org.zexnocs.teaneko.mc.feature.workshop.processing;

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

import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.EMPTY;

/**
 * 持久原料、在制批次和出口共用一个库存字段。在线预留与离线恢复均以玩家选中的槽位、样品及修订核账。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
 */
@Component
final class ProcessingRecords implements IWorkshopRecords {
    static final String FIELD = "processing";
    static final String PUT = "processing.put";
    static final String PUT_AUTO = "processing.put_auto";
    static final String RETURN = "processing.return";
    static final String TAKE = "processing.take";

    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> machines() {
        return ProcessingProduct.MACHINES;
    }

    /** 未投料的旧机和新机都允许没有库存字段，首次成交才创建。 */
    @Override
    public Map<String, Field<?>> fields(NamespacedKey type) {
        return machines().contains(type)
                ? Map.of(FIELD, Field.inventory(ProcessingStock.class, null, ProcessingStock::removable)) : Map.of();
    }

    /** 首次投料同时封存玩家域核验的配方与单件成品样品，离线核账不还原 Bukkit 物品。 */
    static WorkshopRequest transfer(UUID id, String action, String revision, String click, int slot, int count,
                                    StackSample sample, ProcessingStock.@Nullable Feed feed) {
        return WorkshopRequest.of(id, action, revision, click, Integer.toString(slot),
                Integer.toString(count), sample.encoded(), Integer.toString(sample.maxStackSize()),
                feed == null ? "" : feed.recipe().name(), feed == null ? "" : feed.result().encoded(),
                feed == null ? "" : Integer.toString(feed.result().maxStackSize()));
    }

    /** 取回余料和提取成品均按原按键设上限，允许背包只装下部分。 */
    static int withdrawalLimit(ProcessingStock stock, String action, boolean single) {
        int available = switch (action) {
            case RETURN -> stock.available();
            case TAKE -> stock.productCount();
            default -> 0;
        };
        return single ? Math.min(available, 1) : available;
    }

    /** 只允许本人在当前机器直接交付，禁止替其他机器或自动路线扣货。 */
    @Override
    public boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
        return entry.equals(source) && request.arguments().size() == 9
                && request.arguments().getFirst().equals(Long.toString(revision))
                && (PUT.equals(request.action()) || PUT_AUTO.equals(request.action())
                || RETURN.equals(request.action()) || TAKE.equals(request.action()));
    }

    /** 外部计划已逐槽校验，独立复算整份机器后像，禁止在交付同时偷换批次或跨越生产结算点。 */
    @Override
    public boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                   WorkshopRequest request) {
        if (!FIELD.equals(key) || !(after instanceof ProcessingStock next) || !plan.endpoint().startsWith("player:")
                || request.arguments().size() != 9) {
            return false;
        }
        var current = before == null ? EMPTY : (ProcessingStock) before;
        var slot = plan.slots().getFirst();
        boolean deposit = slot.beforeCount() > slot.afterCount();
        var sample = deposit ? slot.before() : slot.after();
        String click = request.arguments().get(1);
        boolean single = "RIGHT".equals(click);
        int amount = plan.amount();
        boolean legacy = PUT.equals(request.action());
        if (!current.editableAt(next.at()) || deposit != (legacy || PUT_AUTO.equals(request.action()))
                || !single && !"LEFT".equals(click)) {
            return false;
        }
        var feed = deposit ? next.feed() : current.feed();
        var confirmed = transfer(request.opId(), request.action(), request.arguments().getFirst(), click,
                deposit ? slot.index() : -1, deposit ? slot.beforeCount() : 0, sample, deposit ? feed : null);
        if (!confirmed.equals(request)) {
            return false;
        }
        if (deposit) {
            if (feed == null || !sample.equals(feed.sample())) {
                return false;
            }
            if (legacy) {
                // 旧版只存料，允许向旧批追加，且不以出口余位限制报价。
                int space = sample.maxStackSize() - current.inputCount();
                return current.version() == 1 && (current.feed() == null || feed.equals(current.feed()))
                        && amount == Math.min(single ? 1 : slot.beforeCount(), space)
                        && next.equals(current.changeInput(feed, amount, next.at()));
            }
            return amount == current.depositAmount(feed, slot.beforeCount(), single)
                    && next.equals(current.accept(feed, amount, next.at()));
        }
        if (amount > withdrawalLimit(current, request.action(), single)) {
            return false;
        }
        if (TAKE.equals(request.action())) {
            return sample.equals(current.product()) && next.equals(current.withdraw(amount, next.at()));
        }
        return feed != null && sample.equals(feed.sample())
                && next.equals(current.changeInput(feed, -amount, next.at()));
    }
}
