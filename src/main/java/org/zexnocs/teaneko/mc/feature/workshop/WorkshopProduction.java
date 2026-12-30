package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction.IState;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;

/**
 * 在线生产规则按机型绑定到已核对的库存字段。离线核账只需要字段声明，不加载生产服务。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Component
final class WorkshopProduction {
    private final Map<NamespacedKey, Function<MachineRecord, @Nullable Snapshot<?>>> sources;

    WorkshopProduction(WorkshopStore store, List<IWorkshopProduction<?>> rules) {
        var entries = new HashMap<NamespacedKey, Function<MachineRecord, @Nullable Snapshot<?>>>();
        for (var rule : rules) {
            for (var machine : rule.machines()) {
                if (entries.putIfAbsent(machine, bind(store.codec(), machine, rule)) != null) {
                    throw new IllegalStateException("工坊机型重复声明生产规则：" + machine);
                }
            }
        }
        sources = Map.copyOf(entries);
    }

    /** 保留规则的具体类型。可选字段在首次写入前没有生产快照，也不参与报价或到期结算。 */
    private static <T extends IState> Function<MachineRecord, @Nullable Snapshot<?>> bind(
            WorkshopCodec codec, NamespacedKey machine, IWorkshopProduction<T> rule) {
        var field = rule.field();
        var type = Objects.requireNonNull(rule.type(), "工坊生产规则缺少库存类型。");
        if (codec.inventoryType(machine, field) != type) {
            throw new IllegalStateException("工坊生产规则与库存声明不符：" + machine + "/" + field);
        }
        return row -> {
            var state = type.cast(row.fields().get(field));
            return state == null ? null : new Snapshot<>(field, state, rule);
        };
    }

    @Nullable Snapshot<?> snapshot(MachineRecord row) {
        var source = sources.get(row.ref().type());
        return source == null ? null : source.apply(row);
    }

    /** 未到期和无变化的快照均不产生新修订。 */
    @Nullable Snapshot<?> advance(MachineRecord row, long now) {
        var current = snapshot(row);
        return current == null || now < current.state().nextAt() ? null : current.advanceTo(now);
    }

    /**
     * 生产规则与其确切类型的快照。报价只能使用目录中实际的机器身份、修订和产品。
     *
     * @param <T> 声明的库存类型
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Snapshot<T extends IState>(String field, T state, IWorkshopProduction<T> rule) {
        /**
         * 仅在机器所属 Region 放行前调用，异步报价和结算不还原物品。
         *
         * @throws IWorkshopProduction.InvalidStateException 本机的库存与已登记身份不符
         */
        void validateLoad() {
            rule.validateLoad(state);
        }

        Transfer.@Nullable Offer offer(MachineRecord row) {
            var product = state.product();
            return product == null ? null
                    : new Transfer.Offer(row.ref(), row.revision(), product, state.productCount());
        }

        private @Nullable Snapshot<T> advanceTo(long now) {
            var next = Objects.requireNonNull(rule.advanceTo(state, now), "工坊生产结算缺少新快照。");
            return state.equals(next) ? null : new Snapshot<>(field, next, rule);
        }

        /** 内部转移同样必须实扣，不能让错误的生产规则凭空增加目的库存。 */
        T take(int amount, long now) {
            var next = rule.takeProduct(state, amount, now);
            int remaining = state.productCount() - amount;
            if (next.productCount() != remaining
                    || !Objects.equals(next.product(), remaining == 0 ? null : state.product())) {
                throw new IllegalStateException("工坊生产规则未按报价精确扣减产品：" + rule.machine());
            }
            return next;
        }
    }
}
