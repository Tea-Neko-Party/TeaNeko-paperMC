package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryStock.Line.PIVOT;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;

/**
 * 烧制炉和仓储接口登记新机型，提取机追加独立字段。外部交付只认一格或一路实存的精确变化。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@Component
final class IndustryRecords implements IWorkshopRecords {
    static final Set<NamespacedKey> TYPES = Set.of(SMELTER, EXTRACTOR, STORAGE_INTERFACE);
    static final String FIELD = "industry";
    static final String START = "industry.start";
    static final String PUT = "industry.put";
    static final String RETURN = "industry.return";
    static final String TAKE = "industry.take";
    static final String HOPPER = "industry.hopper";
    static final String WEST = "industry.west";
    static final String EAST = "industry.east";

    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> machines() {
        return Set.of(SMELTER, STORAGE_INTERFACE);
    }

    /** {@inheritDoc} */
    @Override
    public Map<String, Field<?>> fields(NamespacedKey type) {
        return TYPES.contains(type)
                ? Map.of(FIELD, Field.inventory(IndustryStock.class, null, IndustryStock::clear)) : Map.of();
    }

    /** {@inheritDoc} */
    @Override
    public void validate(NamespacedKey type, String key, Object value) {
        if (!FIELD.equals(key) || !(value instanceof IndustryStock stock) || !type.equals(stock.line().machine)) {
            throw new IllegalStateException("专线库存与机型不符。");
        }
    }

    static IndustryStock read(IWorkshop workshop, MachineRef ref) {
        return workshop.read(ref, FIELD, IndustryStock.class, IndustryStock.initial(ref.type()));
    }

    /** 上斗的原件到端点试装时才确定，手投或手取则同时绑定原选品样。 */
    static WorkshopRequest transfer(UUID id, String action, long revision, int port, int slot, int count,
                                    int limit, @Nullable StackSample sample) {
        return WorkshopRequest.of(id, action, Long.toString(revision), Integer.toString(port),
                Integer.toString(slot), Integer.toString(count), Integer.toString(limit),
                sample == null ? "" : sample.encoded(), sample == null ? "" : Integer.toString(sample.maxStackSize()));
    }

    /** {@inheritDoc} */
    @Override
    public boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
        return entry.equals(source) && request.arguments().size() == 7
                && request.arguments().getFirst().equals(Long.toString(revision))
                && switch (request.action()) {
                    case PUT, RETURN, TAKE, HOPPER, WEST, EAST -> true;
                    default -> false;
                };
    }

    /** 按原编号核对实际端点与物品方向，离线时不还原服务端物品。 */
    @Override
    public boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                   WorkshopRequest request) {
        if (!FIELD.equals(key) || !(after instanceof IndustryStock next) || request.arguments().size() != 7) {
            return false;
        }
        var current = before == null ? IndustryStock.initial(next.line().machine) : (IndustryStock) before;
        var args = request.arguments();
        var action = request.action();
        int port = Integer.parseInt(args.get(1));
        int limit = Integer.parseInt(args.get(4));
        var slot = plan.slots().getFirst();
        int amount = plan.amount();
        boolean deposit = action.equals(PUT) || action.equals(HOPPER);
        var sample = deposit ? slot.before() : slot.after();
        if (sample == null || deposit != (slot.beforeCount() > slot.afterCount())
                || amount > limit || port < 0 || port >= (TAKE.equals(action) ? current.line().out : current.line().in)) {
            return false;
        }
        boolean hand = PUT.equals(action) || RETURN.equals(action) || TAKE.equals(action);
        boolean selected = PUT.equals(action);
        if (!request.equals(transfer(request.opId(), action, Long.parseLong(args.getFirst()), port,
                selected ? slot.index() : -1, selected ? slot.beforeCount() : 0, limit,
                HOPPER.equals(action) ? null : sample))) {
            return false;
        }
        if (hand) {
            if (!plan.endpoint().startsWith("player:") || selected && amount != limit
                    || current.line() == PIVOT && (current.batch() != null || !selected && current.remaining() > 0)) {
                return false;
            }
        } else {
            var seals = current.seals();
            if (current.line() != PIVOT || seals == null || amount != 1 || limit != 1) {
                return false;
            }
            if (!HOPPER.equals(action)) {
                boolean left = WEST.equals(action);
                var route = left ? current.west() : current.east();
                return (left || EAST.equals(action)) && port == 0 && !route.isEmpty()
                        && plan.endpoint().equals("container:" + (left ? seals.west() : seals.east()))
                        && sample.equals(route.getFirst()) && next.equals(current.dispatch(left));
            }
            if (!plan.endpoint().equals("container:" + seals.hopper()) || current.remaining() < 1
                    || current.batch() != null || current.inputs().containsKey(port)) {
                return false;
            }
        }
        boolean output = TAKE.equals(action);
        var pile = (output ? current.outputs() : current.inputs()).get(port);
        if (pile != null && !sample.equals(pile.sample())) {
            return false;
        }
        int stored = pile == null ? 0 : pile.count();
        if (deposit ? amount > sample.maxStackSize() - stored : amount > stored) {
            return false;
        }
        return next.equals(current.move(output, port, sample, deposit ? amount : -amount));
    }
}
