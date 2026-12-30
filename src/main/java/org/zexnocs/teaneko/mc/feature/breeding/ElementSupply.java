package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementCost;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementDebit.MARKER;

/**
 * 专线只借用机身同区块同高八邻的成熟供株。开批前先保护田和原株，成交只认机器的原号回执。
 * 入口和复验均在持区内，正式回读及跨域回调仅携带不可变快照。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaStorageService.class, FoliaBlockService.class})
public final class ElementSupply implements ITeaNekoInitializer {
    private final CropField fields;
    private final CropBreeding breeding;
    private final FoliaBlockService blocks;
    private final FoliaBlockPersistence persistence;
    private final FoliaExecutionService execution;
    private final FoliaStorageService storage;
    private final ObjectProvider<IReceipts> receipts;
    private final ILogger logger;
    private final Map<UUID, CompletableFuture<Void>> active = new HashMap<>();
    private final CompletableFuture<Void> started = new CompletableFuture<>();
    private volatile boolean accepting;
    private @Nullable Throwable failed;

    ElementSupply(CropField fields, CropBreeding breeding, FoliaBlockService blocks, FoliaBlockPersistence persistence,
                  FoliaExecutionService execution, FoliaStorageService storage, ObjectProvider<IReceipts> receipts,
                  ILogger logger) {
        this.fields = fields;
        this.breeding = breeding;
        this.blocks = blocks;
        this.persistence = persistence;
        this.execution = execution;
        this.storage = storage;
        this.receipts = receipts;
        this.logger = logger;
    }

    /**
     * 田间持区只查授权快照。开批结案在工坊写者之外按同一原号核账。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    public interface IReceipts {
        /** @return 除指定机身外是否还有有效供给授权 */
        boolean bound(FoliaBlockPosition soil, UUID owner, UUID fieldId, UUID plantId, @Nullable UUID exceptMachine);

        /** @return 已提交为真，拒绝或恢复后确无为假，未决为空 */
        CompletionStage<@Nullable Boolean> committed(UUID owner, UUID machineId, UUID opId, List<String> arguments);

        /** 供株复载清标后，原机可以按最新实存重查下一批。 */
        void changed(UUID machineId);
    }

    /**
     * 机窗锁定的原株和授权时的真实留量、可动整份。开批时另取最新可动量。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    public record Source(FoliaBlockPosition soil, UUID fieldId, UUID plantId, int reserved, int available) {
        public Source {
            if (reserved < 0 || available < 1 || (long) reserved + available > 200) {
                throw new IllegalArgumentException("供株留量或可用整份无效。");
            }
        }
    }

    /** {@inheritDoc} 原生持格守卫就绪后才能占用并持久化供株。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (storage.available() && FoliaPlacementCost.class.getClassLoader() == FoliaRefillGuard.class.getClassLoader()) {
            new FoliaRefillGuard(MARKER.field(), ElementDebit.PREFIX, true).register();
            storage.registerDrain(ElementSupply.class, this::drain,
                    () -> logger.info("育种田", "供株在途开批均已核对。"));
            accepting = true;
        }
        started.complete(null);
    }

    private synchronized CompletionStage<Void> drain() {
        accepting = false;
        var wait = CompletableFuture.allOf(active.values().toArray(CompletableFuture[]::new));
        return failed == null ? wait : CompletableFuture.allOf(wait, CompletableFuture.failedFuture(failed));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        accepting = false;
        started.cancel(false);
    }

    boolean bound(Block soil, FoliaBlockInstance field, UUID owner, UUID plantId) {
        return receipts.getObject().bound(FoliaBlockPosition.capture(soil), owner, field.instanceId(), plantId, null);
    }

    /** @return 同主、成熟、实有指定整份且不另供他机的在田候选。不会跨区取块。 */
    public List<Source> candidates(Block machine, UUID owner, String compound) {
        if (!accepting || ElementStock.tier(compound) != 3) {
            return List.of();
        }
        var body = blocks.find(machine).orElse(null);
        if (body == null) {
            return List.of();
        }
        var result = new ArrayList<Source>();
        var center = FoliaBlockPosition.capture(machine);
        for (int slot = 0; slot < 9; slot++) {
            int x = center.x() + slot % 3 - 1;
            int z = center.z() + slot / 3 - 1;
            if (slot == 4 || x >> 4 != center.chunkX() || z >> 4 != center.chunkZ()) {
                continue;
            }
            var soil = machine.getWorld().getBlockAt(x, center.y(), z);
            if (soil.getType() != Material.FARMLAND || CropField.covered(soil)) {
                continue;
            }
            var field = blocks.find(soil).filter(f -> f.type().equals(NekoCrops.FIELD)).orElse(null);
            if (field == null || fields.busy(soil, field)) {
                continue;
            }
            var plot = fields.read(soil, field);
            var plant = plot.element();
            if (!owner.equals(plot.owner()) || plant == null || !plant.mature() || plant.origin().tier() != 3) {
                continue;
            }
            var id = plant.origin().plantId();
            var pos = FoliaBlockPosition.capture(soil);
            int available = plant.stock().available(compound).intValue();
            if (available > 0 && fields.loans.values().stream().noneMatch(loan -> loan.source.equals(id))
                    && !receipts.getObject().bound(pos, owner, field.instanceId(), id, body.instanceId())) {
                result.add(new Source(pos, field.instanceId(), id, plant.stock().reserves().getOrDefault(compound, 0),
                        available));
            }
        }
        return List.copyOf(result);
    }

    /** 仅在原机持区申请。冻结成功后，调用方在工坊提交完成时必须以同一原号结案。 */
    public CompletionStage<Boolean> freeze(Block machine, UUID machineId, UUID owner, String compound, Source source,
                                           UUID opId, List<String> arguments) {
        if (!candidates(machine, owner, compound).contains(source) || arguments.size() != 5
                || !arguments.get(1).equals(compound) || !arguments.get(3).equals(source.plantId().toString())
                || !blocks.find(machine).filter(m -> machineId.equals(m.instanceId())).isPresent()) {
            return completedFuture(false);
        }
        var pos = source.soil();
        var soil = machine.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
        var field = blocks.find(soil).orElseThrow();
        var before = fields.state.read(soil, field).orElseThrow();
        var debit = new ElementDebit(opId, owner, machineId, pos, field, arguments, before, 0);
        debit.after(breeding);
        var marker = debit.encode(0);
        synchronized (this) {
            if (!accepting || active.putIfAbsent(opId, new CompletableFuture<>()) != null) {
                return completedFuture(false);
            }
        }
        try {
            MARKER.write(soil.getChunk(), pos, marker);
            fields.rackChanged(soil, field);
            return checkpoint(soil, debit, before, marker).whenComplete((ok, failure) -> {
                if (!Boolean.TRUE.equals(ok) || failure != null) {
                    finish(opId, failure);
                }
            });
        } catch (RuntimeException failure) {
            finish(opId, failure);
            throw failure;
        }
    }

    /** 提交前就在本机所在区域复验原田、冻结号和原株。 */
    public boolean valid(Block machine, UUID machineId, UUID opId, Source source) {
        var pos = source.soil();
        var center = FoliaBlockPosition.capture(machine);
        if (!pos.worldId().equals(center.worldId()) || pos.chunkX() != center.chunkX()
                || pos.chunkZ() != center.chunkZ() || pos.y() != center.y()
                || Math.max(Math.abs(pos.x() - center.x()), Math.abs(pos.z() - center.z())) != 1
                || !Bukkit.isOwnedByCurrentRegion(machine.getWorld(), pos.chunkX(), pos.chunkZ())
                || blocks.find(machine).filter(m -> machineId.equals(m.instanceId())).isEmpty()) {
            return false;
        }
        var soil = machine.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
        var field = blocks.find(soil).filter(f -> f.instanceId().equals(source.fieldId())).orElse(null);
        var text = MARKER.read(soil.getChunk(), pos).orElse(null);
        if (field == null || text == null) {
            return false;
        }
        var debit = ElementDebit.decode(text, pos, field);
        return debit.id().equals(opId) && debit.machine().equals(machineId) && debit.result() == 0
                && debit.arguments().get(3).equals(source.plantId().toString()) && matches(soil, debit, debit.before());
    }

    /**
     * 提交方将同一号工坊终态交回原田。排空期间不能为已受理的批次再申请工坊写票。
     *
     * @param paid 实交成功为真，确证拒绝为假，未知为空并保留凭据
     * @return 原田后像正式回读、通知及清标均已完成
     */
    public CompletionStage<Void> settle(Source source, UUID opId, @Nullable Boolean paid) {
        var pos = source.soil();
        var task = new CompletableFuture<CompletionStage<Void>>();
        try {
            execution.runAtBlock(pos, block -> {
                var field = blocks.find(block).filter(f -> f.instanceId().equals(source.fieldId())).orElseThrow();
                var marker = MARKER.read(block.getChunk(), pos).orElseThrow();
                var debit = ElementDebit.decode(marker, pos, field);
                if (!opId.equals(debit.id()) || !debit.arguments().get(3).equals(source.plantId().toString())) {
                    throw new IllegalStateException("供株的在途开批原号已更改。");
                }
                task.complete(reconcile(debit, paid));
            }).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    task.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException failure) {
            task.completeExceptionally(failure);
        }
        return task.thenCompose(stage -> stage).whenComplete((ignored, failure) -> finish(opId, failure));
    }

    /** 已卸载重入的原号先等当时受理的提交结束，不能把在途请求当作无账。 */
    void recover(Block soil, FoliaBlockInstance field) {
        var pos = FoliaBlockPosition.capture(soil);
        var debit = ElementDebit.decode(MARKER.read(soil.getChunk(), pos).orElseThrow(), pos, field);
        started.thenRun(() -> {
            CompletableFuture<Void> previous;
            synchronized (this) {
                if (!accepting) {
                    return;
                }
                previous = active.putIfAbsent(debit.id(), new CompletableFuture<>());
            }
            if (previous == null) {
                try {
                    receipts.getObject().committed(debit.owner(), debit.machine(), debit.id(), debit.arguments())
                            .thenCompose(paid -> reconcile(debit, paid))
                            .thenRun(() -> receipts.getObject().changed(debit.machine()))
                            .whenComplete((ignored, failure) -> finish(debit.id(), failure));
                } catch (RuntimeException failure) {
                    finish(debit.id(), failure);
                }
            } else {
                previous.thenRun(() -> execution.runAtBlock(pos, current -> {
                    if (blocks.find(current).filter(field::equals).isPresent() && ElementDebit.pending(current)) {
                        recover(current, field);
                    }
                }));
            }
        });
    }

    /** 工坊的确切提交结果决定原田后像。未知、错号和冲突均保留原证。 */
    private CompletionStage<Void> reconcile(ElementDebit debit, @Nullable Boolean paid) {
        var pos = debit.soil();
        if (paid == null || debit.result() != 0 && paid != (debit.result() > 0)) {
            throw new IllegalStateException("工坊开批回执未决或与原田结案不符。");
        }
        var after = paid ? debit.after(breeding) : debit.before();
        var sealed = debit.encode(paid ? 1 : -1);
        var saved = new CompletableFuture<CompletionStage<Boolean>>();
        execution.runAtBlock(pos, soil -> {
            if (!matches(soil, debit, debit.result() == 0 ? debit.before() : after)
                    || MARKER.read(soil.getChunk(), pos).filter(debit.encode(debit.result())::equals).isEmpty()) {
                throw new IllegalStateException("供株前像或凭据已改变。");
            }
            if (debit.result() == 0) {
                if (paid) {
                    fields.state.write(soil, debit.field(), after);
                }
                MARKER.write(soil.getChunk(), pos, sealed);
            }
            saved.complete(checkpoint(soil, debit, after, sealed));
        }).whenComplete((ignored, failure) -> {
            if (failure != null) {
                saved.completeExceptionally(failure);
            }
        });
        return saved.thenCompose(stage -> stage).thenCompose(proved -> {
            if (!proved) {
                throw new CancellationException("供株已卸载，待原号恢复。");
            }
            return execution.runAtBlock(pos, soil -> {
                if (!matches(soil, debit, after)
                        || MARKER.read(soil.getChunk(), pos).filter(sealed::equals).isEmpty()) {
                    throw new IllegalStateException("供株结案后像改变，不能清理原号。");
                }
                MARKER.remove(soil.getChunk(), pos);
                fields.rackChanged(soil, debit.field());
            });
        });

    }

    private CompletionStage<Boolean> checkpoint(Block soil, ElementDebit debit, byte[] bytes, String marker) {
        return persistence.checkpointPair(debit.soil(), debit.field(), null, soil.getRelative(BlockFace.UP).getType(),
                fields.state.field(debit.field()), bytes, MARKER, marker);
    }

    private boolean matches(Block soil, ElementDebit debit, byte[] bytes) {
        return soil.getType() == Material.FARMLAND && !CropField.covered(soil)
                && blocks.find(soil.getRelative(BlockFace.UP)).isEmpty()
                && blocks.find(soil).filter(debit.field()::equals).isPresent()
                && Arrays.equals(bytes, fields.state.read(soil, debit.field()).orElse(null))
                && !CropRackTicket.pending(soil) && !ElementTicket.pending(soil)
                && !ElementWork.pending(soil) && !CropField.pollenPending(soil);
    }

    private void finish(UUID id, @Nullable Throwable failure) {
        var cause = failure == null ? null : TaskFuture.unwrapException(failure);
        CompletableFuture<Void> ticket;
        synchronized (this) {
            ticket = active.remove(id);
            if (cause != null && !(cause instanceof CancellationException)) {
                failed = cause;
            }
        }
        if (ticket != null) {
            if (cause == null || cause instanceof CancellationException) {
                ticket.complete(null);
            } else {
                logger.error("育种田", "供株结案待核：" + id, cause);
                ticket.completeExceptionally(cause);
            }
        }
    }
}
