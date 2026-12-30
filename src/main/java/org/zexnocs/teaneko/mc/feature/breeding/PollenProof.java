package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence.Column;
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

import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.breeding.CropField.POLLEN;

/**
 * 借粉出苗和扣风共用一张区块票。两处保留同一份完整原文，正式回读前田与正上格都受保护。
 * 已确定的子株不再依赖玩家连接，复载只认同号两份前像或两份后像。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaStorageService.class, FoliaBlockService.class})
final class PollenProof implements ITeaNekoInitializer {
    private static final String PREFIX = "pollen1|";
    private final CropField field;
    private final CropBreeding breeding;
    private final FoliaBlockService blocks;
    private final FoliaBlockPersistence persistence;
    private final FoliaExecutionService execution;
    private final FoliaStorageService storage;
    private final ILogger logger;
    private final CompletableFuture<Void> started = new CompletableFuture<>();
    private final Map<UUID, CompletableFuture<Boolean>> active = new HashMap<>();
    private volatile boolean accepting;
    private volatile boolean closed;
    private @Nullable Throwable failed;

    PollenProof(CropField field, CropBreeding breeding, FoliaBlockService blocks,
                FoliaBlockPersistence persistence, FoliaExecutionService execution,
                FoliaStorageService storage, ILogger logger) {
        this.field = field;
        this.breeding = breeding;
        this.blocks = blocks;
        this.persistence = persistence;
        this.execution = execution;
        this.storage = storage;
        this.logger = logger;
    }

    /** 保护声明随引导保留，停用后未结案的田块仍须隔离。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (storage.available() && FoliaPlacementCost.class.getClassLoader() == FoliaRefillGuard.class.getClassLoader()) {
            new FoliaRefillGuard(POLLEN.field(), PREFIX, true).register();
            storage.registerDrain(PollenProof.class, this::drain, () ->
                    logger.info("育种田", "借粉出苗与扣风的联合回读已结束。"));
            accepting = true;
        }
        started.complete(null);
    }

    private synchronized CompletionStage<Void> drain() {
        accepting = false;
        var pending = CompletableFuture.allOf(active.values().toArray(CompletableFuture[]::new));
        return failed == null ? pending : CompletableFuture.allOf(pending, CompletableFuture.failedFuture(failed));
    }

    /** 停止接收新票，未清标的两田由下次载入按原号复核。 */
    @Override
    public synchronized void close() {
        accepting = false;
        closed = true;
        started.cancel(false);
        active.values().forEach(result -> result.complete(false));
        active.clear();
    }

    boolean ready() {
        return accepting;
    }

    /**
     * 同一轮操作的两套田块字节只在本类内创建和读取，交给平台时由检查点复制。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Site(FoliaBlockPosition pos, FoliaBlockInstance lower, @Nullable FoliaBlockInstance upper,
                        Material carrier, byte[] before, byte[] after) {
        /** 冷核时只能在本次已持有的区块内取另一处，不触发区块加载。 */
        Block block(Block anchor) {
            return anchor.getChunk().getBlock(pos.x() & 15, pos.y(), pos.z() & 15);
        }
    }

    /**
     * 同高的两处共用世界与高度，原文保留两田、目标架及原株田上方的实际空气类型。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Ticket(UUID id, Site target, Site source) {
        Ticket {
            var a = target.pos();
            var b = source.pos();
            if (!a.worldId().equals(b.worldId()) || a.chunkX() != b.chunkX() || a.chunkZ() != b.chunkZ()
                    || a.y() != b.y() || Math.max(Math.abs(a.x() - b.x()), Math.abs(a.z() - b.z())) != 1
                    || target.lower().equals(source.lower()) || !source.carrier().isAir()
                    || target.carrier() != Material.LIGHT && target.carrier() != Material.OAK_FENCE_GATE) {
                throw new IllegalArgumentException("借粉需要同块相邻的目标架和上方净空的原株田。");
            }
        }

        String marker() {
            var a = target.pos();
            var b = source.pos();
            var encoder = Base64.getEncoder();
            return PREFIX + id + "|" + a.worldId() + "|" + a.x() + "|" + a.y() + "|" + a.z()
                    + "|" + target.lower().instanceId() + "|" + Objects.requireNonNull(target.upper()).instanceId()
                    + "|" + target.carrier() + "|" + b.x() + "|" + b.z() + "|" + source.lower().instanceId()
                    + "|" + source.carrier() + "|" + encoder.encodeToString(target.before())
                    + "|" + encoder.encodeToString(target.after()) + "|" + encoder.encodeToString(source.before())
                    + "|" + encoder.encodeToString(source.after());
        }

        /** 只允许这两田中的一个原实例发起恢复，避免任意标记借用别处的已成交票。 */
        static Ticket parse(String marker, FoliaBlockPosition pos, FoliaBlockInstance instance) {
            var parts = marker.split("\\|", -1);
            if (!marker.startsWith(PREFIX) || parts.length != 17 || !parts[2].equals(pos.worldId().toString())) {
                throw new IllegalArgumentException("借粉待办版本、世界或字段不符。");
            }
            int y = Integer.parseInt(parts[4]);
            var a = new FoliaBlockPosition(pos.worldId(), Integer.parseInt(parts[3]), y, Integer.parseInt(parts[5]));
            var b = new FoliaBlockPosition(pos.worldId(), Integer.parseInt(parts[9]), y, Integer.parseInt(parts[10]));
            var rack = new FoliaBlockInstance(NekoCrops.RACK, UUID.fromString(parts[7]), Material.valueOf(parts[8]));
            var decoder = Base64.getDecoder();
            var target = new Site(a, new FoliaBlockInstance(NekoCrops.FIELD, UUID.fromString(parts[6]), Material.FARMLAND),
                    rack, rack.carrier(), decoder.decode(parts[13]), decoder.decode(parts[14]));
            var source = new Site(b, new FoliaBlockInstance(NekoCrops.FIELD, UUID.fromString(parts[11]), Material.FARMLAND),
                    null, Material.valueOf(parts[12]), decoder.decode(parts[15]), decoder.decode(parts[16]));
            var ticket = new Ticket(UUID.fromString(parts[1]), target, source);
            if (!marker.equals(ticket.marker()) || !(pos.equals(a) && instance.equals(target.lower())
                    || pos.equals(b) && instance.equals(source.lower()))) {
                throw new IllegalArgumentException("借粉原文与所在田块不符。");
            }
            return ticket;
        }
    }

    /** 两田的唯一变化必须是空架得到确定子株，原成熟株按同一修订扣一次风。 */
    private static void validate(CropFieldState before, CropFieldState after,
                                 CropFieldState sourceBefore, CropFieldState sourceAfter) {
        var child = after.plant();
        var plant = sourceBefore.element();
        var remaining = sourceAfter.element();
        if (!before.supported() || before.plant() != null || child == null || child.pedigree() == null
                || child.pedigree().first().fieldId() == null || !before.planted(child).equals(after)
                || plant == null || remaining == null || !plant.mature()) {
            throw new IllegalArgumentException("借粉缺少空架、确定子株或成熟供能株。");
        }
        var cost = plant.stored().getFirst().subtract(remaining.stored().getFirst());
        if (cost.signum() <= 0 || !sourceBefore.planted(sourceBefore.owner(), plant.spendWind(cost)).equals(sourceAfter)) {
            throw new IllegalArgumentException("借粉供能株的身份、修订或扣风结果不符。");
        }
    }

    /** 在调用方完成最终验权的同一持区栈登记并双写。只有尚未写入的拒绝返回假。 */
    CompletionStage<Boolean> commit(Block target, EmptyRack rack, CropFieldState before, CropFieldState after,
                                    Block source, FoliaBlockInstance sourceField, CropFieldState sourceBefore,
                                    CropFieldState sourceAfter) {
        var pos = FoliaBlockPosition.capture(source);
        if (!ready() || !rack.soil().equals(FoliaBlockPosition.capture(target))
                || !rack.soil().worldId().equals(pos.worldId()) || rack.soil().chunkX() != pos.chunkX()
                || rack.soil().chunkZ() != pos.chunkZ()) {
            return completedFuture(false);
        }
        validate(before, after, sourceBefore, sourceAfter);
        var a = new Site(rack.soil(), rack.field(), rack.rack(), rack.rack().carrier(),
                CropData.field(before), CropData.field(after));
        var b = new Site(pos, sourceField, null, source.getRelative(BlockFace.UP).getType(),
                CropData.field(sourceBefore), CropData.field(sourceAfter));
        var ticket = new Ticket(UUID.randomUUID(), a, b);
        var marker = ticket.marker();
        if (marker.length() > 65_535 || rack.emptySince() != before.emptySince()
                || !matches(target, a, a.before(), null) || !matches(source, b, b.before(), null)) {
            return completedFuture(false);
        }
        var result = new CompletableFuture<Boolean>();
        synchronized (this) {
            if (!ready() || active.putIfAbsent(ticket.id(), result) != null) {
                return completedFuture(false);
            }
        }
        try {
            try {
                POLLEN.write(target.getChunk(), a.pos(), marker);
                POLLEN.write(source.getChunk(), b.pos(), marker);
                field.state.write(target, a.lower(), a.after());
                field.state.write(source, b.lower(), b.after());
            } catch (RuntimeException failure) {
                rollback(target, source, ticket, marker, failure);
                throw failure;
            }
            field.claimed(rack);
            prove(ticket, marker, true, result);
        } catch (RuntimeException failure) {
            finish(ticket.id(), result, failure);
        }
        return result.thenApply(complete -> {
            if (!complete) {
                throw new CancellationException("借粉两田已卸载，保留同号待核。");
            }
            return true;
        });
    }

    /** 持区复核上下格和原始字段，拒绝其他待办以及同位置的替代实例。 */
    private boolean matches(Block soil, Site site, byte[] bytes, @Nullable String marker) {
        var upper = soil.getRelative(BlockFace.UP);
        return site.pos().equals(FoliaBlockPosition.capture(soil)) && soil.getType() == site.lower().carrier()
                && blocks.find(soil).filter(site.lower()::equals).isPresent()
                && upper.getType() == site.carrier() && Objects.equals(site.upper(), blocks.find(upper).orElse(null))
                && Arrays.equals(bytes, field.state.read(soil, site.lower()).orElse(null))
                && Objects.equals(marker, POLLEN.read(soil.getChunk(), site.pos()).orElse(null))
                && !CropRackTicket.pending(soil) && !ElementTicket.pending(soil)
                && CropField.HARVEST.read(soil.getChunk(), site.pos()).isEmpty();
    }

    /** 只在首次同步写入未完成时退回原字节。两处均证实恢复后才能撤下保护。 */
    private void rollback(Block target, Block source, Ticket ticket, String marker, RuntimeException failure) {
        var a = ticket.target();
        var b = ticket.source();
        for (var site : new Site[]{a, b}) {
            var soil = site == a ? target : source;
            try {
                if (!Arrays.equals(site.before(), field.state.read(soil, site.lower()).orElse(null))) {
                    field.state.write(soil, site.lower(), site.before());
                }
            } catch (RuntimeException error) {
                failure.addSuppressed(error);
            }
        }
        try {
            var left = POLLEN.read(target.getChunk(), a.pos()).orElse(null);
            var right = POLLEN.read(source.getChunk(), b.pos()).orElse(null);
            if ((left == null || marker.equals(left)) && (right == null || marker.equals(right))
                    && matches(target, a, a.before(), left) && matches(source, b, b.before(), right)) {
                clear(target, ticket, marker);
            }
        } catch (RuntimeException error) {
            failure.addSuppressed(error);
        }
    }

    /** 两处标记作为同一对撤除，清标中断时恢复同号保护。 */
    private static void clear(Block target, Ticket ticket, String marker) {
        var chunk = target.getChunk();
        try {
            POLLEN.remove(chunk, ticket.target().pos());
            POLLEN.remove(chunk, ticket.source().pos());
        } catch (RuntimeException failure) {
            for (var site : new Site[]{ticket.target(), ticket.source()}) {
                try {
                    POLLEN.write(chunk, site.pos(), marker);
                } catch (RuntimeException restore) {
                    failure.addSuppressed(restore);
                }
            }
            throw failure;
        }
    }

    /** 两田均会收到载入回调。同号只交一张票，迟到的旧回调不得重放写入。 */
    void recover(Block soil, FoliaBlockInstance instance) {
        var pos = FoliaBlockPosition.capture(soil);
        var marker = POLLEN.read(soil.getChunk(), pos).orElseThrow();
        var ticket = Ticket.parse(marker, pos, instance);
        var result = new CompletableFuture<Boolean>();
        synchronized (this) {
            if (!started.isDone()) {
                started.thenRun(() -> revisit(pos, instance, marker));
                return;
            }
            if (!ready()) {
                return;
            }
            var previous = active.putIfAbsent(ticket.id(), result);
            if (previous != null) {
                previous.thenAccept(done -> {
                    if (!done) {
                        revisit(pos, instance, marker);
                    }
                });
                return;
            }
        }
        try {
            var a = ticket.target();
            var b = ticket.source();
            validate(CropData.field(a.before(), breeding, 0), CropData.field(a.after(), breeding, 0),
                    CropData.field(b.before(), breeding, 0), CropData.field(b.after(), breeding, 0));
            var target = a.block(soil);
            var source = b.block(soil);
            boolean updated = matches(target, a, a.after(), marker) && matches(source, b, b.after(), marker);
            if (!updated && !(matches(target, a, a.before(), marker) && matches(source, b, b.before(), marker))) {
                throw new IllegalStateException("借粉双田原号、实例或前后像不一致，保留原标。");
            }
            prove(ticket, marker, updated, result);
        } catch (RuntimeException failure) {
            finish(ticket.id(), result, failure);
        }
    }

    /** 首次装配前载入或旧票尚在退出时，等其结束后仅回到原位置检查原文。 */
    private void revisit(FoliaBlockPosition pos, FoliaBlockInstance instance, String marker) {
        if (!ready()) {
            return;
        }
        execution.runAtBlock(pos, current -> {
            if (blocks.find(current).filter(instance::equals).isPresent()
                    && POLLEN.read(current.getChunk(), pos).filter(marker::equals).isPresent()) {
                recover(current, instance);
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "恢复借粉原票失败，保留原标 " + pos, failure);
            }
        });
    }

    /** 只提交一次联合回读。归票后回原区复查两处，清标前不触发任何可用通知。 */
    private void prove(Ticket ticket, String marker, boolean updated, CompletableFuture<Boolean> result) {
        var a = ticket.target();
        var b = ticket.source();
        var left = updated ? a.after() : a.before();
        var right = updated ? b.after() : b.before();
        var first = new Column(a.pos(), a.lower(), a.upper(), a.carrier(), field.state.field(a.lower()),
                left, POLLEN, marker);
        var second = new Column(b.pos(), b.lower(), b.upper(), b.carrier(), field.state.field(b.lower()),
                right, POLLEN, marker);
        persistence.checkpointPair(first, second).thenCompose(proved -> {
            if (!proved || closed) {
                throw new CancellationException("借粉区块已卸载或本次运行已结束。");
            }
            return execution.runAtBlock(a.pos(), target -> {
                if (closed) {
                    throw new CancellationException("借粉核验已停用，保留原标。");
                }
                var source = b.block(target);
                if (!matches(target, a, left, marker) || !matches(source, b, right, marker)) {
                    throw new IllegalStateException("联合回读后借粉两田或原标已变化。");
                }
                clear(target, ticket, marker);
                try {
                    field.rackChanged(target, a.lower());
                } finally {
                    field.rackChanged(source, b.lower());
                }
            });
        }).whenComplete((ignored, failure) -> finish(ticket.id(), result, failure));
    }

    /** 卸载保留原标。其他错误连同未决票交给排空入口，不能误报正式核验完成。 */
    private void finish(UUID id, CompletableFuture<Boolean> result, @Nullable Throwable failure) {
        var cause = failure == null ? null : TaskFuture.unwrapException(failure);
        boolean unloaded = cause instanceof CancellationException;
        synchronized (this) {
            if (!active.remove(id, result)) {
                return;
            }
            if (cause != null && !unloaded) {
                failed = cause;
            }
        }
        if (cause == null || unloaded) {
            result.complete(!unloaded);
        } else {
            result.completeExceptionally(cause);
            logger.error("育种田", "借粉双田结算失败，操作号 " + id, cause);
        }
    }
}
