package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;

/**
 * 固定各机允许恢复的物流字段。业务读档只从这些已知类型解码，不执行存档指定的类名。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@Component
final class LogisticsRecords implements IWorkshopRecords {
    static final String PATTERNS = "craft_patterns";

    /** {@inheritDoc} */
    @Override
    public Set<NamespacedKey> machines() {
        return Set.of(SILO, COLLECTOR, HUB, TRANSPORTER);
    }

    /** 旧仓和旧转运器缺少补料设置时保留原样。只为栽培盆扩展物流关系，不接管它的实存。 */
    @Override
    public Map<String, Field<?>> fields(NamespacedKey type) {
        if (PlanterTier.isPlanter(type)) {
            return Map.of(NetworkRoutes.KEY, Field.setting(NetworkRoutes.Binding.class));
        }
        var removal = Field.setting(UUID.class);
        if (TRANSPORTER.equals(type)) {
            return Map.of("remove_confirmation", removal,
                    NetworkRoutes.SupplySetting.KEY, Field.setting(NetworkRoutes.SupplySetting.class));
        }
        if (COLLECTOR.equals(type)) {
            return Map.of("remove_confirmation", removal,
                    NetworkRoutes.KEY, Field.setting(NetworkRoutes.Collector.class),
                    NetworkRoutes.CollectionPermits.KEY, Field.setting(NetworkRoutes.CollectionPermits.class),
                    NetworkRoutes.Handover.KEY, Field.setting(NetworkRoutes.Handover.class));
        }
        if (SILO.equals(type)) {
            return Map.of("remove_confirmation", removal,
                    NetworkRoutes.KEY, Field.setting(NetworkRoutes.Membership.class),
                    NetworkRoutes.Reserve.KEY, Field.setting(NetworkRoutes.Reserve.class),
                    SiloStock.KEY, Field.inventory(SiloStock.class, null, stock -> stock.amount() == 0));
        }
        return HUB.equals(type) ? Map.of("remove_confirmation", removal,
                PATTERNS, Field.setting(HubPatterns.class),
                NetworkRoutes.KEY, Field.setting(NetworkRoutes.Hub.class)) : Map.of();
    }

    /** 仓前普通存取和中枢存取允许重新报价，只有仓前改品必须沿用确认时的修订。 */
    @Override
    public boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
        var args = request.arguments();
        if (args.size() != 10 || !args.getFirst().equals(source.toString())) {
            return false;
        }
        if ("silo.change_kind".equals(request.action())) {
            return entry.equals(source) && args.get(6).equals(Long.toString(revision));
        }
        return "0".equals(args.get(6)) && (entry.equals(source)
                || entry.toString().equals(args.get(1)) && !args.get(2).isBlank());
    }

    /** 玩家存取不推进轮转，取空留品，只有空仓改品允许替换原样品且仅收一件。 */
    @Override
    public boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                   WorkshopRequest request) {
        var original = before == null ? SiloStock.EMPTY : before;
        if (!SiloStock.KEY.equals(key) || !plan.endpoint().startsWith("player:")
                || !(original instanceof SiloStock stock) || !(after instanceof SiloStock next)
                || !Objects.equals(stock.last(), next.last())) {
            return false;
        }
        var args = request.arguments();
        if (args.size() != 10) {
            return false;
        }
        var slot = plan.slots().getFirst();
        boolean deposit = slot.beforeCount() > slot.afterCount();
        var sample = Objects.requireNonNull(deposit ? slot.before() : slot.after());
        boolean one = "true".equals(args.get(3));
        if (!one && !"false".equals(args.get(3)) || plan.amount() > (one ? 1 : sample.maxStackSize())
                || !args.get(4).equals(deposit ? Integer.toString(slot.index()) : "")
                || !args.get(5).equals(deposit ? Integer.toString(slot.beforeCount()) : "")
                || !args.get(7).equals(Integer.toString(sample.format())) || args.get(8).isBlank()
                || !args.get(9).equals(Integer.toString(sample.maxStackSize()))) {
            return false;
        }
        // 已定品的同品存取经实体域核对后沿用原仓编码；首次定品和改品才直接写入原选物编码。
        if (deposit) {
            if (next.amount() - stock.amount() != plan.amount() || !Objects.equals(next.sample(), slot.before())) {
                return false;
            }
            if ("silo.change_kind".equals(request.action())) {
                return one && stock.sample() != null && !stock.sample().equals(next.sample())
                        && stock.amount() == 0 && args.get(8).equals(sample.encoded());
            }
            return "silo.deposit".equals(request.action()) && (stock.sample() == null
                    ? args.get(8).equals(sample.encoded()) : stock.sample().equals(next.sample()));
        }
        return "silo.withdraw".equals(request.action()) && stock.amount() - next.amount() == plan.amount()
                && Objects.equals(stock.sample(), slot.after())
                && Objects.equals(stock.sample(), next.sample());
    }
}
