package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.block.Container;
import org.bukkit.inventory.Inventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.ContainerSeal.Ref;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Cursor;

import java.util.ArrayList;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiFunction;
import java.util.function.Consumer;

import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.ContainerSeal.inventory;

/**
 * 只在箭头所指的目标区域借用原版单箱或木桶。物流负责核对所属人、机器和路由，
 * 此处复查现场身份、访问条件及实际库存；跨域只传递封签、槽位计划和执行结果。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@TeaNekoInitializer(dependsOn = FoliaExecutionService.class)
final class ContainerTarget implements ITeaNekoInitializer {
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final RegistrationSlot<ContainerEvents> events =
            new RegistrationSlot<>("工坊收货容器", ContainerEvents::close);

    ContainerTarget(FoliaExecutionService execution, ILogger logger) {
        this.execution = execution;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        events.register(() -> new ContainerEvents(execution, logger),
                handler -> plugin.getServer().getPluginManager().registerEvents(handler, plugin));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        events.close();
    }

    /** 同一收集器的重复通知替换订阅；不同收集器可以共用实际端点。 */
    void watch(MachineRef collector, Ref ref, Consumer<Ref> wake) {
        events.requireReady().watch(collector, ref, wake);
    }

    /**
     * 临时观察面板中的一个位置，不绑定收集器，不首次触发，也不授予投递权。
     *
     * @param position 当前页面列出的箱桶候选位置
     * @param changed 仅通知重新取值，视图刷新仍需核对当前页面和会话
     * @return 换页或关闭时可重复释放的独立观察句柄
     */
    AutoCloseable observe(FoliaBlockPosition position, Runnable changed) {
        return events.requireReady().observe(position, changed);
    }

    /** 卸载、拆除或改向时只撤销该收集器的订阅。 */
    void unwatch(MachineRef collector) {
        var handler = events.current();
        if (handler != null) {
            handler.unwatch(collector);
        }
    }

    /** 上次核对结果只决定候选和提示，不代替实际授权。 */
    @Nullable String problem(Ref ref) {
        var handler = events.current();
        return handler == null ? "unloaded" : handler.problem(ref);
    }

    /** 预览只辨认实物，不授予机器投递权。新封签可识别预览到确认之间的同材质替换。 */
    CompletionStage<Result<Ref>> preview(MachineRef collector, FoliaBlockPosition position) {
        return visit(collector, position, null, (container, ref) -> new Result<>(ref, null));
    }

    /** 预览确认和菜单查询都不允许自动补签。 */
    CompletionStage<Result<Ref>> confirm(MachineRef collector, Ref ref) {
        return visit(collector, ref.position(), ref, (container, verified) -> new Result<>(verified, null));
    }

    /** 同一实物只有一处轮转记录，首次送货返回空游标。 */
    CompletionStage<Result<Optional<Cursor>>> cursor(Ref ref) {
        return visit(null, ref.position(), ref, (container, verified) -> {
            var receipt = ContainerSeal.receipt(container);
            if (receipt == null || !verified.instanceId().equals(receipt.target())) {
                return new Result<>(Optional.empty(), null);
            }
            var source = new FoliaBlockPosition(verified.position().worldId(), receipt.x(), receipt.y(), receipt.z());
            return new Result<>(Optional.of(new Cursor(source, receipt.planter())), null);
        });
    }

    /** 从生产侧的产品报价试装；只在确实没有足够位置时登记该品的腾位通知。 */
    CompletionStage<Result<Transfer.Plan>> plan(MachineRef collector, Ref ref, Transfer.Offer offer) {
        if (!offer.ref().ownerId().equals(collector.ownerId())
                || !offer.ref().position().worldId().equals(ref.position().worldId())) {
            return CompletableFuture.completedFuture(new Result<>(null, "denied"));
        }
        var handler = events.current();
        if (handler == null) {
            return CompletableFuture.completedFuture(new Result<>(null, "unloaded"));
        }
        var request = handler.request(collector, ref);
        if (request == null) {
            var reason = handler.isUnloaded(ref.position()) ? "unloaded" : "revoked";
            return CompletableFuture.completedFuture(new Result<>(null, reason));
        }
        return visit(collector, ref.position(), ref, (container, verified) -> {
            var plan = pack(inventory(container), verified, offer.sample(), offer.available());
            if (!handler.prepare(collector, verified, request, plan, offer)) {
                return new Result<>(null, "revoked");
            }
            return plan == null ? new Result<>(null, "sink_full") : new Result<>(plan, null);
        });
    }

    /**
     * 外部执行许可由工坊账务层按操作号认领一次。进入目标区域后再看是否仍是原订阅和同一轮加载，
     * 在所有改槽前提一致时同步提交。执行中断无法确认结果时不允许按拒绝处理。
     */
    CompletionStage<Transfer.Status> apply(MachineRef collector, Ref ref, Transfer.Plan plan,
                                           UUID opId, MachineRef planter) {
        var handler = events.current();
        if (handler == null || !planter.ownerId().equals(collector.ownerId())
                || !planter.position().worldId().equals(ref.position().worldId())) {
            return CompletableFuture.completedFuture(REJECTED);
        }
        return visit(collector, ref.position(), ref, (container, verified) -> {
            var previous = ContainerSeal.receipt(container);
            var next = ContainerSeal.next(previous, verified.instanceId(), opId, planter);
            if (next == null) {
                return new Result<>(UNCERTAIN, null);
            }
            var inventory = inventory(container);
            var sample = plan.slots().getFirst().after();
            if (sample == null || !plan.equals(pack(inventory, verified, sample, plan.amount()))) {
                handler.changed(verified);
                return new Result<>(REJECTED, null);
            }
            var changes = new FoliaInventoryChanges();
            for (var slot : plan.slots()) {
                var before = inventory.getItem(slot.index());
                changes.add(inventory, slot.index(), before == null ? null : before.clone(),
                        sample.item(slot.afterCount()));
            }
            var claim = handler.claim(collector, ref, plan);
            if (events.current() != handler || claim == null) {
                return new Result<>(REJECTED, null);
            }
            try {
                changes.commit(() -> {
                    if (!matches(inventory, plan, sample, true)) {
                        throw new IllegalStateException("箱桶改槽后读回的物品或数量不符。");
                    }
                    ContainerSeal.write(container, next);
                });
            } catch (RuntimeException failure) {
                var status = UNCERTAIN;
                try {
                    if (!Objects.equals(previous, ContainerSeal.receipt(container))) {
                        ContainerSeal.write(container, previous);
                    }
                    if (failure.getSuppressed().length == 0 && matches(inventory, plan, sample, false)) {
                        status = REJECTED;
                    }
                } catch (RuntimeException restoreFailure) {
                    if (failure != restoreFailure) {
                        failure.addSuppressed(restoreFailure);
                    }
                }
                logger.error("工坊物流", "箱桶交付失败，操作号 " + opId + "，结果 " + status, failure);
                return new Result<>(status, null);
            }
            if (claim.partial()) {
                handler.full(verified, sample);
            }
            return new Result<>(COMMITTED, null);
        }).thenApply(result -> {
            if (result.value() != null) {
                return result.value();
            }
            return "unsettled".equals(result.reason()) ? UNCERTAIN : REJECTED;
        });
    }

    /** 目标必须同高、同世界且共面相邻。调度取消只在尚未进入现场时能确定未写。 */
    private <T> CompletionStage<Result<T>> visit(@Nullable MachineRef collector, FoliaBlockPosition position,
                                                 @Nullable Ref expected, BiFunction<Container, Ref, Result<T>> action) {
        if (collector != null) {
            var from = collector.position();
            if (!from.worldId().equals(position.worldId()) || from.y() != position.y()
                    || Math.abs((long) from.x() - position.x()) + Math.abs((long) from.z() - position.z()) != 1) {
                return CompletableFuture.completedFuture(new Result<>(null, "no_container"));
            }
        }
        var handler = events.current();
        if (handler == null) {
            return CompletableFuture.completedFuture(new Result<>(null, "unloaded"));
        }
        var checkpoint = expected == null ? null : handler.checkpoint(expected);
        var result = new AtomicReference<Result<T>>();
        return execution.runAtBlock(position, block -> {
            // 取消先到时拒绝迟到的回调。若已认领，关闭期间只能交回实测结果或留待核账。
            if (!result.compareAndSet(null, new Result<>(null, "unsettled"))) {
                return;
            }
            if (events.current() != handler || handler.isUnloaded(position)) {
                result.set(new Result<>(null, "unloaded"));
                return;
            }
            handler.revokePending(position, block);
            var access = ContainerSeal.access(block, expected);
            var container = access.value();
            if (container == null) {
                if (expected != null) {
                    handler.checked(expected, access.reason());
                    if ("container_denied".equals(access.reason())) {
                        handler.denied(position);
                    }
                }
                result.set(new Result<>(null, access.reason()));
                return;
            }
            var id = ContainerSeal.identity(container, expected == null);
            if (id == null || expected != null && !expected.instanceId().equals(id)) {
                if (expected != null) {
                    handler.checked(expected, "replaced");
                }
                result.set(new Result<>(null, "replaced"));
                return;
            }
            if (expected != null) {
                handler.checked(expected, null);
            }
            result.set(action.apply(container, new Ref(position, block.getType(), id)));
        }).handle((ignored, failure) -> {
            if (failure == null) {
                return result.get();
            }
            if (TaskFuture.unwrapException(failure) instanceof CancellationException) {
                if (result.compareAndSet(null, new Result<>(null, "unloaded"))
                        && expected != null && checkpoint != null && events.current() == handler) {
                    handler.unavailable(expected, checkpoint);
                }
                return result.get();
            }
            throw new CompletionException(failure);
        });
    }

    /** 仅保存会改变的槽。先补堆后填空，旧堆通过了完整同品判定，可使用报价样品记录前后像。 */
    private static Transfer.@Nullable Plan pack(Inventory inventory, Ref ref, StackSample sample, int maximum) {
        var before = inventory.getStorageContents();
        var after = before.clone();
        int count = FoliaInventoryPacking.fitBatches(after, sample.item(1), inventory.getMaxStackSize(), 1, maximum);
        if (count == 0) {
            return null;
        }
        var slots = new ArrayList<Transfer.Slot>();
        for (int slot = 0; slot < before.length; slot++) {
            if (before[slot] != after[slot]) {
                int original = before[slot] == null || before[slot].isEmpty() ? 0 : before[slot].getAmount();
                slots.add(new Transfer.Slot(slot, original == 0 ? null : sample, original,
                        sample, after[slot].getAmount()));
            }
        }
        return new Transfer.Plan("container:" + ref.instanceId(), slots, count);
    }

    /** 部分写入或回滚都以逐槽复读为准，不按总量或稍后的剩余量反推。 */
    private static boolean matches(Inventory inventory, Transfer.Plan plan, StackSample sample, boolean after) {
        var product = sample.item(1);
        for (var slot : plan.slots()) {
            var actual = inventory.getItem(slot.index());
            int count = after ? slot.afterCount() : slot.beforeCount();
            if (actual == null || actual.isEmpty()) {
                if (count != 0) {
                    return false;
                }
            } else if (actual.getAmount() != count || !actual.isSimilar(product)) {
                return false;
            }
        }
        return true;
    }

    /**
     * 核验成功返回现场值，失败只返回物流文案原因键。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Result<T>(@Nullable T value, @Nullable String reason) {
    }
}
