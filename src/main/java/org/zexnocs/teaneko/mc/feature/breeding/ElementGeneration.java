package org.zexnocs.teaneko.mc.feature.breeding;

import lombok.RequiredArgsConstructor;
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
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementPractice.Status;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementWork.MARKER;

/**
 * 持区确认后一次冻结原株。双亲共用一份换物回执，解种与续养试用查本人的原号，
 * 同株换存只认已落田的结案标。每列独立续证，绝不依赖另一列尚未被玩家使用。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@RequiredArgsConstructor
@TeaNekoInitializer(dependsOn = {FoliaStorageService.class, FoliaBlockService.class, FoliaPlayerDirectory.class})
final class ElementGeneration implements ITeaNekoInitializer {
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
    private final PollenLoans loans;
    private final ElementSupply supply;
    private final ElementPractice practice;
    private final Map<FoliaBlockPosition, CompletableFuture<Outcome>> active = new HashMap<>();
    private final CompletableFuture<Void> started = new CompletableFuture<>();
    private volatile boolean accepting;
    private @Nullable Throwable failed;

    /** {@inheritDoc} */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (storage.available() && FoliaPlacementCost.class.getClassLoader() == FoliaRefillGuard.class.getClassLoader()) {
            new FoliaRefillGuard(MARKER.field(), ElementWork.PREFIX, true).register();
            storage.registerDrain(ElementGeneration.class, this::drain,
                    () -> logger.info("育种田", "已受理的传代与单株结算已结束。"));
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

    /** 确认时方抽取一次。两份原文写完才排正式检查点，原架只承担资格校验。 */
    CompletionStage<Outcome> confirm(Player player, ElementPairing.Quote shown, Map<Integer, ItemStack> costs) {
        var owner = player.getUniqueId();
        var choice = shown.choice();
        var rack = choice.rack();
        var rules = breeding.snapshot();
        var status = practice.status(owner);
        var center = local(player, rack.soil());
        if (!accepting || !exchange.ready() || status == Status.BUSY || !owner.equals(choice.main().owner())
                || !shown.equals(ElementPairing.quote(choice)) || center == null || field.borrowing(rack)
                || !rack.equals(field.emptyRack(player, center, System.currentTimeMillis()))) {
            return completedFuture(Outcome.REJECTED);
        }
        var payment = new HashMap<Integer, ItemStack>();
        int total = 0;
        for (var entry : costs.entrySet()) {
            var cost = entry.getValue();
            int slot = entry.getKey();
            if (slot < 0 || slot >= 36 || cost.isEmpty() || cost.getAmount() > cost.getMaxStackSize()
                    || items.keyOf(cost).filter(CropSamples.AMBER::equals).isEmpty()
                    || !cost.equals(player.getInventory().getItem(slot))) {
                return completedFuture(Outcome.REJECTED);
            }
            payment.put(slot, cost.clone());
            total += cost.getAmount();
        }
        if (total < shown.cost()) {
            return completedFuture(Outcome.REJECTED);
        }
        var key = UUID.randomUUID();
        var main = local(player, choice.main().soil());
        var mate = local(player, choice.mate().soil());
        if (main == null || mate == null) {
            return completedFuture(Outcome.REJECTED);
        }
        var a = parent(player, main, choice.main(), choice.mainOut(), key, status == Status.LEARNED);
        var b = parent(player, mate, choice.mate(), choice.mateOut(), key, status == Status.LEARNED);
        if (a == null || b == null || rules != breeding.snapshot()) {
            return completedFuture(Outcome.REJECTED);
        }
        var child = ElementPairing.resolve(shown, key, ThreadLocalRandom.current()).child();
        boolean learn = choice.main().plant().learns(owner, choice.mainOut())
                || choice.mate().plant().learns(owner, choice.mateOut());
        var receipt = ElementWork.CHILD + key + "|" + owner + "|" + shown.cost() + "|" + a.digest() + "|"
                + b.digest() + "|" + (learn ? "1" : "0") + "|" + rules.config().rulesSha256() + "|"
                + Base64.getEncoder().encodeToString(CropData.element(child));
        var first = new ElementWork(key, owner, a, receipt, 0);
        var second = new ElementWork(key, owner, b, receipt, 0);
        var ticket = ElementSeedItem.create(items, labels, breeding, key, child);
        var actor = players.referenceOf(player);
        var columns = List.of(first, second);
        var result = new CompletableFuture<Outcome>();
        var rackId = rack.rack().instanceId();
        if (field.cultivating.putIfAbsent(rackId, rack) != null) {
            return completedFuture(Outcome.REJECTED);
        }
        if (!acquire(columns, result)) {
            field.cultivating.remove(rackId, rack);
            return completedFuture(Outcome.REJECTED);
        }
        try {
            var left = reserve(main, first);
            var right = reserve(mate, second);
            CompletionStage<List<ElementWork>> proof;
            if (a.position().chunkX() == b.position().chunkX() && a.position().chunkZ() == b.position().chunkZ()) {
                proof = persistence.checkpointPair(left, right).thenApply(ok -> ok ? columns : List.of());
            } else {
                proof = checkpoint(left).thenCombine(checkpoint(right), (x, y) -> {
                    if (x && y) {
                        return columns;
                    }
                    return x ? List.of(first) : y ? List.of(second) : List.of();
                });
            }
            proof.thenCompose(proved -> {
                if (proved.isEmpty()) {
                    return completedFuture(Outcome.UNCERTAIN);
                }
                if (proved.size() == 1) {
                    // 另一块在取得检查点前已卸载，绝不进入付款。已证列自行回读撤单，不等邻块再加载。
                    return reconcile(proved, Outcome.REJECTED).thenApply(ignored -> Outcome.UNCERTAIN);
                }
                return pay(actor, choice, rules, status, columns, payment, shown.cost(), ticket)
                        .thenCompose(outcome -> reconcile(columns, outcome));
            }).whenComplete((outcome, failure) -> {
                if (outcome == Outcome.COMMITTED) {
                    field.claimed(rack);
                }
                field.cultivating.remove(rackId, rack);
                finish(columns, result, outcome, failure);
            });
        } catch (RuntimeException failure) {
            field.cultivating.remove(rackId, rack);
            finish(columns, result, null, failure);
        }
        return result.minimalCompletionStage();
    }

    private ElementWork.@Nullable Site parent(Player player, Block soil, ElementPairing.Parent parent,
                                               Map<String, Integer> out, UUID id, boolean learned) {
        if (field.epoch(parent.field()) != parent.epoch()
                || !available(player, soil, parent.field(), parent.plant())) {
            return null;
        }
        var env = ElementEnvironment.capture(soil, parent.plant().origin());
        if (env == null) {
            return null;
        }
        var next = parent.plant().retire(parent.owner(), id, out, learned).start(0, env, breeding);
        return new ElementWork.Site(parent.soil(), parent.field(), field.state.read(soil, parent.field()).orElseThrow(), next);
    }

    /** 只在玩家域核实原连接、已加载的原列及普通到期。保护中两列只豁免本笔同文预留。 */
    private CompletionStage<Outcome> pay(FoliaOnlinePlayerRef actor, ElementPairing.Choice choice, HybridSnapshot rules,
                                         Status status, List<ElementWork> columns, Map<Integer, ItemStack> costs,
                                         int count, ItemStack output) {
        var claimed = new AtomicBoolean();
        return execution.<CompletionStage<Outcome>>supplyForPlayer(actor, player -> {
            if (!claimed.compareAndSet(false, true)) {
                return completedFuture(Outcome.REJECTED);
            }
            var first = columns.getFirst();
            var rack = choice.rack();
            Predicate<Player> allowed = current -> {
                var center = local(current, rack.soil());
                if (center == null || practice.status(first.owner()) != status || rules != breeding.snapshot()
                        || !reserved(current, first, choice.main().epoch())
                        || !reserved(current, columns.getLast(), choice.mate().epoch())
                        || !rack.equals(field.cultivating.get(rack.rack().instanceId())) || field.borrowing(rack)) {
                    return false;
                }
                return rack.equals(field.emptyRack(current, center, System.currentTimeMillis(), soil -> {
                    var pos = FoliaBlockPosition.capture(soil);
                    return pos.equals(choice.main().soil()) || pos.equals(choice.mate().soil());
                }));
            };
            if (!allowed.test(player)) {
                return completedFuture(Outcome.REJECTED);
            }
            // 只在原号实际成交时认这个开轮时刻。两田分开重载也取同一值，等待预留回读不计入休养。
            return exchange.exchange(player, actor, first.id(), first.receipt() + "|" + System.currentTimeMillis(),
                    costs, count, output, allowed);
        }).exceptionally(failure -> {
            if (TaskFuture.unwrapException(failure) instanceof CancellationException) {
                return completedFuture(claimed.compareAndSet(false, true) ? Outcome.REJECTED : Outcome.UNCERTAIN);
            }
            throw new CompletionException(failure);
        }).thenCompose(stage -> stage);
    }

    private static @Nullable Block local(Player player, FoliaBlockPosition pos) {
        var world = player.getWorld();
        return world.getUID().equals(pos.worldId()) && Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                && world.isChunkLoaded(pos.chunkX(), pos.chunkZ()) ? world.getBlockAt(pos.x(), pos.y(), pos.z()) : null;
    }

    private boolean available(Player player, Block soil, FoliaBlockInstance instance, ElementPlant before) {
        var owner = player.getUniqueId();
        var id = before.origin().plantId();
        if (!accepting || !exchange.ready() || !before.mature() || !CropField.reachable(player, soil)
                || !instance.type().equals(NekoCrops.FIELD) || instance.carrier() != Material.FARMLAND
                || soil.getType() != Material.FARMLAND || blocks.find(soil).filter(instance::equals).isEmpty()
                || field.busy(soil, instance) || loans.active(id) || supply.bound(soil, instance, owner, id)) {
            return false;
        }
        var plot = field.current(soil, instance, System.currentTimeMillis());
        var upper = soil.getRelative(BlockFace.UP);
        return owner.equals(plot.owner()) && before.equals(plot.element()) && upper.getType().isAir()
                && blocks.find(upper).isEmpty();
    }

    private boolean reserved(Player player, ElementWork work, long epoch) {
        var site = work.site();
        var soil = local(player, site.position());
        if (!accepting || soil == null || !work.owner().equals(player.getUniqueId())
                || !CropField.reachable(player, soil) || field.epoch(site.field()) != epoch
                || !matches(soil, work, site.before())) {
            return false;
        }
        var original = CropData.field(site.before(), breeding, 0).element();
        if (original == null || loans.active(original.origin().plantId())
                || supply.bound(soil, site.field(), work.owner(), original.origin().plantId())) {
            return false;
        }
        var next = site.next();
        return next == null || next.running() == null
                || next.running().environment().equals(ElementEnvironment.capture(soil, next.origin()));
    }

    /** 同株成交只写原田，整份实存和留量同时替换。 */
    CompletionStage<Outcome> change(Player player, Block soil, FoliaBlockInstance instance, ElementPlant before,
                                     ElementPlant after) {
        if (!available(player, soil, instance, before) || before.equals(after)
                || !before.withStock(after.stock()).equals(after)) {
            return completedFuture(Outcome.REJECTED);
        }
        return single(player, soil, instance, before, after, false);
    }

    /** 解种预留本株，正式记录写成后才清空，已待学或已会不再舍株。 */
    CompletionStage<Outcome> sacrifice(Player player, Block soil, FoliaBlockInstance instance, ElementPlant before) {
        var owner = player.getUniqueId();
        if (!available(player, soil, instance, before) || !before.canTeach(owner) || practice.status(owner) != Status.NONE) {
            return completedFuture(Outcome.REJECTED);
        }
        return single(player, soil, instance, before, null, true);
    }

    /** 续养只有待学且带试用时需要联动本人记录，其余开段直接持久化原田。 */
    CompletionStage<Outcome> renew(Player player, Block soil, FoliaBlockInstance instance, ElementPlant before,
                                    boolean train) {
        var owner = player.getUniqueId();
        var status = practice.status(owner);
        if (before.full() || !available(player, soil, instance, before)
                || train && (status == Status.NONE || status == Status.BUSY)) {
            return completedFuture(Outcome.REJECTED);
        }
        var env = ElementEnvironment.capture(soil, before.origin());
        if (env == null) {
            return completedFuture(Outcome.REJECTED);
        }
        boolean trial = train && status == Status.TRIAL;
        var after = before.start(0, env, breeding, owner, train && status != Status.LEARNED,
                trial || train && status == Status.LEARNED, null);
        return single(player, soil, instance, before, after, trial);
    }

    private CompletionStage<Outcome> single(Player player, Block soil, FoliaBlockInstance instance, ElementPlant before,
                                             @Nullable ElementPlant after, boolean lesson) {
        var pos = FoliaBlockPosition.capture(soil);
        var owner = player.getUniqueId();
        var site = new ElementWork.Site(pos, instance, field.state.read(soil, instance).orElseThrow(), after);
        var work = new ElementWork(UUID.randomUUID(), owner, site, (after == null ? "teach|" : "change|") + site.digest(),
                lesson ? 0 : System.currentTimeMillis());
        var columns = List.of(work);
        var result = new CompletableFuture<Outcome>();
        if (!acquire(columns, result)) {
            return completedFuture(Outcome.REJECTED);
        }
        try {
            if (!lesson) {
                var marker = work.encode(work.settled());
                var bytes = work.result(breeding, work.settled());
                MARKER.write(soil.getChunk(), pos, marker);
                field.state.write(soil, instance, bytes);
                verify(soil, work, bytes, work.settled()).whenComplete((proved, failure) ->
                        finish(columns, result, Boolean.TRUE.equals(proved) ? Outcome.COMMITTED : Outcome.UNCERTAIN, failure));
            } else {
                var actor = players.referenceOf(player);
                long epoch = field.epoch(instance);
                checkpoint(reserve(soil, work)).thenCompose(proved -> {
                    if (!proved) {
                        return completedFuture(Outcome.UNCERTAIN);
                    }
                    return execution.supplyForPlayer(actor, current -> reserved(current, work, epoch))
                            .exceptionally(error -> {
                                if (TaskFuture.unwrapException(error) instanceof CancellationException) {
                                    return false;
                                }
                                throw new CompletionException(error);
                            }).thenCompose(ok -> {
                                if (!ok) {
                                    return completedFuture(false);
                                }
                                return after == null ? practice.teach(owner, work.id(), before.origin().plantId())
                                        : practice.consume(owner, work.id());
                            }).thenCompose(done -> reconcile(columns, done ? Outcome.COMMITTED : Outcome.REJECTED));
                }).whenComplete((outcome, failure) -> finish(columns, result, outcome, failure));
            }
        } catch (RuntimeException failure) {
            finish(columns, result, null, failure);
        }
        return result.minimalCompletionStage();
    }

    /** 关入口与占用全部原列共用短锁，不持锁等待玩家或区块。 */
    private synchronized boolean acquire(List<ElementWork> columns, CompletableFuture<Outcome> result) {
        if (!accepting || columns.stream().anyMatch(work -> active.containsKey(work.site().position()))) {
            return false;
        }
        columns.forEach(work -> active.put(work.site().position(), result));
        return true;
    }

    private FoliaBlockPersistence.Column reserve(Block soil, ElementWork work) {
        var site = work.site();
        var marker = work.encode(0);
        MARKER.write(soil.getChunk(), site.position(), marker);
        blocks.cancelWake(soil, site.field());
        return new FoliaBlockPersistence.Column(site.position(), site.field(), null, soil.getRelative(BlockFace.UP).getType(),
                field.state.field(site.field()), site.before(), MARKER, marker);
    }

    private CompletionStage<Boolean> checkpoint(FoliaBlockPersistence.Column column) {
        return persistence.checkpointPair(column.position(), column.lower(), column.upper(), column.upperCarrier(),
                column.state(), column.bytes(), column.marker(), column.value());
    }

    /** 复载从本列原文核账。现场尚在处理时须等旧操作结束再看当前标记。 */
    void recover(Block soil, FoliaBlockInstance instance) {
        var pos = FoliaBlockPosition.capture(soil);
        var marker = MARKER.read(soil.getChunk(), pos).orElseThrow();
        var work = ElementWork.parse(pos, instance, marker, breeding);
        started.thenCompose(ignored -> practice.restored()).whenComplete((ignored, failure) -> {
            if (failure != null) {
                logger.error("育种田", "结算索引未就绪，保留噬元种待办 " + work.id(), failure);
                return;
            }
            var columns = List.of(work);
            var result = new CompletableFuture<Outcome>();
            CompletableFuture<Outcome> previous;
            synchronized (this) {
                if (!accepting || !exchange.ready()) {
                    return;
                }
                previous = active.putIfAbsent(pos, result);
            }
            if (previous != null) {
                previous.thenRun(() -> execution.runAtBlock(pos, current -> {
                    if (blocks.find(current).filter(instance::equals).isPresent() && ElementWork.pending(current)) {
                        recover(current, instance);
                    }
                }));
                return;
            }
            try {
                reconcile(columns, null).whenComplete((outcome, error) -> finish(columns, result, outcome, error));
            } catch (RuntimeException error) {
                finish(columns, result, null, error);
            }
        });
    }

    /** 只凭已恢复的原号认账。已成交两亲各按本列后像复核，不再查另一列的现状。 */
    private CompletionStage<Outcome> reconcile(List<ElementWork> columns, @Nullable Outcome known) {
        var work = columns.getFirst();
        var owner = work.owner();
        if (known == Outcome.UNCERTAIN || known == null && !exchange.ready()) {
            return completedFuture(Outcome.UNCERTAIN);
        }
        boolean paid;
        boolean learn = false;
        long time = System.currentTimeMillis();
        if (work.pair()) {
            if (exchange.pending(work.id())) {
                return completedFuture(Outcome.UNCERTAIN);
            }
            var receipt = exchange.committed(work.id()).orElse(null);
            paid = receipt != null;
            if (receipt != null) {
                var prefix = work.receipt() + "|";
                if (!receipt.startsWith(prefix)) {
                    throw new IllegalStateException("子粒原号对应另一份成交依据。");
                }
                time = Long.parseLong(receipt.substring(prefix.length()));
                if (time <= 0 || work.settled() > 0 && time != work.settled()) {
                    throw new IllegalStateException("原田和子粒成交原文不一致。");
                }
                learn = work.receipt().split("\\|", -1)[6].equals("1");
            }
        } else if (work.site().next() == null) {
            paid = practice.taught(owner, work.id());
        } else if (work.site().next().running() != null && work.site().next().history().practice()
                && work.site().next().history().trial()) {
            paid = practice.consumed(owner, work.id());
        } else {
            if (work.settled() <= 0) {
                throw new IllegalStateException("单株改存缺少原田成交后像。");
            }
            paid = true;
        }
        if (known != null && paid != (known == Outcome.COMMITTED) || work.settled() != 0 && paid != (work.settled() > 0)) {
            throw new IllegalStateException("原田待办与同号结算状态不一致。");
        }
        long decision = work.settled() == 0 ? paid ? time : -time : work.settled();
        var lesson = learn && practice.status(owner) != Status.LEARNED
                ? practice.learn(owner, work.id()) : completedFuture(true);
        return lesson.thenCompose(recorded -> {
            if (!recorded && practice.status(owner) != Status.LEARNED) {
                return completedFuture(Outcome.UNCERTAIN);
            }
            var completed = settle(work, decision);
            if (columns.size() == 2) {
                completed = completed.thenCombine(settle(columns.getLast(), decision), (x, y) -> x && y);
            }
            return completed.thenApply(proved -> !proved ? Outcome.UNCERTAIN
                    : paid ? Outcome.COMMITTED : known == Outcome.FULL ? Outcome.FULL : Outcome.REJECTED);
        });
    }

    private CompletionStage<Boolean> settle(ElementWork work, long decision) {
        var site = work.site();
        var result = new CompletableFuture<CompletionStage<Boolean>>();
        execution.runAtBlock(site.position(), soil -> {
            var bytes = work.result(breeding, decision);
            if (!matches(soil, work, work.settled() == 0 ? site.before() : bytes)) {
                throw new IllegalStateException("噬元种结算时原列或待办已变化。");
            }
            if (work.settled() == 0) {
                if (decision > 0) {
                    field.state.write(soil, site.field(), bytes);
                }
                MARKER.write(soil.getChunk(), site.position(), work.encode(decision));
            }
            result.complete(verify(soil, work, bytes, decision));
        }).whenComplete((ignored, failure) -> {
            if (failure != null) {
                result.completeExceptionally(failure);
            }
        });
        return result.thenCompose(stage -> stage);
    }

    private boolean matches(Block soil, ElementWork work, byte[] bytes) {
        var site = work.site();
        var pos = site.position();
        var upper = soil.getRelative(BlockFace.UP);
        return soil.getType() == Material.FARMLAND && pos.equals(FoliaBlockPosition.capture(soil))
                && blocks.find(soil).filter(site.field()::equals).isPresent()
                && upper.getType().isAir() && blocks.find(upper).isEmpty()
                && MARKER.read(soil.getChunk(), pos).filter(work.encode(work.settled())::equals).isPresent()
                && Arrays.equals(bytes, field.state.read(soil, site.field()).orElse(null))
                && !CropRackTicket.pending(soil) && !CropField.pollenPending(soil) && !ElementTicket.pending(soil)
                && !ElementDebit.pending(soil) && CropField.HARVEST.read(soil.getChunk(), pos).isEmpty();
    }

    /** 正式回读结案标和完整后像，回持区再验相同原文才解除保护。 */
    private CompletionStage<Boolean> verify(Block soil, ElementWork work, byte[] bytes, long decision) {
        var site = work.site();
        var settled = new ElementWork(work.id(), work.owner(), site, work.receipt(), decision);
        return persistence.checkpointPair(site.position(), site.field(), null, soil.getRelative(BlockFace.UP).getType(),
                field.state.field(site.field()), bytes, MARKER, work.encode(decision)).thenCompose(proved -> {
            if (!proved) {
                return completedFuture(false);
            }
            return execution.runAtBlock(site.position(), current -> {
                if (!matches(current, settled, bytes)) {
                    throw new IllegalStateException("噬元种原田结案后像已变化。");
                }
                MARKER.remove(current.getChunk(), site.position());
                field.rackChanged(current, site.field());
            }).thenApply(ignored -> true);
        });
    }

    private void finish(List<ElementWork> columns, CompletableFuture<Outcome> result, @Nullable Outcome outcome,
                        @Nullable Throwable failure) {
        var cause = failure == null ? null : TaskFuture.unwrapException(failure);
        boolean interrupted = cause instanceof CancellationException;
        synchronized (this) {
            columns.forEach(work -> active.remove(work.site().position(), result));
            if (cause != null && !interrupted) {
                failed = cause;
            }
        }
        if (cause == null || interrupted) {
            result.complete(outcome == null ? Outcome.UNCERTAIN : outcome);
        } else {
            logger.error("育种田", "噬元种待办未核清，保留原号 " + columns.getFirst().id(), cause);
            result.completeExceptionally(cause);
        }
    }
}
