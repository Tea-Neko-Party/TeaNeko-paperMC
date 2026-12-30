package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryPacking;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.CropInspection.Action;
import org.zexnocs.teaneko.mc.feature.breeding.CropInspection.Choice;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static java.util.Map.of;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/**
 * 普通耕地的原地转化、播种、观察、收获和还田入口。只有当前事件同时拥有玩家和方块时才修改手持物与田间记录。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.2.0
 * @version MC-1.14.0
 */
@Component
final class BreedingField implements IFoliaBlockDefinition {
    private static final NamespacedKey FIRST_PLANT = new NamespacedKey("teaneko", "crop/first_plant");
    // 还田不返还基肥，只认原版铲，避免数据包向工具标签追加其他物品后误触。
    private static final Set<Material> SHOVELS = Set.of(Material.WOODEN_SHOVEL, Material.STONE_SHOVEL,
            Material.COPPER_SHOVEL, Material.IRON_SHOVEL, Material.GOLDEN_SHOVEL, Material.DIAMOND_SHOVEL,
            Material.NETHERITE_SHOVEL);
    private final CropField field;
    private final CropSamples samples;
    private final CropSampleMenu sampleMenu;
    private final ElementTransfers transfers;
    private final ElementGeneration generation;
    private final ElementSupply supply;
    private final ElementPracticeMenu practice;
    private final ElementParents parents;
    private final ElementFieldMenu elements;
    private final PollenProof proof;
    private final PollenLoans loans;
    final CropRackTransfers racks;
    private final LegacyCropRacks legacy;
    private final CropBreeding breeding;
    private final IFoliaItemRegistry items;
    private final FoliaBlockService blocks;
    private final FoliaExecutionService execution;
    private final FoliaMenuService menus;
    private final ILogger logger;
    private final CropLabels labels;

    BreedingField(CropField field, CropBreeding breeding, IFoliaItemRegistry items, FoliaBlockService blocks,
                  FoliaExecutionService execution, FoliaMenuService menus, ILogger logger, LegacyCropRacks legacy,
                  CropLabels labels, CropSamples samples, CropRackTransfers racks,
                  ElementTransfers transfers, ElementFieldMenu elements, PollenProof proof, PollenLoans loans,
                  CropSampleMenu sampleMenu, ElementGeneration generation, ElementSupply supply,
                  ElementPracticeMenu practice, ElementParents parents) {
        this.generation = generation;
        this.supply = supply;
        this.practice = practice;
        this.parents = parents;
        this.sampleMenu = sampleMenu;
        this.transfers = transfers;
        this.elements = elements;
        this.proof = proof;
        this.loans = loans;
        this.field = field;
        this.racks = racks;
        this.samples = samples;
        this.legacy = legacy;
        this.labels = labels;
        this.breeding = breeding;
        this.items = items;
        this.blocks = blocks;
        this.execution = execution;
        this.menus = menus;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return NekoCrops.FIELD;
    }

    /** {@inheritDoc} */
    @Override
    public Material carrier() {
        return Material.FARMLAND;
    }

    /** {@inheritDoc} */
    @Override
    public boolean programmaticOnly() {
        return true;
    }

    /** 验证改土位置和主手的实际物品。登记失败不扣肥料，扣除失败撤销本次登记。 */
    void fertilize(Block soil, Player player) {
        if (soil.getType() != carrier() || !canFarm(player)) {
            return;
        }
        var hand = player.getInventory().getItemInMainHand();
        if (items.keyOf(hand).filter(NekoCrops.FERTILIZER::equals).isEmpty()) {
            return;
        }
        if (blocks.find(soil).isPresent() || soil.getY() >= soil.getWorld().getMaxHeight() - 1
                || !soil.getRelative(BlockFace.UP).getType().isAir()) {
            player.sendActionBar(text(labels.field("guide.fertilize"), YELLOW));
            return;
        }
        var changes = consumeOne(player, hand);
        var instance = blocks.attach(soil, key(), null);
        try {
            changes.commit();
        } catch (RuntimeException failure) {
            try {
                if (blocks.find(soil).filter(instance::equals).isPresent()) {
                    blocks.detach(soil, FoliaBlockRemoval.PROGRAMMATIC);
                }
            } catch (RuntimeException rollback) {
                failure.addSuppressed(rollback);
            }
            throw failure;
        }
        playSound(soil, Sound.ITEM_BONE_MEAL_USE, 0.9f);
        player.sendActionBar(text(labels.field("guide.opened"), GREEN));
    }

    /** 只在玩家操作提交后从田面播放。声音故障不影响已完成的背包扣除与田块变更。 */
    private void playSound(Block soil, Sound sound, float pitch) {
        try {
            var origin = soil.getLocation().add(0.5, 15.0 / 16, 0.5);
            soil.getWorld().playSound(origin, sound, SoundCategory.BLOCKS, 0.75f, pitch);
        } catch (RuntimeException failure) {
            logger.warn("育种田", "田块变更已完成，播放操作音效失败。", failure);
        }
    }

    /** 不把旁观或冒险模式的交互当成对地形的修改授权。 */
    private static boolean canFarm(Player player) {
        return player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.CREATIVE;
    }

    /** 基肥和种子都从主手扣除，创造模式保留原物品。 */
    private static FoliaInventoryChanges consumeOne(Player player, ItemStack hand) {
        var changes = new FoliaInventoryChanges();
        if (player.getGameMode() != GameMode.CREATIVE) {
            var inventory = player.getInventory();
            changes.add(inventory, inventory.getHeldItemSlot(), hand.clone(),
                    hand.getAmount() == 1 ? null : hand.asQuantity(hand.getAmount() - 1));
        }
        return changes;
    }

    /** 原地改土和旧架迁移共用一次身份登记，初始化失败时平台会撤销身份。 */
    @Override
    public void onPlaced(Block block, FoliaBlockInstance instance, @Nullable ItemStack sourceItem) {
        long now = System.currentTimeMillis();
        field.place(block, instance, legacy.above(block, now), now);
    }

    /** 恢复时结算已过去的生长时间，不补播玩家离开期间的成熟音效。 */
    @Override
    public void onLoaded(Block block, FoliaBlockInstance instance) {
        field.loaded(instance);
        if (ElementWork.pending(block)) {
            generation.recover(block, instance);
            return;
        }
        if (ElementDebit.pending(block)) {
            supply.recover(block, instance);
            return;
        }
        if (ElementTicket.pending(block)) {
            transfers.recover(block, instance);
            return;
        }
        if (CropField.pollenPending(block)) {
            proof.recover(block, instance);
            return;
        }
        if (CropRackTicket.pending(block)) {
            racks.recover(block, instance);
            return;
        }
        field.settle(block, instance, field.read(block, instance), System.currentTimeMillis(), CropField.Update.RESTORE);
    }

    /** {@inheritDoc} */
    @Override
    public void onWake(Block block, FoliaBlockInstance instance) {
        field.settle(block, instance, field.read(block, instance), System.currentTimeMillis(), CropField.Update.WAKE);
    }

    /** {@inheritDoc} */
    @Override
    public void onRemoved(Block block, FoliaBlockInstance instance, FoliaBlockRemoval reason) {
        field.remove(block, instance, System.currentTimeMillis());
    }

    /** 破坏成熟田只结算基础收成，不触发正常田收专属效果。杂草按拔除规则返种。 */
    @Override
    public List<ItemStack> drops(Block block, FoliaBlockInstance instance, Supplier<ItemStack> defaultItem) {
        if (CropField.pending(block)) {
            throw new IllegalStateException("杂交架待办尚未结清。");
        }
        long now = System.currentTimeMillis();
        var plot = field.current(block, instance, now);
        if (plot.element() != null || plot.harvest() != null) {
            return List.of();
        }
        var plant = plot.plant();
        var dirt = ItemStack.of(Material.DIRT);
        if (plant != null && (plant.matureAt() <= now || plant.weed(now) > 0)) {
            var drops = new ArrayList<ItemStack>();
            drops.add(dirt);
            drops.addAll(stacks(plant, harvest(block, plant, now, false)));
            return List.copyOf(drops);
        }
        return List.of(dirt);
    }

    /** 普通方块交给原版判断实际落点。蒲公英本身也是方块，作为播种材料时仍由育种田处理。 */
    boolean buildingBlock(ItemStack hand) {
        return !hand.isEmpty() && hand.getType().isBlock() && breeding.starter(hand.getType()).isEmpty()
                && !items.hasIdentity(hand);
    }

    /** 搭建优先于潜行检查。只在实际放置时判断目标田块，允许从有植株的田块侧面向外搭建。 */
    @Override
    public boolean onInteract(Block block, FoliaBlockInstance instance, FoliaBlockInteraction interaction) {
        return interact(block, block, instance, interaction);
    }

    /** 保留真实命中格，借粉点上架也必须等到原生交互最终获准。 */
    boolean interact(Block clicked, Block block, FoliaBlockInstance instance, FoliaBlockInteraction interaction) {
        var placeBlock = new AtomicBoolean();
        execution.visitOwnedPlayer(interaction.player(), (reference, player) -> {
            var hand = player.getInventory().getItemInMainHand();
            if (!hand.isEmpty() && hand.getPersistentDataContainer().has(CropSampleItem.SAMPLE)) {
                if (interaction.itemAllowed()) {
                    sampleMenu.request(reference, player, clicked, hand);
                }
                return;
            }
            boolean mayUse = interaction.itemAllowed() && canFarm(player);
            if (parents.selecting(reference) && hand.isEmpty() && interaction.itemAllowed()
                    && FoliaPlacementUse.Interaction.defer(player, clicked,
                    () -> parents.choose(player, block, instance))) {
                return;
            }
            if (loans.selecting(reference.uuid()) && hand.isEmpty() && interaction.itemAllowed()
                    && FoliaPlacementUse.Interaction.defer(player, clicked,
                    () -> loans.choose(player, clicked, block, instance))) {
                return;
            }
            if (mayUse && buildingBlock(hand)) {
                placeBlock.set(true);
                return;
            }
            if (CropField.pending(block)) {
                player.sendMessage(labels.field("sample.busy"));
                return;
            }
            long now = System.currentTimeMillis();
            var plot = field.current(block, instance, now);
            if (!interaction.itemAllowed()) {
                return;
            }
            if (plot.element() != null) {
                if (!player.getUniqueId().equals(plot.owner()) || !CropField.reachable(player, block)) {
                    player.sendMessage(labels.field("initial.owner"));
                } else if (!FoliaPlacementUse.Interaction.defer(player, clicked, () -> {
                    if (CropField.reachable(player, block) && !field.busy(block, instance)
                            && blocks.find(block).filter(instance::equals).isPresent()) {
                        elements.open(player, block, instance, plot);
                    }
                    return true;
                })) {
                    player.sendMessage(labels.field("initial.forbidden"));
                }
                return;
            }
            if (ElementSeedItem.id(items, hand) != null) {
                if (!mayUse || plot.supported() || plot.plant() != null || CropField.covered(block)
                        || !CropField.reachable(player, block) || field.busy(block, instance)) {
                    player.sendMessage(labels.field("initial.plant"));
                    return;
                }
                int slot = player.getInventory().getHeldItemSlot();
                var original = hand.clone();
                if (!FoliaPlacementUse.Interaction.defer(player, clicked, () -> {
                    if (CropField.reachable(player, block) && !field.busy(block, instance)
                            && blocks.find(block).filter(instance::equals).isPresent()
                            && !CropField.covered(block) && plot.equals(field.read(block, instance))) {
                        practice.sow(player, block, instance, slot, original);
                    } else {
                        player.sendMessage(labels.field("initial.changed"));
                    }
                    return true;
                })) {
                    player.sendMessage(labels.field("initial.forbidden"));
                }
                return;
            }
            if (!interaction.sneaking() && mayUse && plot.plant() == null && !plot.supported() && !hand.isEmpty()) {
                if (CropField.covered(block)) {
                    player.sendActionBar(text(labels.field("guide.covered"), YELLOW));
                    return;
                }
                var material = hand.getType();
                if (SHOVELS.contains(material) && !items.hasIdentity(hand)) {
                    var position = FoliaBlockPosition.capture(block);
                    if (FoliaPlacementUse.Interaction.defer(player, block, () -> {
                        if (!player.isOnline() || player.isSneaking()) {
                            return false;
                        }
                        var current = player.getInventory().getItemInMainHand();
                        return current.getType() == material && !items.hasIdentity(current)
                                && modify(player, position, instance, null, plot, now, Action.RESTORE, null);
                    })) {
                        return;
                    }
                }
                var result = sowOrPlaceSupport(player, block, instance, plot, hand, now);
                if (result != Use.INSPECT) {
                    placeBlock.set(result == Use.PLACE);
                    return;
                }
            }
            boolean pair = hand.isEmpty() && plot.supported() && plot.plant() == null;
            if ((pair || loans.involved(reference.uuid(), FoliaBlockPosition.capture(block)))
                    && FoliaPlacementUse.Interaction.defer(player, clicked, () -> {
                        if (!CropField.pending(block) && blocks.find(block).filter(instance::equals).isPresent()) {
                    var rack = pair ? field.emptyRack(player, clicked, System.currentTimeMillis()) : null;
                    inspect(reference, block, instance, field.read(block, instance), now, rack);
                        }
                        return true;
                    })) {
                return;
            }
            inspect(reference, block, instance, plot, now, null);
        });
        return !placeBlock.get();
    }

    /**
     * 普通查看、已处理的播种与需要原版继续放置的作物架。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private enum Use {
        INSPECT, HANDLED, PLACE
    }

    /** 只按真实物品身份决定空田操作，不按模型和展示名称推断品系。 */
    private Use sowOrPlaceSupport(Player player, Block block, FoliaBlockInstance instance, CropFieldState plot,
                                  ItemStack hand, long now) {
        CropStrain seed;
        try {
            var identity = items.keyOf(hand);
            if (identity.isEmpty()) {
                seed = breeding.starter(hand.getType()).orElse(null);
            } else if (identity.get().equals(NekoCrops.RACK)) {
                return Use.PLACE;
            } else if (breeding.seedKeys().contains(identity.get())) {
                seed = ICropSeedItem.read(hand, identity.get(), breeding);
            } else {
                return Use.INSPECT;
            }
        } catch (IllegalArgumentException failure) {
            player.sendMessage(labels.field("guide.invalid"));
            return Use.HANDLED;
        }
        if (seed == null) {
            return Use.INSPECT;
        }
        var type = breeding.species(seed.species());
        var plant = CropPlant.start(type, seed, now, null);
        var after = plot.planted(plant);
        field.change(block, instance, plot, after, consumeOne(player, hand), now);
        playSound(block, Sound.ITEM_CROP_PLANT, 1.0f);
        var data = player.getPersistentDataContainer();
        if (!data.has(FIRST_PLANT)) {
            player.sendActionBar(text(labels.field("guide.harvest"), labels.action));
            data.set(FIRST_PLANT, PersistentDataType.BOOLEAN, true);
        } else {
            player.sendActionBar(text(labels.field("guide.planted", of("species", type.name(),
                    "seconds", Math.ceilDiv(plant.duration(), 1000L))), labels.action));
        }
        return Use.HANDLED;
    }

    /** 左键不挖田也不拆架。未熟只报告剩余时间，杂草需要空手或使用面板拔除。 */
    void leftClick(Player player, Block block, FoliaBlockInstance instance) {
        if (!canFarm(player) || CropField.pending(block)) {
            return;
        }
        long now = System.currentTimeMillis();
        var plot = field.current(block, instance, now);
        var plant = plot.plant();
        if (plant == null) {
            return;
        }
        if (plot.harvest() != null) {
            execution.visitOwnedPlayer(new FoliaOnlinePlayerRef(player.getUniqueId(), player.getName()),
                    (reference, current) -> inspect(reference, block, instance, plot, now, null));
            return;
        }
        if (plant.weed(now) > 0 && !player.getInventory().getItemInMainHand().isEmpty()) {
            player.sendActionBar(text(labels.field("guide.weed"), labels.warning));
            return;
        }
        if (plant.matureAt() > now && plant.weed(now) == 0) {
            var name = breeding.species(plant.strain().species()).name();
            player.sendActionBar(text(labels.field("guide.wait", of("species", name,
                    "seconds", plant.secondsLeft(now))), labels.action));
            return;
        }
        collect(player, block, instance, plot, plant, now);
    }

    /** 田间与菜单按同一植株标识结算。任意一堆放不下时，背包和原植株都保持不变。 */
    private void collect(Player player, Block block, FoliaBlockInstance instance, CropFieldState plot,
                         CropPlant plant, long now) {
        if (field.departureBlocked(block, instance, now)) {
            player.sendMessage(labels.field("sample.busy"));
            return;
        }
        var harvest = harvest(block, plant, now, true);
        var changes = pack(player, stacks(plant, harvest));
        if (changes == null) {
            player.sendMessage(labels.field(plant.weed(now) > 0 ? "guide.weedFull" : "guide.full"));
            return;
        }
        field.change(block, instance, plot, plot.cleared(now), changes, now);
        var type = breeding.species(plant.strain().species());
        if (plant.weed(now) > 0) {
            player.sendActionBar(text(labels.field("guide.pulled", of("weed", labels.weed(plant.weed(now)),
                    "seed", type.seedName())), GOLD));
            return;
        }
        player.sendActionBar(text(labels.field("guide.collected", of("product", type.product().name(),
                "products", harvest.result().products(), "seeds", harvest.result().seeds())), GOLD));
    }

    /** 拆架与收获都先试装整批物品，不在部分装入后再检查剩余空间。 */
    private static @Nullable FoliaInventoryChanges pack(Player player, List<ItemStack> stacks) {
        var inventory = player.getInventory();
        var original = inventory.getStorageContents();
        var planned = original.clone();
        int limit = inventory.getMaxStackSize();
        for (var stack : stacks) {
            if (FoliaInventoryPacking.fitBatches(planned, stack, limit, stack.getAmount(), 1) != 1) {
                return null;
            }
        }
        var changes = new FoliaInventoryChanges();
        for (int i = 0; i < planned.length; i++) {
            if (planned[i] != original[i]) {
                changes.add(inventory, i, original[i], planned[i]);
            }
        }
        return changes;
    }

    /**
     * 每株播种时分配的标识随田块保存。按固定顺序判定产物、结籽和附加特性，满包、重载或挖掘不重抽。
     *
     * @param block 所属区域中的育种田
     * @param normal 是否正常收获，挖田只结算基础收获
     * @param plant 成熟植株或已变草的原株
     * @param now 当前结算时刻
     * @return 按实际子粒分组的种子、产物与参与判产的环境条件
     */
    private Harvest harvest(Block block, CropPlant plant, long now, boolean normal) {
        var strain = plant.active();
        var type = breeding.species(strain.species());
        if (plant.weed(now) > 0) {
            return new Harvest(new CropHarvest(0, 1, List.of()), Map.of(plant.degraded(), 1), 0, false);
        }
        var rolls = new Random(plant.id().getMostSignificantBits() ^ plant.id().getLeastSignificantBits());
        long time = normal && (strain.level("dew") > 0 || strain.level("sunny") > 0)
                ? block.getWorld().getTime() : 0;
        boolean companion = normal && strain.level("companion") > 0 && field.hasCompanion(block, now);
        var result = CropHarvest.roll(type, strain, normal, time, companion, rolls);
        var groups = breeding.systems().seeds(plant, result.seeds(), rolls);
        return new Harvest(result, groups, time, companion);
    }

    /** 即时田收与挖田沿用原物品顺序。定收只提交品系和数量，交付时由服务端按原批次生产实物。 */
    private List<ItemStack> stacks(CropPlant plant, Harvest harvest) {
        var type = breeding.species(plant.strain().species());
        var result = harvest.result();
        var stacks = new ArrayList<ItemStack>(harvest.groups().size() + result.extras().size() + 1);
        harvest.groups().forEach((child, count) -> stacks.add(ICropSeedItem.create(items, type, child, count, labels)));
        result.extras().forEach(material -> stacks.add(ItemStack.of(material)));
        if (result.products() > 0) {
            stacks.add(type.product().factory().apply(items, result.products()));
        }
        return stacks;
    }

    /**
     * 同一次抽取的原始结果。先定产，再依次遗传每粒子种，不能从母株或预览重建。
     *
     * @param result 主产物、额外产物和实收粒数
     * @param groups 完整品系及其实际数量
     * @param time 参与时段加成的日内刻
     * @param companion 判定伴生加成时的邻株条件
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.3.1
     * @version MC-1.13.0
     */
    private record Harvest(CropHarvest result, Map<CropStrain, Integer> groups, long time, boolean companion) {
    }

    /** 只将不可变值送到菜单，架子拆了又装也必须能够识别为不同实例。 */
    private void inspect(FoliaOnlinePlayerRef player, Block block, FoliaBlockInstance instance,
                         CropFieldState plot, long now, @Nullable EmptyRack rack) {
        var position = FoliaBlockPosition.capture(block);
        var initial = new FieldSnapshot(plot, field.neighbors(block, now), rackAt(block), CropField.covered(block));
        var page = new InspectionPage(player, position, instance, null);
        page.allowedRack = rack;
        menus.openSession(player, "", viewer -> inspection(page, viewer, initial, now).layout())
                .thenCompose(handle -> watch(page, handle.id()))
                .whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.error("育种田", "打开田间观察界面失败。", TaskFuture.unwrapException(failure));
                    }
                });
    }

    /**
     * 已核对身份的田间快照。时间变化只读这些不可变值，不触发田间结算或加载区块。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record FieldSnapshot(CropFieldState plot, Map<Integer, CropPlant> neighbors,
                                 @Nullable FoliaBlockInstance rack, boolean covered) {
    }

    /**
     * 只认初次选择的原田、架和植株。定收前绑定预览规则，定收后按原批次核对，换规则不换实收。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    private record Confirmation(Choice choice, CropFieldState selected, @Nullable FoliaBlockInstance rack,
                                HybridSnapshot rules) {
        /** 即使当前按钮槽位相同，也不能把旧确认转移给另一株苗或已经收获过的空田。 */
        private boolean valid(FieldSnapshot current, long now, HybridSnapshot active) {
            var plot = current.plot();
            if (!Objects.equals(rack, current.rack()) || plot.supported() != selected.supported()
                    || plot.supported() != (rack != null)) {
                return false;
            }
            var plant = plot.plant();
            var action = choice.action();
            if (action == Action.RESTORE) {
                return !current.covered() && plant == null && plot.emptySince() == selected.emptySince();
            }
            if (plant == null || selected.plant() == null || !plant.id().equals(selected.plant().id())) {
                return false;
            }
            if (plot.harvest() != null) {
                var lot = plot.harvest();
                return lot.published() && selected.harvest() != null && lot.id().equals(selected.harvest().id())
                        && choice.seed() != null && lot.groups().containsKey(choice.seed())
                        && (action == Action.SEAL || action == Action.LAST && lot.result().seeds() == 1);
            }
            if (action == Action.FIX) {
                return selected.harvest() == null && active == rules && CropSamples.eligible(plant, rules, now);
            }
            return action == Action.DESTROY && plant.weed(now) == 0 && plant.matureAt() > now;
        }
    }

    /**
     * 观察和确认各自独占一组田块订阅和一个到期任务。查看同架其他候选只刷新当前视图，
     * 不更换订阅或重读世界。进入确认时先撤销旧页，再重新读取现场。
     *
     * @author zExNocs
     * @date 2026/12/29
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    private static final class InspectionPage {
        private final FoliaOnlinePlayerRef player;
        private final FoliaBlockPosition position;
        private final FoliaBlockInstance instance;
        private final StageScope deadlines = new StageScope();
        private final AtomicBoolean changed = new AtomicBoolean(true);
        private boolean submitting;
        private @Nullable Confirmation pending;
        private @Nullable FieldSnapshot snapshot;
        private @Nullable EmptyRack allowedRack;
        private @Nullable CompletableFuture<Void> timer;
        private Runnable refresh;
        private final CropPrediction.Selection selection = new CropPrediction.Selection(() -> refresh.run());

        private InspectionPage(FoliaOnlinePlayerRef player, FoliaBlockPosition position, FoliaBlockInstance instance,
                               @Nullable Confirmation pending) {
            this.player = player;
            this.position = position;
            this.instance = instance;
            this.pending = pending;
        }

        /** 田块变更要求重读现场，单纯到期只需要按原快照重新计算时间。 */
        private AutoCloseable subscribe(CropField field, CropBreeding breeding, Runnable signal) {
            refresh = signal;
            var fields = field.watch(position, () -> {
                changed.set(true);
                signal.run();
            });
            try {
                var rules = selection.watch(breeding, signal);
                return () -> {
                    try (fields; rules) {
                        deadlines.close();
                    }
                };
            } catch (RuntimeException failure) {
                try {
                    fields.close();
                } catch (Exception closeFailure) {
                    failure.addSuppressed(closeFailure);
                }
                throw failure;
            }
        }
    }

    /** 同一代的按钮绑定同一次观察值，确认前仍由修改入口复核世界和交互距离。 */
    private CropInspection inspection(InspectionPage page, Player viewer, FieldSnapshot data, long now) {
        var journal = new CropJournal(menus.hasMenuResources(viewer), labels, items);
        var rules = breeding.snapshot();
        if (page.pending != null && (!page.pending.valid(data, now, rules) || !canFarm(viewer))) {
            page.pending = null;
        }
        var confirmation = page.pending;
        return new CropInspection(breeding, journal, data.plot(), data.neighbors(), now, rules, page.selection,
                confirmation == null ? null : confirmation.choice(),
                (current, action) -> {
                    if (page.submitting || page.pending != confirmation || page.deadlines.isClosed()) {
                        return;
                    }
                    if (action != Action.FIX) {
                        current.closeInventory();
                    }
                    modify(current, page.position, page.instance, data.rack(), data.plot(), now, action, page);
                },
                (click, choice) -> {
                    if (page.submitting || page.pending != confirmation || page.deadlines.isClosed()) {
                        return CompletableFuture.completedFuture(null);
                    }
                    var next = choice == null ? null : new Confirmation(choice, data.plot(), data.rack(), rules);
                    return watch(new InspectionPage(page.player, page.position, page.instance, next), click.sessionId());
                });
    }

    /** 先登记九格，后补读首屏。实体域仅在首次进入或田间通知后读取原实例。 */
    private CompletionStage<Void> watch(InspectionPage page, UUID session) {
        return menus.watchForViewer(page.player, session, null, signal -> page.subscribe(field, breeding, signal), viewer -> {
            if (page.timer != null) {
                page.timer.cancel(false);
                page.timer = null;
            }
            long now = System.currentTimeMillis();
            var world = viewer.getWorld();
            if (page.changed.getAndSet(false)) {
                page.snapshot = null;
                var position = page.position;
                var instance = page.instance;
                if (world.getUID().equals(position.worldId())
                        && Bukkit.isOwnedByCurrentRegion(world, position.chunkX(), position.chunkZ())) {
                    execution.visitLoadedBlock(world, position, block -> {
                        if (block.getType() == carrier() && blocks.find(block).filter(instance::equals).isPresent()
                                && !CropField.pending(block)) {
                            var current = field.read(block, instance);
                            if (current.element() != null) {
                                return;
                            }
                            page.snapshot = new FieldSnapshot(current, field.neighbors(block, now),
                                    rackAt(block), CropField.covered(block));
                        }
                    });
                }
            }
            var data = page.snapshot;
            if (data == null) {
                viewer.closeInventory();
                throw new CancellationException("观察中的育种田已卸载、移除或更换实例。");
            }
            var inspection = inspection(page, viewer, data, now);
            var buttons = inspection.layout().buttons();
            if (page.allowedRack != null && data.plot().supported() && data.plot().plant() == null
                    && page.pending == null && page.allowedRack.rack().equals(data.rack())
                    && page.allowedRack.emptySince() == data.plot().emptySince()) {
                buttons = new java.util.HashMap<>(buttons);
                buttons.put(12, parents.entry(viewer, page.allowedRack));
            }
            long next = inspection.nextChangeAt();
            if (next != Long.MAX_VALUE) {
                long ticks = Math.max(1L, Math.ceilDiv(next - System.currentTimeMillis(), 50L));
                page.timer = page.deadlines.track(execution.runForPlayerLater(page.player, ticks,
                        ignored -> page.refresh.run()));
                page.timer.whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.error("育种田", "预约观察面板更新失败。", TaskFuture.unwrapException(failure));
                    }
                });
            }
            return buttons;
        });
    }

    private @Nullable FoliaBlockInstance rackAt(Block soil) {
        var above = soil.getRelative(BlockFace.UP);
        return blocks.find(above).filter(rack -> rack.type().equals(NekoCrops.RACK)
                && above.getType() == rack.carrier()).orElse(null);
    }

    /**
     * 面板确认与快捷还田在同一实体域内重查现场。空田也要核对开始时间，不能操作刚收空的新一轮。
     *
     * @param player 操作玩家
     * @param position 观察的田块位置
     * @param expected 观察时的田块身份
     * @param rack 观察时的杂交架，空田还田时应为空
     * @param shown 当时的田间状态
     * @param shownAt 观察时刻，用于复核成熟和杂草阶段
     * @param action 玩家选择的操作
     * @param page 原观察页，铲子快捷还田时为空
     * @return 是否已处理本次操作，快捷还田据此决定是否接管原生点击
     */
    private boolean modify(Player player, FoliaBlockPosition position, FoliaBlockInstance expected,
                           @Nullable FoliaBlockInstance rack, CropFieldState shown, long shownAt, Action action,
                           @Nullable InspectionPage page) {
        var world = player.getWorld();
        var reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        var eye = player.getEyeLocation();
        double dx = eye.getX() - Math.clamp(eye.getX(), position.x(), position.x() + 1);
        double dy = eye.getY() - Math.clamp(eye.getY(), position.y(), position.y() + 1);
        double dz = eye.getZ() - Math.clamp(eye.getZ(), position.z(), position.z() + 1);
        if (!canFarm(player) || reach == null || !position.worldId().equals(world.getUID())
                || dx * dx + dy * dy + dz * dz > reach.getValue() * reach.getValue()
                || !Bukkit.isOwnedByCurrentRegion(world, position.chunkX(), position.chunkZ())) {
            player.sendMessage(labels.field("guide.far"));
            return false;
        }
        var handled = new AtomicBoolean();
        if (!execution.visitLoadedBlock(world, position, block -> {
            if (block.getType() != carrier() || blocks.find(block).filter(expected::equals).isEmpty()
                    || CropField.pending(block)) {
                player.sendMessage(labels.field("guide.changed"));
                return;
            }
            long now = System.currentTimeMillis();
            var current = field.current(block, expected, now);
            if (current.element() != null || current.supported() != shown.supported() || current.supported() != (rack != null)
                    || !Objects.equals(rackAt(block), rack)) {
                player.sendMessage(labels.field("guide.rackChanged"));
                return;
            }
            var plant = current.plant();
            var was = shown.plant();
            if (was == null ? plant != null || current.emptySince() != shown.emptySince()
                    : plant == null || !plant.id().equals(was.id()) || plant.weed(now) != was.weed(shownAt)
                    || (plant.matureAt() <= now) != (was.matureAt() <= shownAt)) {
                player.sendMessage(labels.field("guide.plantChanged"));
                return;
            }
            if (current.harvest() != null || shown.harvest() != null || action == Action.FIX) {
                if (page == null || plant == null || player.getGameMode() != GameMode.SURVIVAL) {
                    player.sendMessage(labels.field("sample.survival"));
                    return;
                }
                settleHarvest(player, block, page, shown, current, plant, now, action);
                return;
            }
            switch (action) {
                case REAP, UPROOT -> {
                    if (plant == null || (action == Action.REAP ? plant.matureAt() > now : plant.weed(now) == 0)) {
                        player.sendMessage(labels.field("guide.plantChanged"));
                        return;
                    }
                    collect(player, block, expected, current, plant, now);
                }
                case DESTROY -> {
                    if (plant == null || plant.weed(now) > 0 || plant.matureAt() <= now) {
                        player.sendMessage(labels.field("guide.plantChanged"));
                        return;
                    }
                    field.change(block, expected, current, current.cleared(now), new FoliaInventoryChanges(), now);
                    player.sendActionBar(text(labels.field(current.supported() ? "guide.waiting" : "guide.cleared"), GREEN));
                }
                case RESTORE -> {
                    if (plant != null || rack != null || CropField.covered(block)
                            || blocks.detach(block, FoliaBlockRemoval.PROGRAMMATIC).isEmpty()) {
                        player.sendMessage(labels.field("guide.changed"));
                        return;
                    }
                    playSound(block, Sound.ITEM_HOE_TILL, 1.0f);
                    player.sendActionBar(text(labels.field("guide.restored"), GREEN));
                }
                case REMOVE -> {
                    if (rack == null) {
                        player.sendMessage(labels.field("guide.rackChanged"));
                        return;
                    }
                    racks.remove(player, block, expected, rack);
                }
                case FIX, RECEIVE, SEAL, LAST -> {
                    player.sendMessage(labels.field("sample.changed"));
                    return;
                }
            }
            handled.set(true);
        })) {
            player.sendMessage(labels.field("guide.unloaded"));
        }
        return handled.get();
    }

    /**
     * 原连接已在田区复核距离和身份。只有定收会执行一次正常收获判定，后续提交只认批号与实收品系。
     * 关窗只解除订阅，已受理的交付由原事务继续完成。
     */
    private void settleHarvest(Player player, Block block, InspectionPage page, CropFieldState shown,
                               CropFieldState current, CropPlant plant, long now, Action action) {
        var pending = page.pending;
        var lot = current.harvest();
        CompletionStage<CropSamples.Result> result;
        if (action == Action.FIX) {
            if (lot != null || shown.harvest() != null || pending == null || pending.choice().action() != action
                    || pending.rules() != breeding.snapshot() || !CropSamples.eligible(plant, pending.rules(), now)) {
                player.sendMessage(labels.field("sample.changed"));
                return;
            }
            var harvest = harvest(block, plant, now, true);
            result = samples.fix(player, block, page.instance, current, pending.rules(), harvest.result(),
                    harvest.groups(), harvest.time(), harvest.companion());
        } else {
            if (lot == null || !lot.published() || shown.harvest() == null || !shown.harvest().published()
                    || !lot.id().equals(shown.harvest().id())) {
                player.sendMessage(labels.field("sample.changed"));
                return;
            }
            CropStrain selected = null;
            if (action == Action.SEAL || action == Action.LAST) {
                if (pending == null || pending.choice().action() != action || pending.choice().seed() == null
                        || !lot.groups().containsKey(pending.choice().seed())
                        || (action == Action.LAST) != (lot.result().seeds() == 1)) {
                    player.sendMessage(labels.field("sample.changed"));
                    return;
                }
                selected = pending.choice().seed();
            } else if (action != Action.RECEIVE || pending != null) {
                player.sendMessage(labels.field("sample.pending"));
                return;
            }
            result = samples.collect(player, block, page.instance, lot.id(), selected, action == Action.LAST);
        }
        page.submitting = true;
        if (action == Action.FIX && !page.deadlines.isClosed()) {
            // 落盘需要时间。先读刚固定的批次，正式回读前只显示处理中。
            page.changed.set(true);
            page.refresh.run();
        }
        result.handle((status, failure) -> {
            if (failure != null) {
                logger.error("育种田", "留样操作未能确认结果，请核对原田记录。", TaskFuture.unwrapException(failure));
                return CropSamples.Result.BUSY;
            }
            return status;
        }).thenCompose(status -> execution.runForPlayer(page.player, viewer -> {
            page.submitting = false;
            switch (status) {
                case OK -> {
                    if (lot != null) {
                        int count = action == Action.RECEIVE ? 0 : 1;
                        viewer.sendActionBar(text(labels.field("sample.done",
                                of("seeds", lot.result().seeds() - count, "samples", count)), GOLD));
                    }
                }
                case FULL -> viewer.sendMessage(labels.field("sample.full"));
                case BUSY -> viewer.sendMessage(labels.field("sample.busy"));
                case LAST -> viewer.sendMessage(labels.field("sample.last"));
                case CHANGED -> viewer.sendMessage(labels.field("sample.changed"));
            }
            if (action == Action.FIX && !page.deadlines.isClosed()) {
                page.changed.set(true);
                page.refresh.run();
            }
        })).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "通知玩家留样处理结果失败。", TaskFuture.unwrapException(failure));
            }
        });
    }
}
