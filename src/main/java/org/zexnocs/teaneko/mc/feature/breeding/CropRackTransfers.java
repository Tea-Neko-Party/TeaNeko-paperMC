package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.placement.FoliaPlacementBatch;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementCost;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static org.zexnocs.teaneko.mc.feature.breeding.CropRackTicket.MARKER;
import static org.zexnocs.teaneko.mc.feature.breeding.CropRackTicket.pending;

/**
 * 放架和拆回共用一张田架凭据。先保护目标并完成区块回读，归还区块票后才允许玩家队列成交。
 * 复载只查询原号，不重放玩家动作。结案后像经第二次回读才能解除两格保护。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
@TeaNekoInitializer(dependsOn = {FoliaStorageService.class, FoliaBlockService.class, FoliaPlayerDirectory.class})
final class CropRackTransfers implements ITeaNekoInitializer {
    private @Nullable FoliaRefillGuard guard;
    private final CropField field;
    private final CropBreeding breeding;
    private final FoliaBlockService blocks;
    private final FoliaBlockPersistence persistence;
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final FoliaStorageService storage;
    private final IFoliaPlayerExchange exchange;
    private final IFoliaItemRegistry items;
    private final CropLabels labels;
    private final ILogger logger;
    private final Map<UUID, CompletableFuture<Boolean>> active = new HashMap<>();
    private final CompletableFuture<Void> started = new CompletableFuture<>();
    private volatile boolean accepting;
    private @Nullable Throwable failed;

    CropRackTransfers(CropField field, CropBreeding breeding, FoliaBlockService blocks,
                      FoliaBlockPersistence persistence, FoliaExecutionService execution, FoliaPlayerDirectory players,
                      FoliaStorageService storage, IFoliaPlayerExchange exchange, IFoliaItemRegistry items,
                      CropLabels labels, ILogger logger) {
        this.field = field;
        this.breeding = breeding;
        this.blocks = blocks;
        this.persistence = persistence;
        this.execution = execution;
        this.players = players;
        this.storage = storage;
        this.exchange = exchange;
        this.items = items;
        this.labels = labels;
        this.logger = logger;
    }

    /** {@inheritDoc} 先登记双格保护，再允许方块载入阶段发现的旧票查询成交索引。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (storage.available() && FoliaPlacementCost.class.getClassLoader() == FoliaRefillGuard.class.getClassLoader()) {
            guard = new FoliaRefillGuard(MARKER.field(), CropRackTicket.PREFIX, true);
            guard.register();
            storage.registerDrain(CropRackTransfers.class, this::drain, () ->
                    logger.info("育种田", "已受理的杂交架扣还与田架回读已结束。"));
            accepting = true;
        }
        started.complete(null);
    }

    /** @return 同版引导已接管且公共玩家原票已全部恢复 */
    boolean ready() {
        return accepting && exchange.ready();
    }

    private synchronized CompletionStage<Void> drain() {
        accepting = false;
        var saving = CompletableFuture.allOf(active.values().toArray(CompletableFuture[]::new));
        return failed == null ? saving : CompletableFuture.allOf(saving, CompletableFuture.failedFuture(failed));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        accepting = false;
        started.cancel(false);
    }

    /** 空田待扣也允许原架随区块载入，不据此赋予可用架身份。 */
    static void verifyUpper(Block soil, FoliaBlockInstance target, FoliaBlockInstance rack) {
        var pos = FoliaBlockPosition.capture(soil);
        var ticket = CropRackTicket.parse(pos, target, MARKER.read(soil.getChunk(), pos).orElseThrow());
        if (!ticket.rack().equals(rack)) {
            throw new IllegalStateException("待办上格与原杂交架不符。");
        }
    }

    /**
     * 真实许可在原生栈内只交接一次。工具首格绑定两槽，后续仍核对原工具余量。
     * 手持品仅保存副本，不在跨域任务内借用放置事件。
     */
    void place(BlockPlaceEvent event, Block soil, FoliaBlockInstance target, FoliaBlockInstance rack,
               int slot, ItemStack stack) {
        var player = event.getPlayer();
        var batch = FoliaPlacementBatch.current();
        var anchor = batch == null ? FoliaBlockPosition.capture(event.getBlockAgainst()) : batch.anchor();
        var tool = batch == null ? null : batch.tool().clone();
        int toolSlot = batch == null ? -1 : batch.toolSlot();
        boolean first = batch != null && batch.first();
        var ticket = CropRackTicket.create(soil, target, rack, player.getUniqueId(),
                event.getBlockReplacedState().getBlockData().getAsString(), slot, stack, toolSlot, tool, first,
                field.state.read(soil, target).orElseThrow());
        var actor = players.referenceOf(player);
        var request = new Request(actor, anchor, GameMode.SURVIVAL, stack, batch);
        if (batch != null && (slot != 40 || first && batch.tool().isEmpty() || batch.committed() != null)
                || !request.allowed(player, ticket)) {
            throw new IllegalStateException("放架前玩家、原手或权限已变化。");
        }
        var result = begin(soil, ticket, request);
        if (batch != null) {
            batch.defer(result);
        }
    }

    /** 拆回先冻结原架和原田，背包满或许可失效时取消预留，子株始终归原田。 */
    void remove(Player player, Block soil, FoliaBlockInstance target, FoliaBlockInstance rack) {
        if (!ready()) {
            player.sendMessage(labels.field("guide.invalidCrop"));
            return;
        }
        if (pending(soil)) {
            player.sendMessage(labels.field("sample.busy"));
            return;
        }
        var stack = items.create(NekoCrops.RACK, 1);
        var ticket = CropRackTicket.create(soil, target, rack, player.getUniqueId(), "minecraft:air",
                -1, stack, -1, null, false, field.state.read(soil, target).orElseThrow());
        var request = new Request(players.referenceOf(player), ticket.position(), player.getGameMode(), stack, null);
        if (!request.allowed(player, ticket)) {
            player.sendMessage(labels.field("guide.changed"));
            return;
        }
        begin(soil, ticket, request);
    }

    /**
     * 只活到本次授权结束的原连接与完整手栈快照。冷启不能借旧凭据重新请求扣还。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private record Request(FoliaOnlinePlayerRef actor, FoliaBlockPosition anchor, GameMode mode,
                           ItemStack stack, @Nullable FoliaPlacementBatch batch) {
        boolean allowed(Player player, CropRackTicket ticket) {
            var pos = ticket.position();
            var world = player.getWorld();
            if (actor.connectionId() == null || !actor.uuid().equals(player.getUniqueId()) || !player.isOnline()
                    || !player.isValid() || player.isDead() || player.getGameMode() != mode
                    || mode != GameMode.SURVIVAL && !(mode == GameMode.CREATIVE && ticket.slot() == -1)
                    || !world.getUID().equals(pos.worldId()) || !anchor.worldId().equals(pos.worldId())
                    || !Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                    || !world.isChunkLoaded(pos.chunkX(), pos.chunkZ())
                    || !Bukkit.isOwnedByCurrentRegion(world, anchor.chunkX(), anchor.chunkZ())
                    || !world.isChunkLoaded(anchor.chunkX(), anchor.chunkZ())) {
                return false;
            }
            var inventory = player.getInventory();
            if (ticket.slot() >= 0 && (ticket.slot() != 40 && ticket.slot() != inventory.getHeldItemSlot()
                    || !stack.equals(inventory.getItem(ticket.slot())))) {
                return false;
            }
            if (batch != null && (!batch.valid(player) || !batch.tool().equals(inventory.getItemInMainHand()))) {
                return false;
            }
            var eye = player.getEyeLocation();
            var reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
            double dx = eye.getX() - Math.clamp(eye.getX(), anchor.x(), anchor.x() + 1);
            double dy = eye.getY() - Math.clamp(eye.getY(), anchor.y(), anchor.y() + 1);
            double dz = eye.getZ() - Math.clamp(eye.getZ(), anchor.z(), anchor.z() + 1);
            return reach != null && dx * dx + dy * dy + dz * dz <= reach.getValue() * reach.getValue();
        }
    }

    /** 与停服排空互斥登记。在发布标记之前失败可由原版回滚，之后的失败必须只凭原号续办。 */
    private CompletionStage<Boolean> begin(Block soil, CropRackTicket ticket, Request request) {
        var result = new CompletableFuture<Boolean>();
        synchronized (this) {
            if (!ready() || pending(soil) || !matches(soil, ticket, ticket.before(), true)
                    || active.putIfAbsent(ticket.id(), result) != null) {
                throw new IllegalStateException("杂交架所在田块不再接受本次请求。");
            }
            try {
                MARKER.write(soil.getChunk(), ticket.position(), ticket.payload());
            } catch (RuntimeException failure) {
                active.remove(ticket.id());
                throw failure;
            }
        }
        try {
            field.rackChanged(soil, ticket.field());
            persistence.checkpointPair(ticket.position(), ticket.field(), ticket.rack(), ticket.rack().carrier(),
                    field.state.field(ticket.field()), ticket.before(), MARKER, ticket.payload()).thenCompose(proved -> {
                if (!proved) {
                    return completedFuture(false);
                }
                return transfer(ticket, request).thenCompose(outcome -> {
                    if (outcome == Outcome.UNCERTAIN) {
                        throw new IllegalStateException("杂交架玩家扣还结果尚未确定。");
                    }
                    return complete(ticket, ticket.payload(), outcome).thenApply(success -> {
                        if (ticket.slot() == -1) {
                            feedback(request.actor(), success, outcome);
                        }
                        return success;
                    });
                });
            }).whenComplete((ok, failure) -> finish(ticket, result, ok, failure));
        } catch (RuntimeException failure) {
            finish(ticket, result, null, failure);
        }
        return result.minimalCompletionStage();
    }

    /** 原连接退出使尚未提交的授权失效。已经进入公共队列的操作只认其最终结果。 */
    private CompletionStage<Outcome> transfer(CropRackTicket ticket, Request request) {
        var claimed = new AtomicBoolean();
        return execution.<CompletionStage<Outcome>>supplyForPlayer(request.actor(), player -> {
            if (!claimed.compareAndSet(false, true)) {
                return completedFuture(Outcome.REJECTED);
            }
            Predicate<Player> authorized = owner -> {
                if (!request.allowed(owner, ticket)) {
                    return false;
                }
                var pos = ticket.position();
                var soil = owner.getWorld().getBlockAt(pos.x(), pos.y(), pos.z());
                return matches(soil, ticket, ticket.before(), true)
                        && MARKER.read(soil.getChunk(), pos).filter(ticket.payload()::equals).isPresent();
            };
            if (!authorized.test(player)) {
                return completedFuture(Outcome.REJECTED);
            }
            if (ticket.slot() == -1) {
                return exchange.exchange(player, request.actor(), ticket.id(), ticket.payload(), -1, null,
                        List.of(request.stack()), authorized);
            }
            var batch = request.batch();
            if (batch != null && batch.first()) {
                return exchange.debit(player, request.actor(), ticket.id(), ticket.payload(), ticket.slot(),
                        request.stack(), batch.toolSlot(), batch.tool(), authorized);
            }
            return exchange.debit(player, request.actor(), ticket.id(), ticket.payload(), ticket.slot(),
                    request.stack(), authorized);
        }).exceptionally(failure -> {
            if (TaskFuture.unwrapException(failure) instanceof CancellationException) {
                // 退休可与已进入实体域的调用相撞。只有先于回调取得执行权才能断言未提交。
                return completedFuture(claimed.compareAndSet(false, true) ? Outcome.REJECTED : Outcome.UNCERTAIN);
            }
            throw new java.util.concurrent.CompletionException(failure);
        }).thenCompose(stage -> stage);
    }

    /** 冷启先等玩家原票结案。卸载后马上复载时先等同号在途操作退出，再按本次读到的凭据核对。 */
    void recover(Block soil, FoliaBlockInstance instance) {
        var pos = FoliaBlockPosition.capture(soil);
        var marker = MARKER.read(soil.getChunk(), pos).orElseThrow();
        var ticket = CropRackTicket.parse(pos, instance, marker);
        started.thenCompose(ignored -> exchange.restored()).whenComplete((ignored, failure) -> {
            if (failure != null) {
                logger.error("育种田", "玩家旧票未恢复，保留杂交架待办 " + ticket.id(), failure);
                return;
            }
            var result = new CompletableFuture<Boolean>();
            CompletableFuture<Boolean> previous;
            synchronized (this) {
                if (!ready()) {
                    return;
                }
                previous = active.putIfAbsent(ticket.id(), result);
            }
            if (previous != null) {
                previous.thenRun(() -> execution.runAtBlock(pos, current -> {
                    if (blocks.find(current).filter(instance::equals).isPresent() && pending(current)) {
                        recover(current, instance);
                    }
                }));
                return;
            }
            try {
                complete(ticket, marker, null).whenComplete((ok, error) -> finish(ticket, result, ok, error));
            } catch (RuntimeException error) {
                finish(ticket, result, null, error);
            }
        });
    }

    /** 先核对交易的唯一原文。尚未结案、冲突或恢复未完成时，禁止依空值撤销或重发。 */
    private CompletionStage<Boolean> complete(CropRackTicket ticket, String marker, @Nullable Outcome outcome) {
        if (exchange.pending(ticket.id())) {
            throw new IllegalStateException("杂交架原号仍有未结清的玩家票。");
        }
        var receipt = exchange.committed(ticket.id());
        boolean paid = receipt.isPresent();
        if (paid && !ticket.payload().equals(receipt.orElseThrow())
                || outcome != null && paid != (outcome == Outcome.COMMITTED)
                || outcome == null && !exchange.ready()
                || ticket.settled() != 0 && paid != (ticket.settled() > 0)) {
            throw new IllegalStateException("杂交架原号与玩家成交依据不一致。");
        }
        var result = new CompletableFuture<CompletionStage<Boolean>>();
        var pos = ticket.position();
        execution.runAtBlock(pos, soil -> {
            if (MARKER.read(soil.getChunk(), pos).filter(marker::equals).isEmpty()) {
                throw new IllegalStateException("杂交架待办在取证前已变化。");
            }
            long now = ticket.settled() == 0 ? System.currentTimeMillis() : Math.abs(ticket.settled());
            var plot = CropData.field(ticket.before(), breeding, now);
            byte[] after = paid ? ticket.after(plot, now) : ticket.before();
            boolean keep = paid == (ticket.slot() >= 0);
            var upper = soil.getRelative(BlockFace.UP);
            var settled = ticket.payload() + "|" + (paid ? now : -now);
            if (ticket.settled() == 0) {
                if (!matches(soil, ticket, ticket.before(), true)) {
                    throw new IllegalStateException("杂交架原田或预留上格不符。");
                }
                if (!keep) {
                    // 未扣的放置恢复被替换前的真实方块，已付的拆回才腾空上格。
                    var data = Bukkit.createBlockData(ticket.original());
                    var protection = guard;
                    if (protection == null) {
                        throw new IllegalStateException("杂交架上格保护尚未就绪。");
                    }
                    protection.replaceUpper(upper, marker, data);
                    if (blocks.detach(upper, FoliaBlockRemoval.PROGRAMMATIC).filter(ticket.rack()::equals).isEmpty()) {
                        throw new IllegalStateException("解除的不是原杂交架实例。");
                    }
                }
                if (paid) {
                    field.state.write(soil, ticket.field(), after);
                }
                MARKER.write(soil.getChunk(), pos, settled);
            }
            if (!matches(soil, ticket, after, keep)) {
                throw new IllegalStateException("杂交架结案后像不符。");
            }
            result.complete(persistence.checkpointPair(pos, ticket.field(), keep ? ticket.rack() : null,
                    upper.getType(), field.state.field(ticket.field()), after, MARKER, settled).thenCompose(proved -> {
                if (!proved) {
                    return completedFuture(false);
                }
                return execution.runAtBlock(pos, current -> {
                    if (!matches(current, ticket, after, keep)
                            || MARKER.read(current.getChunk(), pos).filter(settled::equals).isEmpty()) {
                        throw new IllegalStateException("杂交架回读后目标已变化。");
                    }
                    MARKER.remove(current.getChunk(), pos);
                    field.rackChanged(current, ticket.field());
                }).thenApply(ignored -> paid);
            }));
        }).whenComplete((ignored, failure) -> {
            if (failure != null) {
                result.completeExceptionally(failure);
            }
        });
        return result.thenCompose(stage -> stage);
    }

    /** 所有持区阶段均比较两个实例、载体和原田完整字节。无架时不能误删后来放入的其他方块。 */
    private boolean matches(Block soil, CropRackTicket ticket, byte[] bytes, boolean keep) {
        if (soil.getType() != Material.FARMLAND || !ticket.position().equals(FoliaBlockPosition.capture(soil))
                || blocks.find(soil).filter(ticket.field()::equals).isEmpty()
                || !Arrays.equals(bytes, field.state.read(soil, ticket.field()).orElse(null))
                || CropField.HARVEST.read(soil.getChunk(), ticket.position()).isPresent()) {
            return false;
        }
        var upper = soil.getRelative(BlockFace.UP);
        return keep ? upper.getType() == ticket.rack().carrier() && blocks.find(upper).filter(ticket.rack()::equals).isPresent()
                : blocks.find(upper).isEmpty() && ticket.original().equals(upper.getBlockData().getAsString());
    }

    /** 离开持区时保留原票等复载。证据冲突不清标，并阻止停服误报排空成功。 */
    private void finish(CropRackTicket ticket, CompletableFuture<Boolean> result, @Nullable Boolean success,
                        @Nullable Throwable failure) {
        var cause = failure == null ? null : TaskFuture.unwrapException(failure);
        boolean interrupted = cause instanceof CancellationException;
        synchronized (this) {
            active.remove(ticket.id(), result);
            if (cause != null && !interrupted) {
                failed = cause;
            }
        }
        if (cause == null || interrupted) {
            result.complete(Boolean.TRUE.equals(success));
        } else {
            result.completeExceptionally(cause);
            logger.error("育种田", "杂交架扣还待核，操作号 " + ticket.id(), cause);
        }
    }

    /** 只在原连接提示已确认的拆回结果。 */
    private void feedback(FoliaOnlinePlayerRef actor, boolean success, Outcome outcome) {
        execution.runForPlayer(actor, player -> {
            if (success) {
                player.sendActionBar(text(labels.field("guide.removed",
                        Map.of("rack", labels.messages.text("item.teaneko.crop_rack.name"))), labels.action));
            } else if (outcome != Outcome.COMMITTED) {
                player.sendMessage(labels.field(outcome == Outcome.FULL ? "guide.rackFull" : "guide.changed"));
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "通知玩家取回杂交架的结果失败。", failure);
            }
        });
    }
}
