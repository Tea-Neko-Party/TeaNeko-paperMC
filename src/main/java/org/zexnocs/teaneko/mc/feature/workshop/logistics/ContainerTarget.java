package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.Material;
import org.bukkit.block.Block;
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
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopSites;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.ContainerSeal.Ref;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Cursor;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.NativeEndpoint;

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
@TeaNekoInitializer(dependsOn = {FoliaExecutionService.class, FoliaStorageService.class})
final class ContainerTarget implements ITeaNekoInitializer {
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final FoliaStorageService storage;
    private final IWorkshopSites sites;
    private final RegistrationSlot<ContainerEvents> events =
            new RegistrationSlot<>("工坊收货容器", ContainerEvents::close);

    ContainerTarget(FoliaExecutionService execution, ILogger logger, FoliaStorageService storage, IWorkshopSites sites) {
        this.execution = execution;
        this.logger = logger;
        this.storage = storage;
        this.sites = sites;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (!storage.available()) {
            throw new IllegalStateException("箱桶物流需要同版原生存储保护。");
        }
        events.register(() -> new ContainerEvents(execution, logger, sites, storage),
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
    CompletionStage<Result<Quote>> plan(MachineRef collector, Ref ref, Transfer.Offer offer, UUID opId) {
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
            var inventory = inventory(container);
            if (!inventory.getViewers().isEmpty()) {
                handler.denied(verified.position());
                return new Result<>(null, "container_denied");
            }
            var plan = ContainerEndpoint.pack(inventory, verified, offer.sample(), offer.available());
            if (!handler.prepare(collector, verified, request, plan, offer)) {
                return new Result<>(null, "revoked");
            }
            if (plan == null) {
                return new Result<>(null, "sink_full");
            }
            var previous = ContainerSeal.receipt(container);
            var next = ContainerSeal.next(previous, verified.instanceId(), opId, offer.ref());
            if (next == null) {
                throw new IllegalStateException("箱桶已有同号回执，必须先核对工坊原生证据。");
            }
            var bridge = storage.bridge();
            var pos = verified.position();
            var location = bridge.container(pos.worldId(), pos.x(), pos.y(), pos.z(),
                    verified.type() == Material.CHEST ? "minecraft:chest" : "minecraft:barrel",
                    ContainerSeal.ID.toString(), verified.instanceId().toString(), ContainerSeal.RECEIPT.toString());
            var endpoint = new ContainerEndpoint(bridge, location, execution, logger, events, handler,
                    collector, verified, plan, previous, next);
            return new Result<>(new Quote(plan, endpoint), null);
        });
    }

    /**
     * 试装的槽表和实物身份必须同时固定，避免跨区域返回后再去读取新箱的回执。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Quote(Transfer.Plan plan, IWorkshopEndpoint endpoint) {
    }

    /**
     * 只在目标箱桶所在的原 Region 回调中访问真实库存。重绑同一位置也不能继承旧交付资格。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class ContainerEndpoint extends NativeEndpoint<Block> {
        private final FoliaExecutionService execution;
        private final ILogger logger;
        private final RegistrationSlot<ContainerEvents> events;
        private final ContainerEvents handler;
        private final MachineRef collector;
        private final Ref ref;
        private final Transfer.Plan plan;
        private final StackSample sample;
        private final ContainerSeal.@Nullable Receipt previous;
        private final ContainerSeal.Receipt next;
        private volatile boolean partial;

        private ContainerEndpoint(IFoliaStorageBridge bridge, FoliaStorageRequest.Target location,
                                  FoliaExecutionService execution, ILogger logger, RegistrationSlot<ContainerEvents> events,
                                  ContainerEvents handler, MachineRef collector, Ref ref, Transfer.Plan plan,
                                  ContainerSeal.@Nullable Receipt previous, ContainerSeal.Receipt next) {
            super(bridge, next.operation(), plan, location, ContainerSeal.raw(previous), ContainerSeal.raw(next));
            this.execution = execution;
            this.logger = logger;
            this.events = events;
            this.handler = handler;
            this.collector = collector;
            this.ref = ref;
            this.plan = plan;
            this.sample = Objects.requireNonNull(plan.slots().getFirst().after());
            this.previous = previous;
            this.next = next;
        }

        /** {@inheritDoc} */
        @Override
        protected CompletionStage<Void> visit(Consumer<Block> callback) {
            return execution.runAtBlock(ref.position(), callback);
        }

        /** 复查只认这一次订阅和试装，不给失效目标补签。 */
        private @Nullable Container current(Block block) {
            if (events.current() != handler || handler.isUnloaded(ref.position())
                    || handler.pending(collector, ref, plan, false) == null) {
                return null;
            }
            handler.revokePending(ref.position(), block);
            var access = handler.access(block, ref);
            var box = access.value();
            if (box == null) {
                handler.checked(ref, access.reason());
                if ("container_denied".equals(access.reason())) {
                    handler.denied(ref.position());
                }
                return null;
            }
            if (!ref.instanceId().equals(ContainerSeal.identity(box))) {
                handler.checked(ref, "replaced");
                return null;
            }
            if (!inventory(box).getViewers().isEmpty()) {
                handler.denied(ref.position());
                return null;
            }
            return Objects.equals(previous, ContainerSeal.receipt(box)) ? box : null;
        }

        /** {@inheritDoc} */
        @Override
        protected boolean eligible(Block block) {
            var box = current(block);
            if (box == null) {
                return false;
            }
            if (!plan.equals(pack(inventory(box), ref, sample, plan.amount()))) {
                handler.changed(ref);
                return false;
            }
            return true;
        }

        /** {@inheritDoc} 领票、改槽、业务回执和必要的回滚均在同一个原生授权窗口内完成。 */
        @Override
        protected boolean mutate(Block block, Delivery.Permit permit) {
            var box = current(block);
            if (box == null) {
                return false;
            }
            var inventory = inventory(box);
            var changes = new FoliaInventoryChanges();
            for (var slot : plan.slots()) {
                var before = inventory.getItem(slot.index());
                changes.add(inventory, slot.index(), before == null ? null : before.clone(),
                        sample.item(slot.afterCount()));
            }
            var claim = handler.pending(collector, ref, plan, true);
            if (claim == null || events.current() != handler || !permit.claim()) {
                return false;
            }
            try {
                changes.commit(() -> {
                    if (!matches(inventory, plan, sample, true)) {
                        throw new IllegalStateException("箱桶改槽后读回的物品或数量不符。");
                    }
                    ContainerSeal.write(box, next);
                });
                partial = claim.partial();
                return true;
            } catch (RuntimeException failure) {
                try {
                    ContainerSeal.write(box, previous);
                    if (failure.getSuppressed().length == 0 && ref.instanceId().equals(ContainerSeal.identity(box))
                            && matches(inventory, plan, sample, false)) {
                        logger.error("工坊物流", "箱桶交付失败并已还原，操作号 " + next.operation(), failure);
                        return false;
                    }
                } catch (RuntimeException restoreFailure) {
                    if (failure != restoreFailure) {
                        failure.addSuppressed(restoreFailure);
                    }
                }
                throw new IllegalStateException("箱桶交付未能核实完整恢复，操作号 " + next.operation(), failure);
            }
        }

        /** {@inheritDoc} 终态后即使线路改向仍须在原位置退还保存票。 */
        @Override
        protected CompletionStage<Void> releaseHeld(IFoliaStorageBridge bridge, Delivery.Ticket ticket,
                                                    Transfer.Status status) {
            return owned(null, block -> bridge.release(ticket.target().unit(), ticket.token()).thenRun(() -> {
                if (partial && status == Transfer.Status.COMMITTED && events.current() == handler) {
                    handler.full(ref, sample);
                }
            }));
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
            var access = handler.access(block, expected);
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
            var id = handler.identity(position, container, expected == null);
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
