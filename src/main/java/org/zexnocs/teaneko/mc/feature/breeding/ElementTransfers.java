package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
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
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementTicket.MARKER;

/**
 * 先持久化原田预留，再对同一连接原槽扣种或整件取回，按玩家正式成交原文落田。
 * 只有两格正式回读通过才解除原田及上格保护，复载不重新请求改包。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaStorageService.class, FoliaBlockService.class, FoliaPlayerDirectory.class})
final class ElementTransfers implements ITeaNekoInitializer {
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
    private final ElementPractice practice;
    private final ElementSupply supply;
    private final Map<UUID, CompletableFuture<Outcome>> active = new HashMap<>();
    private final CompletableFuture<Void> started = new CompletableFuture<>();
    private volatile boolean accepting;
    private @Nullable Throwable failed;

    ElementTransfers(CropField field, CropBreeding breeding, FoliaBlockService blocks,
                     FoliaBlockPersistence persistence, FoliaExecutionService execution, FoliaPlayerDirectory players,
                     FoliaStorageService storage, IFoliaPlayerExchange exchange, IFoliaItemRegistry items,
                     CropLabels labels, ILogger logger, ElementPractice practice, ElementSupply supply) {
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
        this.practice = practice;
        this.supply = supply;
    }

    /** {@inheritDoc} 原生守卫和玩家写者都就绪后才允许新种取。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (storage.available() && FoliaPlacementCost.class.getClassLoader() == FoliaRefillGuard.class.getClassLoader()) {
            new FoliaRefillGuard(MARKER.field(), ElementTicket.PREFIX, true).register();
            storage.registerDrain(ElementTransfers.class, this::drain,
                    () -> logger.info("育种田", "已受理的噬元种种取与田块回读已结束。"));
            accepting = true;
        }
        started.complete(null);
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

    /**
     * 仅原主手一粒。先验携带原号、真实空田及段首环境，消耗号不随目的田变化。
     * 待办内只冻结段长和来源，段起点在成交后落田时确定。
     */
    CompletionStage<Outcome> sow(Player player, Block soil, FoliaBlockInstance instance, int slot, ItemStack original) {
        return sow(player, soil, instance, slot, original, false, null);
    }

    /** 由正式回执查实际整株。单凭图标、物品说明或已栽入的旧号不能取得播种资格。 */
    @Nullable ElementPlant carried(ItemStack original) {
        var carry = ElementSeedItem.id(items, original);
        if (carry == null || exchange.pending(carry) || exchange.pending(ElementTicket.planting(carry))
                || exchange.committed(ElementTicket.planting(carry)).isPresent()) {
            return null;
        }
        return exchange.committed(carry).map(value -> ElementTicket.carried(carry, value, breeding)).orElse(null);
    }

    /** 新轮按本人已核资格决定是否带练。接段取原轮剩余机会，不能再次领取试用。 */
    CompletionStage<Outcome> sow(Player player, Block soil, FoliaBlockInstance instance, int slot, ItemStack original,
                                 boolean train, ElementHistory.@Nullable Shift shift) {
        if (!available(player, soil, instance) || !CropSampleItem.stillHeld(player.getInventory(), slot, original)) {
            return completedFuture(Outcome.REJECTED);
        }
        var carry = ElementSeedItem.id(items, original);
        var plant = carried(original);
        var plot = field.current(soil, instance, System.currentTimeMillis());
        if (carry == null || plant == null || plot.supported() || plot.plant() != null || plot.element() != null
                || train && plant.completed() != 0 || shift != null && (plant.mature() || plant.completed() == 0)) {
            return completedFuture(Outcome.REJECTED);
        }
        if (plant.mature()) {
            // 成熟复种不另开一轮，但同一块田上的旧管理窗口必须失效。
            plant = plant.replanted();
        } else {
            var environment = ElementEnvironment.capture(soil, plant.origin());
            var owner = player.getUniqueId();
            var status = practice.status(owner);
            if (environment == null || train && (status == ElementPractice.Status.NONE || status == ElementPractice.Status.BUSY)
                    || shift != null && !plant.history().shifts(owner, environment, plant.absorbMask()).containsKey(shift)) {
                return completedFuture(Outcome.REJECTED);
            }
            plant = plant.start(0, environment, breeding, owner, train && status != ElementPractice.Status.LEARNED,
                    train && (status == ElementPractice.Status.TRIAL || status == ElementPractice.Status.LEARNED), shift);
        }
        var ticket = ElementTicket.create(carry, FoliaBlockPosition.capture(soil), instance, player.getUniqueId(),
                slot, field.state.read(soil, instance).orElseThrow(), plant);
        return begin(soil, ticket, players.referenceOf(player), original.clone());
    }

    /** 只取本人已暂停或成熟的当前修订。整粒装不下时原田原株不变。 */
    CompletionStage<Outcome> take(Player player, Block soil, FoliaBlockInstance instance, UUID plantId, long revision) {
        if (!available(player, soil, instance)) {
            return completedFuture(Outcome.REJECTED);
        }
        var plot = field.current(soil, instance, System.currentTimeMillis());
        var plant = plot.element();
        if (!player.getUniqueId().equals(plot.owner()) || plant == null || plant.running() != null
                || !plant.origin().plantId().equals(plantId) || plant.revision() != revision
                || supply.bound(soil, instance, player.getUniqueId(), plantId)) {
            return completedFuture(Outcome.REJECTED);
        }
        var ticket = ElementTicket.create(UUID.randomUUID(), FoliaBlockPosition.capture(soil), instance,
                player.getUniqueId(), -1, field.state.read(soil, instance).orElseThrow(), plant);
        return begin(soil, ticket, players.referenceOf(player),
                ElementSeedItem.create(items, labels, breeding, ticket.id(), plant));
    }

    /** 区块归属、存活身份与其他田间待办均在持区同步确认。 */
    private boolean available(Player player, Block soil, FoliaBlockInstance instance) {
        return accepting && exchange.ready() && CropField.reachable(player, soil)
                && instance.type().equals(NekoCrops.FIELD) && instance.carrier() == Material.FARMLAND
                && soil.getType() == Material.FARMLAND && blocks.find(soil).filter(instance::equals).isPresent()
                && !field.busy(soil, instance);
    }

    /** 先在所有田之间排他占用同一携带号，再写入原田。与停服排空共用同一把短锁。 */
    private CompletionStage<Outcome> begin(Block soil, ElementTicket ticket, FoliaOnlinePlayerRef actor, ItemStack item) {
        var result = new CompletableFuture<Outcome>();
        synchronized (this) {
            if (!accepting || !exchange.ready() || exchange.pending(ticket.id())
                    || exchange.committed(ticket.id()).isPresent() || field.busy(soil, ticket.field())
                    || !matches(soil, ticket, ticket.before()) || active.putIfAbsent(ticket.id(), result) != null) {
                return completedFuture(Outcome.REJECTED);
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
            persistence.checkpointPair(ticket.position(), ticket.field(), null, soil.getRelative(BlockFace.UP).getType(),
                    field.state.field(ticket.field()), ticket.before(), MARKER, ticket.payload()).thenCompose(proved -> {
                if (!proved) {
                    return completedFuture(Outcome.UNCERTAIN);
                }
                if (ticket.slot() >= 0 && ticket.plant().completed() == 0
                        && ticket.plant().history().practice() && ticket.plant().history().trial()) {
                    return practice.reserve(ticket.owner(), ticket.id(), ticket.payload()).thenCompose(held -> {
                        if (!held) {
                            return complete(ticket, ticket.payload(), Outcome.REJECTED);
                        }
                        return transfer(ticket, actor, item).thenCompose(outcome -> {
                            if (outcome == Outcome.UNCERTAIN || exchange.pending(ticket.id())) {
                                return completedFuture(Outcome.UNCERTAIN);
                            }
                            return practice.finish(ticket.owner(), ticket.id(), ticket.payload(), outcome).thenCompose(spent -> {
                                if (spent != (outcome == Outcome.COMMITTED)) {
                                    throw new IllegalStateException("移景试用与本次播种回执不符。");
                                }
                                return complete(ticket, ticket.payload(), outcome);
                            });
                        });
                    });
                }
                return transfer(ticket, actor, item).thenCompose(outcome -> complete(ticket, ticket.payload(), outcome));
            }).whenComplete((outcome, failure) -> finish(ticket, result, outcome, failure));
        } catch (RuntimeException failure) {
            finish(ticket, result, null, failure);
        }
        return result.minimalCompletionStage();
    }

    /** 玩家退休可能与实体回调相撞。已进入改包调用的取消只能等待正式结果。 */
    private CompletionStage<Outcome> transfer(ElementTicket ticket, FoliaOnlinePlayerRef actor, ItemStack item) {
        var claimed = new AtomicBoolean();
        return execution.<CompletionStage<Outcome>>supplyForPlayer(actor, player -> {
            if (!claimed.compareAndSet(false, true)) {
                return completedFuture(Outcome.REJECTED);
            }
            Predicate<Player> allowed = owner -> {
                var pos = ticket.position();
                var world = owner.getWorld();
                if (!accepting || !owner.getUniqueId().equals(ticket.owner()) || !world.getUID().equals(pos.worldId())
                        || !Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                        || !world.isChunkLoaded(pos.chunkX(), pos.chunkZ())) {
                    return false;
                }
                var soil = world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (!CropField.reachable(owner, soil) || !matches(soil, ticket, ticket.before())
                        || MARKER.read(soil.getChunk(), pos).filter(ticket.payload()::equals).isEmpty()) {
                    return false;
                }
                var segment = ticket.plant().running();
                return (ticket.slot() >= 0 || !supply.bound(soil, ticket.field(), ticket.owner(), ticket.plant().origin().plantId()))
                        && (segment == null || segment.environment().equals(ElementEnvironment.capture(soil, ticket.plant().origin())));
            };
            if (!allowed.test(player)) {
                return completedFuture(Outcome.REJECTED);
            }
            if (ticket.slot() < 0) {
                return exchange.exchange(player, actor, ticket.id(), ticket.payload(), -1, null, List.of(item), allowed);
            }
            return exchange.debit(player, actor, ticket.id(), ticket.payload(), ticket.slot(), item, allowed);
        }).exceptionally(failure -> {
            if (TaskFuture.unwrapException(failure) instanceof CancellationException) {
                return completedFuture(claimed.compareAndSet(false, true) ? Outcome.REJECTED : Outcome.UNCERTAIN);
            }
            throw new CompletionException(failure);
        }).thenCompose(stage -> stage);
    }

    /** 只复核原号。早于玩家账本上线的区块等索引就绪，不由空索引推定未付。 */
    void recover(Block soil, FoliaBlockInstance instance) {
        var pos = FoliaBlockPosition.capture(soil);
        var marker = MARKER.read(soil.getChunk(), pos).orElseThrow();
        var ticket = ElementTicket.parse(pos, instance, marker, breeding);
        started.thenCompose(ignored -> exchange.restored()).thenCompose(ignored ->
                ticket.slot() >= 0 && ticket.plant().completed() == 0
                        && ticket.plant().history().practice() && ticket.plant().history().trial()
                        ? practice.restored() : completedFuture(null)).whenComplete((ignored, failure) -> {
            if (failure != null) {
                logger.error("育种田", "玩家成交记录未就绪，保留种取凭证 " + ticket.id(), failure);
                return;
            }
            var result = new CompletableFuture<Outcome>();
            CompletableFuture<Outcome> previous;
            synchronized (this) {
                if (!accepting || !exchange.ready()) {
                    return;
                }
                previous = active.putIfAbsent(ticket.id(), result);
            }
            if (previous != null) {
                previous.thenRun(() -> execution.runAtBlock(pos, current -> {
                    if (blocks.find(current).filter(instance::equals).isPresent() && ElementTicket.pending(current)) {
                        recover(current, instance);
                    }
                }));
                return;
            }
            try {
                complete(ticket, marker, null).whenComplete((outcome, error) -> finish(ticket, result, outcome, error));
            } catch (RuntimeException error) {
                finish(ticket, result, null, error);
            }
        });
    }

    /**
     * 冷核与当场完成使用同一份原文和正负结案时间。确定被拒才保留前像，异文不可当成本次的成功。
     * 回调回到原区后复核一次，两格正式存盘后再复核一次，最后解除原生保护。
     */
    private CompletionStage<Outcome> complete(ElementTicket ticket, String marker, @Nullable Outcome outcome) {
        if (outcome == Outcome.UNCERTAIN || exchange.pending(ticket.id()) || outcome == null && !exchange.ready()) {
            return completedFuture(Outcome.UNCERTAIN);
        }
        var receipt = exchange.committed(ticket.id());
        boolean paid = receipt.filter(ticket.payload()::equals).isPresent();
        if (paid && ticket.slot() >= 0 && ticket.plant().completed() == 0 && ticket.plant().history().practice()
                && ticket.plant().history().trial() && !practice.consumed(ticket.owner(), ticket.id())) {
            throw new IllegalStateException("带练播种已成交但试用原号未核清。");
        }
        if (receipt.isPresent() && !paid && !ticket.replacedBy(receipt.orElseThrow(), breeding)
                || outcome != null && paid != (outcome == Outcome.COMMITTED)
                || ticket.settled() != 0 && paid != (ticket.settled() > 0)) {
            throw new IllegalStateException("噬元种种取凭证与同号玩家成交记录不符。");
        }
        var pos = ticket.position();
        var result = new CompletableFuture<CompletionStage<Outcome>>();
        execution.runAtBlock(pos, soil -> {
            long time = ticket.settled() == 0 ? System.currentTimeMillis() : Math.abs(ticket.settled());
            var after = paid ? ticket.after(breeding, time) : ticket.before();
            if (!matches(soil, ticket, ticket.settled() == 0 ? ticket.before() : after)
                    || MARKER.read(soil.getChunk(), pos).filter(marker::equals).isEmpty()) {
                throw new IllegalStateException("噬元种原田、上格或种取待办已变化。");
            }
            var settled = ticket.payload() + "|" + (paid ? time : -time);
            if (ticket.settled() == 0) {
                if (paid) {
                    field.state.write(soil, ticket.field(), after);
                }
                MARKER.write(soil.getChunk(), pos, settled);
            }
            result.complete(persistence.checkpointPair(pos, ticket.field(), null, soil.getRelative(BlockFace.UP).getType(),
                    field.state.field(ticket.field()), after, MARKER, settled).thenCompose(proved -> {
                if (!proved) {
                    return completedFuture(Outcome.UNCERTAIN);
                }
                return execution.runAtBlock(pos, current -> {
                    if (!matches(current, ticket, after) || MARKER.read(current.getChunk(), pos).filter(settled::equals).isEmpty()) {
                        throw new IllegalStateException("噬元种种取结案后像已变化。");
                    }
                    MARKER.remove(current.getChunk(), pos);
                    field.rackChanged(current, ticket.field());
                }).thenApply(ignored -> paid ? Outcome.COMMITTED : outcome == Outcome.FULL ? Outcome.FULL : Outcome.REJECTED);
            }));
        }).whenComplete((ignored, failure) -> {
            if (failure != null) {
                result.completeExceptionally(failure);
            }
        });
        return result.thenCompose(stage -> stage);
    }

    /** 不把普通株为空等同于可用空田。上格必须是真正空气，且没有另一条方块记录。 */
    private boolean matches(Block soil, ElementTicket ticket, byte[] bytes) {
        if (soil.getType() != Material.FARMLAND || !ticket.position().equals(FoliaBlockPosition.capture(soil))
                || blocks.find(soil).filter(ticket.field()::equals).isEmpty()
                || !Arrays.equals(field.state.read(soil, ticket.field()).orElse(null), bytes)
                || CropField.HARVEST.read(soil.getChunk(), ticket.position()).isPresent()
                || CropRackTicket.pending(soil) || CropField.pollenPending(soil)
                || ElementWork.pending(soil) || ElementDebit.pending(soil)) {
            return false;
        }
        var upper = soil.getRelative(BlockFace.UP);
        return upper.getType().isAir() && blocks.find(upper).isEmpty();
    }

    /** 卸载留下凭证供复载核对，矛盾与存盘错误须留证且不得误报停服排空成功。 */
    private void finish(ElementTicket ticket, CompletableFuture<Outcome> result, @Nullable Outcome outcome,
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
            result.complete(outcome == null ? Outcome.UNCERTAIN : outcome);
        } else {
            logger.error("育种田", "噬元种种取待核，操作号 " + ticket.id(), cause);
            result.completeExceptionally(cause);
        }
    }
}
