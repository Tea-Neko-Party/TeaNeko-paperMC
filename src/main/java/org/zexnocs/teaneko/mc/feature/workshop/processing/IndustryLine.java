package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.Levelled;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSupply;
import org.zexnocs.teaneko.mc.feature.workshop.api.IBowPorts;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.IndustryStock.Line.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;

/**
 * 在机器所在区域响应装载、投取、到期和环境变化。田间预留及原号结案都在工坊同主队列之外。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = FoliaBlockService.class)
final class IndustryLine implements ITeaNekoInitializer, Listener {
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("工业专线", HandlerList::unregisterAll);
    private final ConcurrentHashMap<UUID, Boolean> running = new ConcurrentHashMap<>();
    final FoliaChangeListeners<UUID> changes = new FoliaChangeListeners<>();
    private final IWorkshop workshop;
    private final FoliaExecutionService execution;
    private final FoliaBlockService blocks;
    private final ElementSupply supply;
    private final IBowPorts ports;
    private final ILogger logger;

    IndustryLine(IWorkshop workshop, FoliaExecutionService execution, FoliaBlockService blocks,
                 ElementSupply supply, IBowPorts ports, ILogger logger) {
        this.workshop = workshop;
        this.execution = execution;
        this.blocks = blocks;
        this.supply = supply;
        this.ports = ports;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        listener.close();
        changes.close();
    }

    /** @param event 手桶放水后重新读取实际水位 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void emptied(PlayerBucketEmptyEvent event) {
        waterChanged(event.getBlock(), BlockFace.SELF);
    }

    /** @param event 取水只影响未接单的下一炉 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void filled(PlayerBucketFillEvent event) {
        waterChanged(event.getBlock(), BlockFace.SELF);
    }

    /** @param event 发射器前方一格是被收放的水，不提前访问邻区 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void dispensed(BlockDispenseEvent event) {
        var item = event.getItem().getType();
        if ((item == Material.WATER_BUCKET || item == Material.BUCKET)
                && event.getBlock().getBlockData() instanceof Directional model) {
            waterChanged(event.getBlock(), model.getFacing());
        }
    }

    /** @param event 相邻水源生成新的静水 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void formed(BlockFormEvent event) {
        if (event.getNewState().getType() == Material.WATER) {
            waterChanged(event.getBlock(), BlockFace.SELF);
        }
    }

    /** 机身正面朝南，北邻同高水变更只唤醒其正南一格。 */
    private void waterChanged(Block at, BlockFace face) {
        var machine = workshop.at(new FoliaBlockPosition(at.getWorld().getUID(), at.getX() + face.getModX(),
                at.getY() + face.getModY(), at.getZ() + face.getModZ() + 1));
        if (machine != null && (machine.type().equals(SMELTER) || machine.type().equals(EXTRACTOR))) {
            signal(machine);
        }
    }

    /** 完整原版水源才满足条件。跨区不可读时不加载、不追产。 */
    static boolean water(Block body) {
        var world = body.getWorld();
        int x = body.getX() >> 4;
        int z = (body.getZ() - 1) >> 4;
        if (!Bukkit.isOwnedByCurrentRegion(world, x, z) || !world.isChunkLoaded(x, z)) {
            return false;
        }
        var water = body.getRelative(BlockFace.NORTH);
        return water.getType() == Material.WATER && water.getBlockData() instanceof Levelled level
                && level.getLevel() == 0;
    }

    /** 主动事件与实物预约共用同一入口，旧订阅不跟随重放的机身。 */
    void signal(MachineRef ref) {
        if (!workshop.online(ref)) {
            return;
        }
        execution.runAtBlock(ref.position(), block -> {
            var instance = blocks.find(block).orElse(null);
            if (instance == null || !instance.instanceId().equals(ref.instanceId())
                    || !workshop.online(ref) || workshop.pending(ref)) {
                return;
            }
            var stock = read(workshop, ref);
            if (stock.line() != DRY) {
                wake(ref, block, instance, stock);
            }
        }).exceptionally(error -> {
            report(ref, error);
            return null;
        });
    }

    /** 装卸通知异步乱序。与登记共用临界区，旧卸载不得撤掉已重载原机的三端订阅和交付计划。 */
    synchronized void unwatch(MachineRef ref) {
        if (!workshop.online(ref)) {
            ports.update(ref, null, () -> signal(ref));
        }
    }

    /** 每次最多接一批或交一件。在途变化合并成一次重读，堵塞或无事可做时不排轮询。 */
    void wake(MachineRef ref, Block body, FoliaBlockInstance instance, IndustryStock stock) {
        var id = ref.instanceId();
        if (stock.line() == PIVOT) {
            synchronized (this) {
                if (!workshop.online(ref)) {
                    return;
                }
                ports.update(ref, stock.seals(), () -> signal(ref));
            }
        }
        changes.changed(id);
        long now = System.currentTimeMillis();
        if (stock.due() > now) {
            blocks.wakeAfter(body, instance, Math.ceilDiv(stock.due() - now, 50L)).exceptionally(error -> {
                report(ref, error);
                return null;
            });
            return;
        }
        blocks.cancelWake(body, instance);
        if (stock.batch() == null && stock.remaining() == 0) {
            return;
        }
        if (running.putIfAbsent(id, false) != null) {
            if (running.replace(id, true) == null) {
                signal(ref);
            }
            return;
        }
        try {
            advance(ref, body, stock, now).whenComplete((ignored, error) -> {
                boolean changed = Boolean.TRUE.equals(running.remove(id));
                if (error != null) {
                    report(ref, error);
                }
                if (changed) {
                    signal(ref);
                }
            });
        } catch (RuntimeException failure) {
            running.remove(id);
            throw failure;
        }
    }

    /** 每笔写入都要求菜单或定向唤醒时的完整同代快照。 */
    boolean require(IWorkshopEdit edit, MachineRef ref, long revision, long epoch, IndustryStock stock) {
        return epoch >= 0 && epoch == workshop.loadEpoch(ref) && edit.require(ref, revision, true)
                && stock.equals(edit.read(ref, FIELD, IndustryStock.class, IndustryStock.initial(ref.type())));
    }

    /** 受理后的交货不再要求水源、供株和额度。分路交付不阻挡另一侧的非满桶。 */
    private CompletionStage<?> advance(MachineRef ref, Block body, IndustryStock stock, long now) {
        long revision = workshop.revision(ref);
        long epoch = workshop.loadEpoch(ref);
        if (epoch < 0 || !stock.equals(read(workshop, ref))) {
            return completedFuture(null);
        }
        if (stock.due() > 0) {
            var next = stock.finish(now);
            var request = WorkshopRequest.of(UUID.randomUUID(), "industry.finish",
                    Long.toString(revision), stock.batch().toString());
            return workshop.submit(ref, request, edit -> {
                if (!require(edit, ref, revision, epoch, stock)) {
                    return completedFuture(0);
                }
                edit.write(ref, FIELD, next);
                return completedFuture(1);
            });
        }
        if (stock.line() == PIVOT) {
            if (!ports.ready(ref, body, stock.seals(), 0, 0)) {
                return completedFuture(null);
            }
            if (stock.batch() != null) {
                boolean left = !stock.west().isEmpty() && ports.ready(ref, body, stock.seals(), 1, 0);
                if (!left && (stock.east().isEmpty() || !ports.ready(ref, body, stock.seals(), 0, 1))) {
                    return completedFuture(null);
                }
                var bow = (left ? stock.west() : stock.east()).getFirst();
                var request = transfer(UUID.randomUUID(), left ? WEST : EAST, revision, 0, -1, 0, 1, bow);
                return workshop.submit(ref, request, edit -> {
                    if (!require(edit, ref, revision, epoch, stock)) {
                        return completedFuture(0);
                    }
                    return ports.output(edit, ref, stock.seals(), left, bow).thenApply(sent -> {
                        if (!sent) {
                            return 0;
                        }
                        edit.write(ref, FIELD, stock.dispatch(left));
                        return 1;
                    });
                });
            }
            if (stock.inputs().size() < 5) {
                int index = 0;
                while (stock.inputs().containsKey(index)) {
                    index++;
                }
                int port = index;
                var request = transfer(UUID.randomUUID(), HOPPER, revision, port, -1, 0, 1, null);
                return workshop.submit(ref, request, edit -> {
                    if (!require(edit, ref, revision, epoch, stock)) {
                        return completedFuture(0);
                    }
                    return ports.input(edit, ref, stock.seals()).thenApply(bow -> {
                        if (bow == null) {
                            return 0;
                        }
                        edit.write(ref, FIELD, stock.move(false, port, bow, 1));
                        return 1;
                    });
                });
            }
        } else if (!water(body)) {
            return completedFuture(null);
        }

        if (!stock.canStart()) {
            return completedFuture(null);
        }
        UUID id = UUID.randomUUID();
        var sorted = stock.line() == PIVOT ? stock.start(id, now) : null;
        if (stock.line() == PIVOT && (sorted == null || !ready(ref, body, sorted))) {
            return completedFuture(null);
        }
        var bound = stock.source();
        var source = supply.candidates(body, ref.ownerId(), stock.line().compound).stream()
                .filter(stem -> stem.soil().equals(bound.soil()) && stem.fieldId().equals(bound.fieldId())
                        && stem.plantId().equals(bound.plantId()) && stem.reserved() == bound.reserved()
                        && stem.available() >= stock.remaining()).findFirst().orElse(null);
        if (source == null) {
            return completedFuture(null);
        }
        var request = WorkshopRequest.of(id, START, Long.toString(revision), stock.line().compound,
                source.fieldId().toString(), source.plantId().toString(), Integer.toString(stock.remaining()));
        return supply.freeze(body, ref.instanceId(), ref.ownerId(), stock.line().compound, source, id,
                request.arguments()).thenCompose(frozen -> {
            if (!frozen) {
                return completedFuture(null);
            }
            return CompletableFuture.completedFuture(request).thenCompose(original ->
                    workshop.submit(ref, original, edit -> {
                        if (!require(edit, ref, revision, epoch, stock)) {
                            return completedFuture(0);
                        }
                        // 等待田间回读及同主队列的时间不能抵扣本批工时。
                        var next = sorted != null ? sorted : stock.start(id, System.currentTimeMillis());
                        if (next == null) {
                            return completedFuture(0);
                        }
                        edit.requireSite(machine -> ready(ref, machine, next)
                                && supply.valid(machine, ref.instanceId(), id, source));
                        edit.write(ref, FIELD, next);
                        return completedFuture(1);
                    })).handle((receipt, error) -> {
                // 本次在途已持有最终回执，停服排空期间不另行申请工坊查询。
                Boolean paid = error == null ? payment(id, receipt)
                        : TaskFuture.unwrapException(error) instanceof IWorkshop.NotAccepted ? Boolean.FALSE : null;
                return supply.settle(source, id, paid).handle((ignored, failure) -> {
                    if (error != null) {
                        if (failure != null && failure != error) {
                            error.addSuppressed(failure);
                        }
                        throw new CompletionException(error);
                    }
                    if (failure != null) {
                        throw new CompletionException(failure);
                    }
                    return receipt;
                });
            }).thenCompose(stage -> stage);
        });
    }

    /** 在线结案和复载都只接受原号一份成交或明确拒绝，未决保持田间凭据。 */
    static @Nullable Boolean payment(UUID id, @Nullable Transfer receipt) {
        if (receipt == null || !id.equals(receipt.opId())) {
            return null;
        }
        return switch (receipt.status()) {
            case COMMITTED -> receipt.amount() == 1 ? Boolean.TRUE : null;
            case REJECTED -> Boolean.FALSE;
            case UNCERTAIN -> null;
        };
    }

    /** 两路按即将实交的原件数复验，水源只看本次开批。 */
    private boolean ready(MachineRef ref, Block body, IndustryStock next) {
        return next.line() == PIVOT
                ? ports.ready(ref, body, next.seals(), next.west().size(), next.east().size()) : water(body);
    }

    /** 机器卸载、预约替换和停止准入属于已有生命周期，不将其当成成交。 */
    private void report(MachineRef ref, Throwable error) {
        var cause = TaskFuture.unwrapException(error);
        if (!(cause instanceof CancellationException || cause instanceof RejectedExecutionException)) {
            logger.error("猫猫工坊", "专线操作未能完成：" + ref, cause);
        }
    }
}
