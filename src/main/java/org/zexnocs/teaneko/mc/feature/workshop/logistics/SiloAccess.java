package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Membership;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 仓前与中枢共用的玩家存取入口。所属实体域只借用实际储物槽，后台只传样品与数量。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class SiloAccess {
    private final IWorkshop workshop;
    private final FoliaExecutionService execution;

    SiloAccess(IWorkshop workshop, FoliaExecutionService execution) {
        this.workshop = workshop;
        this.execution = execution;
    }

    /**
     * 固定玩家选择的实仓及本次入网凭证。中枢页面不能把断开重连的仓视作同一次接入。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Access(MachineRef entry, MachineRef silo, Membership membership) {
        /** 原仓凭证与所选样品跟随首次确认，当前库存和试装数量不参与重提。 */
        private WorkshopRequest request(UUID opId, String action, @Nullable StackSample sample, boolean one,
                                        @Nullable Slot source, long changeRevision) {
            return WorkshopRequest.of(opId, action, silo.instanceId().toString(),
                    Objects.toString(membership.hub(), ""), Objects.toString(membership.ticket(), ""),
                    Boolean.toString(one), source == null ? "" : Integer.toString(source.index()),
                    source == null ? "" : Integer.toString(source.count()), Long.toString(changeRevision),
                    sample == null ? "" : Integer.toString(sample.format()), sample == null ? "" : sample.encoded(),
                    sample == null ? "" : Integer.toString(sample.maxStackSize()));
        }
    }

    /**
     * 背包按钮指向本次看到的具体槽位，协议中的菜单图标不是物品来源。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Slot(int index, StackSample sample, int count) {
    }

    /**
     * 仓品可能已变化，按当前品样和余位重报价。改品必须在原仓、原修订前实际交入一件。
     */
    CompletionStage<Transfer> deposit(Access access, FoliaOnlinePlayerRef actor, UUID opId, Slot slot, boolean one,
                                      boolean changeKind, long revision) {
        var entry = access.entry();
        var silo = access.silo();
        var request = access.request(opId, changeKind ? "silo.change_kind" : "silo.deposit",
                slot.sample(), one, slot, changeKind ? revision : 0);
        return workshop.submit(entry, actor, request, edit -> {
            if (!allowed(access) || changeKind && !entry.equals(silo)
                    || !edit.require(silo, changeKind ? revision : workshop.revision(silo), true)) {
                return completedFuture(0);
            }
            var stock = edit.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
            // 同品存入沿用原仓编码。实体域先核对选中物，再以原仓样品试装，异步核账无需反序列化实物。
            var sample = changeKind || stock.sample() == null ? slot.sample() : stock.sample();
            return execution.supplyForPlayer(actor, viewer -> {
                if (!workshop.authorized(viewer, entry)) {
                    return 0;
                }
                var actual = viewer.getInventory().getItem(slot.index());
                if (actual == null || actual.isEmpty() || actual.getAmount() != slot.count()
                        || !slot.sample().similar(StackSample.of(actual))) {
                    return 0;
                }
                return Math.min(one ? 1 : slot.count(), stock.room(slot.sample(), changeKind));
            }).thenCompose(max -> max == 0 ? completedFuture(0)
                            : edit.deposit(slot.index(), sample, slot.count(), max))
                    .thenApply(delivered -> {
                        if (delivered > 0) {
                            edit.write(silo, SiloStock.KEY, stock.received(sample, delivered, null));
                        }
                        return delivered;
                    });
        });
    }

    /** 按点击时的实存和背包空间交付，异品旧图标不能取走改品后的新货。 */
    CompletionStage<Transfer> withdraw(Access access, FoliaOnlinePlayerRef actor, UUID opId,
                                       @Nullable StackSample expected, boolean one) {
        var entry = access.entry();
        var silo = access.silo();
        var request = access.request(opId, "silo.withdraw", expected, one, null, 0);
        return workshop.submit(entry, actor, request, edit -> {
            if (expected == null || !allowed(access) || !edit.require(silo, workshop.revision(silo), true)) {
                return completedFuture(0);
            }
            var stock = edit.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
            var sample = stock.sample();
            if (sample == null || stock.amount() == 0) {
                return completedFuture(0);
            }
            int maximum = Math.min(stock.amount(), one ? 1 : sample.maxStackSize());
            return execution.supplyForPlayer(actor, viewer ->
                            workshop.authorized(viewer, entry) && expected.similar(sample))
                    .thenCompose(matches -> matches ? edit.withdraw(sample, maximum) : completedFuture(0))
                    .thenApply(delivered -> {
                        if (delivered > 0) {
                            edit.write(silo, SiloStock.KEY, stock.withdrawn(delivered));
                        }
                        return delivered;
                    });
        });
    }

    /** 请求仍需通过公共层的原连接、实物现场和权限检查。 */
    boolean allowed(Access access) {
        var entry = access.entry();
        var silo = access.silo();
        if (!silo.type().equals(SILO) || !workshop.online(silo) || workshop.pending(silo)
                || !silo.equals(workshop.find(silo.instanceId()))) {
            return false;
        }
        if (entry.equals(silo)) {
            return true;
        }
        return entry.type().equals(HUB) && NetworkRoutes.inRange(entry, silo, NetworkRoutes.NETWORK, NetworkRoutes.RISE)
                && entry.instanceId().equals(access.membership().hub())
                && access.membership().equals(workshop.read(silo, NetworkRoutes.KEY, Membership.class, Membership.NONE));
    }
}
