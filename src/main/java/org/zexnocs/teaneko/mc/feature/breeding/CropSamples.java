package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementTicket.redemption;

/**
 * 将一株的实收固定在原田。核销先于清田，玩家文件、正式回读和业务号由公共交付写者管理。
 * 观察不占田、不操作背包，未完成的领取可由另一位有权玩家重新选择。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaStorageService.class, FoliaBlockService.class, FoliaPlayerDirectory.class})
final class CropSamples implements ITeaNekoInitializer {
    static final NamespacedKey AMBER = new NamespacedKey("teaneko", "bud_amber");

    /**
     * 仅成功表示本次定收已可查看或整笔已交付。未决不允许据此补发。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    enum Result {
        OK, FULL, CHANGED, BUSY, LAST
    }

    /**
     * 物品核验后供菜单查看的来历。双亲只提供实体出生记录，不带供粉或目标向量。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    record Origin(UUID plantId, CropStrain plant, CropPedigree pedigree, CropStrain seed, long harvestedAt) {
    }

    private final CropField field;
    private final CropBreeding breeding;
    private final FoliaBlockService blocks;
    private final FoliaBlockPersistence persistence;
    private final FoliaPlayerDirectory players;
    private final FoliaStorageService storage;
    private final IFoliaPlayerExchange exchange;
    private final IFoliaItemRegistry items;
    private final CropLabels labels;
    private final ILogger logger;
    private final Set<CompletableFuture<Result>> saving = new HashSet<>();
    private @Nullable Throwable saveFailure;
    private volatile boolean accepting;

    CropSamples(CropField field, CropBreeding breeding, FoliaBlockService blocks, FoliaBlockPersistence persistence,
                FoliaPlayerDirectory players, FoliaStorageService storage, IFoliaPlayerExchange exchange,
                IFoliaItemRegistry items, CropLabels labels, ILogger logger) {
        this.field = field;
        this.breeding = breeding;
        this.blocks = blocks;
        this.persistence = persistence;
        this.players = players;
        this.storage = storage;
        this.exchange = exchange;
        this.items = items;
        this.labels = labels;
        this.logger = logger;
    }

    /** {@inheritDoc} 只为主动定收登记区块写者。普通田收仍不需要引导或同步保存。 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (storage.available()) {
            storage.registerDrain(CropSamples.class, this::drain, () ->
                    logger.info("育种田", "已受理的定收区块写入已结束。"));
            accepting = true;
        }
    }

    private synchronized CompletionStage<Void> drain() {
        accepting = false;
        var remaining = CompletableFuture.allOf(saving.toArray(CompletableFuture[]::new));
        return saveFailure == null ? remaining
                : CompletableFuture.allOf(remaining, CompletableFuture.failedFuture(saveFailure));
    }

    /** {@inheritDoc} */
    @Override
    public synchronized void close() {
        accepting = false;
    }

    /** 实际子株而非某个目标候选决定阶位。资格不从当前邻格或普通袋反推。 */
    static boolean eligible(CropPlant plant, HybridSnapshot rules, long now) {
        var birth = plant.pedigree();
        if (birth == null || plant.weedLevel() > 0 || plant.matureAt() > now) {
            return false;
        }
        var first = birth.first();
        var second = birth.second();
        var rows = rules.config().species();
        var child = rows.get(plant.strain().species());
        return first.slot() != second.slot() && !first.strain().species().equals(second.strain().species())
                && rows.containsKey(first.strain().species()) && rows.containsKey(second.strain().species())
                && child != null && child.tier() >= 1;
    }

    /**
     * 在原实体与田块同属的执行域内固定这一批，整块正式回读后才能选组。
     * 调用者在同一现场用原株随机序列提供实收，快照换代时整次预览作废。
     */
    CompletionStage<Result> fix(Player player, Block soil, FoliaBlockInstance instance, CropFieldState shown,
                                HybridSnapshot rules, CropHarvest result, Map<CropStrain, Integer> groups,
                                long time, boolean companion) {
        if (!accepting || !exchange.ready()) {
            return completedFuture(Result.BUSY);
        }
        var position = FoliaBlockPosition.capture(soil);
        var plant = shown.plant();
        long now = System.currentTimeMillis();
        if (plant == null || shown.harvest() != null || !eligible(plant, rules, now)
                || !canReach(player, position, instance) || !field.read(soil, instance).equals(shown)
                || shown.supported() != (rack(soil) != null) || rules != breeding.snapshot()) {
            return completedFuture(Result.CHANGED);
        }
        if (field.departureBlocked(soil, instance, now)) {
            return completedFuture(Result.BUSY);
        }
        var config = rules.config();
        var birth = Objects.requireNonNull(plant.pedigree());
        var child = config.species().get(plant.strain().species());
        // 在替换原田之前按普通种袋的约束核对扩展返回的子粒，避免封存无法重新装袋的结果。
        groups.keySet().forEach(breeding.species(plant.strain().species())::validate);
        var basis = new CropLot.Basis(config.release(), config.channel(), config.rulesSha256(), child.tier(),
                config.species().get(birth.first().strain().species()).pollen(),
                config.species().get(birth.second().strain().species()).pollen(), child.target());
        var lot = new CropLot(UUID.randomUUID(), instance.instanceId(), now, time, companion, result, groups, basis, false);
        var fixed = new CropFieldState(shown.supported(), shown.emptySince(), -1, -1, plant.stopped(), lot);
        return publish(position, instance, lot.id(), () -> field.freeze(soil, instance, fixed));
    }

    /**
     * 登记排空后在当前持区同步取得原文，不把取件函数或 Bukkit 活对象送进异步回调。
     * 接管前卸载只挂起本批，重见它时仍用同一原文取证。未知故障保留原件并阻止成功排空。
     */
    private CompletionStage<Result> publish(FoliaBlockPosition position, FoliaBlockInstance instance,
                                             UUID lot, Supplier<String> record) {
        var done = new CompletableFuture<Result>();
        synchronized (this) {
            if (!accepting) {
                return completedFuture(Result.BUSY);
            }
            saving.add(done);
        }
        done.whenComplete((ignored, failure) -> {
            synchronized (this) {
                if (failure != null && saveFailure == null) {
                    saveFailure = failure;
                }
                saving.remove(done);
            }
            if (failure != null) {
                logger.error("育种田", "定收正式回读失败，原件保留：" + position + "，批次 " + lot, failure);
            }
        });
        try {
            var encoded = record.get();
            persistence.checkpoint(position, instance, CropField.HARVEST, encoded, null, null)
                    .thenApply(verified -> {
                        if (!verified) {
                            field.deferred(lot, () -> publish(position, instance, lot, () -> encoded));
                            return Result.BUSY;
                        }
                        field.published(position, lot);
                        return Result.OK;
                    }).whenComplete((outcome, failure) -> {
                        if (failure == null) {
                            done.complete(outcome);
                        } else {
                            done.completeExceptionally(failure);
                        }
                    });
        } catch (RuntimeException failure) {
            done.completeExceptionally(failure);
        }
        return done.minimalCompletionStage();
    }

    /** 实际交付的前后像都重验可操作的生存连接、原世界、距离和同一田块。 */
    private boolean canReach(Player player, FoliaBlockPosition position, FoliaBlockInstance instance) {
        if (!player.isOnline() || !player.isValid() || player.isDead() || player.getGameMode() != GameMode.SURVIVAL
                || !instance.type().equals(NekoCrops.FIELD) || instance.carrier() != Material.FARMLAND) {
            return false;
        }
        var world = player.getWorld();
        var reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (reach == null || !world.getUID().equals(position.worldId())
                || !Bukkit.isOwnedByCurrentRegion(world, position.chunkX(), position.chunkZ())
                || !world.isChunkLoaded(position.chunkX(), position.chunkZ())) {
            return false;
        }
        var eye = player.getEyeLocation();
        double dx = eye.getX() - Math.clamp(eye.getX(), position.x(), position.x() + 1);
        double dy = eye.getY() - Math.clamp(eye.getY(), position.y(), position.y() + 1);
        double dz = eye.getZ() - Math.clamp(eye.getZ(), position.z(), position.z() + 1);
        var current = world.getBlockAt(position.x(), position.y(), position.z());
        return dx * dx + dy * dy + dz * dz <= reach.getValue() * reach.getValue()
                && current.getType() == instance.carrier() && blocks.find(current).filter(instance::equals).isPresent();
    }

    private @Nullable FoliaBlockInstance rack(Block soil) {
        var above = soil.getRelative(BlockFace.UP);
        return blocks.find(above).filter(value -> NekoCrops.RACK.equals(value.type())
                && above.getType() == value.carrier()).orElse(null);
    }

    /**
     * 按原批实际子粒只减一件，主产物、额外产物、剩余普通袋和可选封样只提交一个外部写集。
     * 在前像和最终改槽时重验原田架、整批记录与操作权限，不捕获玩家或方块。
     */
    CompletionStage<Result> collect(Player player, Block soil, FoliaBlockInstance instance, UUID lotId,
                                    @Nullable CropStrain selected, boolean confirmedLast) {
        if (!accepting || !exchange.ready() || exchange.pending(lotId)) {
            return completedFuture(Result.BUSY);
        }
        var position = FoliaBlockPosition.capture(soil);
        if (!canReach(player, position, instance)) {
            return completedFuture(Result.CHANGED);
        }
        var plot = field.current(soil, instance, System.currentTimeMillis());
        var lot = plot.harvest();
        var support = rack(soil);
        if (lot == null || !lotId.equals(lot.id()) || plot.supported() != (support != null)
                || selected != null && !lot.groups().containsKey(selected)) {
            return completedFuture(Result.CHANGED);
        }
        if (!lot.published()) {
            return completedFuture(Result.BUSY);
        }
        if (selected != null && lot.result().seeds() == 1 && !confirmedLast) {
            return completedFuture(Result.LAST);
        }
        if (confirmedLast && (selected == null || lot.result().seeds() != 1)) {
            return completedFuture(Result.CHANGED);
        }
        var encoded = CropField.HARVEST.read(soil.getChunk(), position).orElseThrow();
        var type = breeding.species(Objects.requireNonNull(plot.plant()).strain().species());
        var outputs = new ArrayList<ItemStack>();
        int index = 0;
        int chosen = 0;
        for (var entry : lot.groups().entrySet()) {
            index++;
            int count = entry.getValue();
            if (entry.getKey().equals(selected)) {
                chosen = index;
                count--;
            }
            if (count > 0) {
                outputs.add(ICropSeedItem.create(items, type, entry.getKey(), count, labels));
            }
        }
        if (chosen > 0) {
            outputs.add(CropSampleItem.create(items, lotId));
        }
        lot.result().extras().forEach(material -> outputs.add(ItemStack.of(material)));
        outputs.add(type.product().factory().apply(items, lot.result().products()));
        var actor = players.referenceOf(player);
        var receipt = CropData.receipt(encoded, chosen);
        return exchange.exchange(player, actor, lotId, receipt, -1, null, outputs, owner -> {
            if (!canReach(owner, position, instance)) {
                return false;
            }
            var block = owner.getWorld().getBlockAt(position.x(), position.y(), position.z());
            return Objects.equals(support, rack(block))
                    && CropField.HARVEST.read(block.getChunk(), position).filter(encoded::equals).isPresent()
                    && plot.equals(field.read(block, instance));
        }).thenApply(outcome -> {
            if (outcome == IFoliaPlayerExchange.Outcome.COMMITTED) {
                field.reconcileHarvest(position, instance);
            }
            return result(outcome);
        });
    }

    private static Result result(IFoliaPlayerExchange.Outcome outcome) {
        return switch (outcome) {
            case COMMITTED -> Result.OK;
            case REJECTED -> Result.CHANGED;
            case FULL -> Result.FULL;
            case UNCERTAIN -> Result.BUSY;
        };
    }

    /**
     * 实际组号、来历与当时依据只在服务端合用，旧还种无需理解当前版本的成分映射。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Selection(Origin origin, int group, CropLot.Basis rules) {
    }

    /** 查看或拆封只需原来的品系依据。 */
    @Nullable Origin lookup(UUID sampleId) {
        var selected = selection(sampleId);
        return selected == null ? null : selected.origin();
    }

    /** 按物品核验号反查服务端原文，普通领取、未知、在途或已核销均无可用资格。 */
    private @Nullable Selection selection(UUID sampleId) {
        var key = redemption(sampleId);
        if (!accepting || !exchange.ready() || exchange.pending(key) || exchange.committed(key).isPresent()) {
            return null;
        }
        var receipt = exchange.committed(sampleId).orElse(null);
        if (receipt == null || !receipt.startsWith("crop-harvest/1|")) {
            return null;
        }
        String encoded = receipt.substring(receipt.lastIndexOf('|') + 1);
        var source = CropData.field(Base64.getDecoder().decode(encoded), breeding, 0);
        var lot = Objects.requireNonNull(source.harvest());
        int group = CropData.selection(receipt, encoded, lot);
        if (group == 0 || !lot.id().equals(sampleId)) {
            return null;
        }
        var seed = new ArrayList<>(lot.groups().keySet()).get(group - 1);
        var plant = Objects.requireNonNull(source.plant());
        var origin = new Origin(plant.id(), plant.strain(), Objects.requireNonNull(plant.pedigree()), seed,
                lot.harvestedAt());
        return new Selection(origin, group, lot.rules());
    }

    /** 预览只换算，既不签发实物，也不持有空架。 */
    @Nullable ElementOrigin preview(UUID sampleId) {
        var selected = selection(sampleId);
        return selected == null ? null : ElementOrigin.derive(sampleId, selected.origin().seed(), selected.rules());
    }

    /**
     * 同一空架代次只办理一笔。普通出苗仍按时检测，直到实际改槽前仍有否决权。
     * 还种与育成沿用同一玩家业务号，一次原生存盘交付主手并抵扣另一个实物槽。
     */
    CompletionStage<Result> cultivate(Player player, int slot, ItemStack original, EmptyRack rack,
                                      int costSlot, ItemStack cost) {
        var sample = CropSampleItem.id(items, original);
        if (sample == null || costSlot < 0 || costSlot >= 36 || costSlot == slot || cost.getAmount() <= 0
                || cost.getAmount() > cost.getMaxStackSize() || items.keyOf(cost).filter(AMBER::equals).isEmpty()
                || !authorized(player, slot, original, rack, costSlot, cost)) {
            return completedFuture(Result.CHANGED);
        }
        var selected = selection(sample);
        if (selected == null) {
            return completedFuture(Result.CHANGED);
        }
        var origin = ElementOrigin.derive(sample, selected.origin().seed(), selected.rules());
        if (origin == null) {
            return completedFuture(Result.CHANGED);
        }
        var plant = ElementPlant.initial(origin);
        var key = redemption(sample);
        var payload = ElementTicket.birth(plant, selected.group(), selected.rules().sha256());
        var output = ElementSeedItem.create(items, labels, breeding, key, plant);
        var rackId = rack.rack().instanceId();
        if (field.cultivating.putIfAbsent(rackId, rack) != null) {
            return completedFuture(Result.BUSY);
        }
        try {
            return exchange.exchange(player, players.referenceOf(player), key, payload, slot, original,
                    costSlot, cost, output, owner -> authorized(owner, slot, original, rack, costSlot, cost))
                    .thenApply(outcome -> {
                        if (outcome == IFoliaPlayerExchange.Outcome.COMMITTED) {
                            field.claimed(rack);
                        }
                        if (outcome != IFoliaPlayerExchange.Outcome.UNCERTAIN) {
                            field.cultivating.remove(rackId, rack);
                        }
                        return result(outcome);
                    });
        } catch (RuntimeException failure) {
            if (!exchange.pending(key) && exchange.committed(key).isEmpty()) {
                field.cultivating.remove(rackId, rack);
            }
            throw failure;
        }
    }

    /** 交付已占核销号时只重验本次原物与现场，不能用新申请的资格查询误拒自己。 */
    private boolean authorized(Player player, int slot, ItemStack sample, EmptyRack rack, int costSlot, ItemStack cost) {
        var current = player.getInventory().getItem(costSlot);
        return accepting && holding(player, slot, sample) && current != null
                && cost.getAmount() == current.getAmount() && cost.isSimilar(current) && current(player, rack);
    }

    /** 窗口刷新和实扣前都先确认玩家仍持有原区，再由田间入口结清到期检测、复核原架代次。 */
    boolean current(Player player, EmptyRack rack) {
        var position = rack.soil();
        var world = player.getWorld();
        if (!position.worldId().equals(world.getUID())
                || !Bukkit.isOwnedByCurrentRegion(world, position.chunkX(), position.chunkZ())
                || !world.isChunkLoaded(position.chunkX(), position.chunkZ())) {
            return false;
        }
        var soil = world.getBlockAt(position.x(), position.y(), position.z());
        return rack.equals(field.emptyRack(player, soil, System.currentTimeMillis())) && !field.borrowing(rack);
    }

    /**
     * 由开窗时保存的完整封样核实原号，整件扣除与还种同笔提交。
     * 交付前像保留原名和说明，不能用当前模板替换已改名或旧版封样。
     *
     * @param player 原连接的操作玩家
     * @param slot 开窗时选中的热栏槽
     * @param original 开窗时的独立原件副本
     * @return 本次核销的交付结果
     */
    CompletionStage<Result> restore(Player player, int slot, ItemStack original) {
        var sampleId = CropSampleItem.id(items, original);
        if (sampleId == null) {
            return completedFuture(Result.CHANGED);
        }
        var key = redemption(sampleId);
        if (!accepting || !exchange.ready() || exchange.pending(key)) {
            return completedFuture(Result.BUSY);
        }
        var origin = lookup(sampleId);
        if (origin == null || !holding(player, slot, original)) {
            return completedFuture(Result.CHANGED);
        }
        var seed = origin.seed();
        var output = List.of(ICropSeedItem.create(items, breeding.species(seed.species()), seed, 1, labels));
        return exchange.exchange(player, players.referenceOf(player), key, "crop-unseal/1|" + sampleId,
                slot, original, output, owner -> holding(owner, slot, original))
                .thenApply(CropSamples::result);
    }

    /** 申请与正式写入时都要复验原槽、原件及当前生存状态。 */
    private static boolean holding(Player player, int slot, ItemStack original) {
        return player.isOnline() && player.isValid() && !player.isDead() && player.getGameMode() == GameMode.SURVIVAL
                && CropSampleItem.stillHeld(player.getInventory(), slot, original);
    }
}
