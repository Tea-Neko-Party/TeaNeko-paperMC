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
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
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
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/**
 * 普通耕地的原地转化、播种、观察与收获入口。只有当前事件同时拥有玩家和方块时才修改手持物与田间记录。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.2.0
 * @version MC-1.4.0
 */
@Component
final class BreedingField implements IFoliaBlockDefinition {
    private final CropField field;
    private final LegacyCropRacks legacy;
    private final CropBreeding breeding;
    private final IFoliaItemRegistry items;
    private final FoliaBlockService blocks;
    private final FoliaExecutionService execution;
    private final FoliaMenuService menus;
    private final ILogger logger;

    BreedingField(CropField field, CropBreeding breeding, IFoliaItemRegistry items, FoliaBlockService blocks,
                  FoliaExecutionService execution, FoliaMenuService menus, ILogger logger, LegacyCropRacks legacy) {
        this.field = field;
        this.legacy = legacy;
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
            player.sendActionBar(text("请选择上方没有作物或架子的普通耕地。", YELLOW));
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
        player.sendActionBar(text("已开辟育种田", GREEN));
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

    /** 破坏育种田时成熟株掉落与空手收获相同的种子和产物，杂草按拔除规则返种。 */
    @Override
    public List<ItemStack> drops(Block block, FoliaBlockInstance instance, Supplier<ItemStack> defaultItem) {
        long now = System.currentTimeMillis();
        var plant = field.current(block, instance, now).plant();
        var dirt = ItemStack.of(Material.DIRT);
        if (plant != null && (plant.matureAt() <= now || plant.weed(now) > 0)) {
            var drops = new ArrayList<ItemStack>();
            drops.add(dirt);
            drops.addAll(harvest(plant, now).stacks());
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
        var placeBlock = new AtomicBoolean();
        execution.visitOwnedPlayer(interaction.player(), (reference, player) -> {
            var hand = player.getInventory().getItemInMainHand();
            boolean mayUse = interaction.itemAllowed() && canFarm(player);
            if (mayUse && buildingBlock(hand)) {
                placeBlock.set(true);
                return;
            }
            long now = System.currentTimeMillis();
            var plot = field.current(block, instance, now);
            if (plot.plant() == null && !plot.supported() && CropField.covered(block)) {
                player.sendActionBar(text("请先移开育种田上方的方块，再播种或搭架。", YELLOW));
                return;
            }
            if (interaction.sneaking()) {
                inspect(reference, block, instance, plot, now);
                return;
            }
            if (!mayUse) {
                return;
            }
            if (plot.plant() != null) {
                if (hand.isEmpty()) {
                    collect(player, block, instance, plot, plot.plant(), now);
                } else {
                    player.sendActionBar(text("田里已有作物，潜行右键查看，空手右键收获。", YELLOW));
                }
            } else if (plot.supported()) {
                player.sendActionBar(text("空架等待两株成熟亲本，潜行右键查看。手动播种请先拆架。", YELLOW));
            } else if (hand.isEmpty()) {
                player.sendActionBar(text("这里是育种田。持种右键播种，放置杂交架后可杂交。", GREEN));
            } else {
                placeBlock.set(sowOrPlaceSupport(player, block, instance, plot, hand, now));
            }
        });
        return !placeBlock.get();
    }

    /**
     * 按主手的真实物品身份决定空田操作，不按模型和展示名称推断品系。
     *
     * @return 是否应交给原版放置流程搭架，其他情况都已就地处理
     */
    private boolean sowOrPlaceSupport(Player player, Block block, FoliaBlockInstance instance, CropFieldState plot,
                                      ItemStack hand, long now) {
        CropStrain seed = null;
        try {
            var identity = items.keyOf(hand);
            if (identity.isEmpty()) {
                seed = breeding.starter(hand.getType()).orElse(null);
            } else if (identity.get().equals(NekoCrops.RACK)) {
                return true;
            } else if (breeding.seedKeys().contains(identity.get())) {
                seed = ICropSeedItem.read(hand, identity.get(), breeding);
            }
        } catch (IllegalArgumentException failure) {
            player.sendMessage("种子身份或品系数据无法识别，已保留原物品。");
            return false;
        }
        if (seed == null) {
            player.sendActionBar(text("请使用育种种子、原版小麦种子或蒲公英播种，搭架后可杂交。", YELLOW));
            return false;
        }
        var type = breeding.species(seed.species());
        var plant = CropPlant.start(type, seed, now, null);
        var after = plot.planted(plant);
        field.change(block, instance, plot, after, consumeOne(player, hand), now);
        playSound(block, Sound.ITEM_CROP_PLANT, 1.0f);
        player.sendActionBar(text("已种下" + type.name() + " · " + CropText.risk(seed)
                + " · 无干扰约 " + CropText.duration(seed.growthMillis()), GREEN));
        return false;
    }

    /** 空手左键只处理已经变草的田地，点木架本体仍走正常拆架流程。 */
    boolean pullWeed(Player player, Block block, FoliaBlockInstance instance) {
        if (!canFarm(player) || !player.getInventory().getItemInMainHand().isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        var plot = field.current(block, instance, now);
        var plant = plot.plant();
        if (plant == null || plant.weed(now) == 0) {
            return false;
        }
        collect(player, block, instance, plot, plant, now);
        return true;
    }

    /** 所有品系和产物共用一份槽位计划。任意一堆放不下时，背包和原植株都保持不变。 */
    private void collect(Player player, Block block, FoliaBlockInstance instance, CropFieldState plot,
                         CropPlant plant, long now) {
        if (plant.matureAt() > now && plant.weed(now) == 0) {
            var name = breeding.species(plant.strain().species()).name();
            player.sendActionBar(text(name + " · " + plant.progress(now), GREEN));
            return;
        }
        var harvest = harvest(plant, now);
        var inventory = player.getInventory();
        var original = inventory.getStorageContents();
        var planned = original.clone();
        int limit = inventory.getMaxStackSize();
        for (var stack : harvest.stacks()) {
            if (FoliaInventoryPacking.fitBatches(planned, stack, limit, stack.getAmount(), 1) != 1) {
                player.sendMessage(plant.weed(now) > 0 ? "背包装不下退化种，杂草留在原处。"
                        : "背包放不下全部种子和产物，作物已保留在田里。");
                return;
            }
        }
        var changes = new FoliaInventoryChanges();
        for (int i = 0; i < planned.length; i++) {
            if (planned[i] != original[i]) {
                changes.add(inventory, i, original[i], planned[i]);
            }
        }
        field.change(block, instance, plot, plot.cleared(now), changes, now);
        var type = breeding.species(plant.strain().species());
        if (plant.weed(now) > 0) {
            player.sendActionBar(text("已拔除" + plant.weedName() + "，取回一粒退化的" + type.seedName(), GOLD));
            return;
        }
        player.sendActionBar(text("收获 " + type.seedName() + " × " + harvest.seeds()
                + " · " + type.product().name() + " × " + harvest.products(), GOLD));
    }

    /**
     * 每株播种时分配的标识随田块保存。按固定顺序判定产物、结籽和附加特性，满包、重载或挖掘不重抽。
     *
     * @param plant 成熟植株或已变草的原株
     * @param now 当前结算时刻
     * @return 按品系分别合堆的种子与仅由物种决定的产物
     */
    private Harvest harvest(CropPlant plant, long now) {
        var strain = plant.strain();
        var type = breeding.species(strain.species());
        if (plant.weed(now) > 0) {
            var seed = ICropSeedItem.create(items, type, plant.degraded(), 1);
            return new Harvest(List.of(seed), 1, 0);
        }
        var rolls = new Random(plant.id().getMostSignificantBits() ^ plant.id().getLeastSignificantBits());
        int products = rolls.nextDouble() < strain.extraYield() ? 2 : 1;
        int seeds = 0;
        double chance = strain.seedChance();
        for (int attempt = 0; attempt < 2; attempt++) {
            if (rolls.nextDouble() < chance) {
                seeds++;
            }
        }
        if (seeds == 0 && strain.level("reserve") > 0) {
            seeds = 1;
        }
        if (seeds > 0 && rolls.nextInt(100) < type.bonusSeedPercent().applyAsInt(strain)) {
            seeds++;
        }
        var groups = breeding.systems().seeds(plant, seeds, rolls);
        var stacks = new ArrayList<ItemStack>(groups.size() + 1);
        groups.forEach((child, count) -> stacks.add(ICropSeedItem.create(items, type, child, count)));
        stacks.add(type.product().factory().apply(items, products));
        return new Harvest(List.copyOf(stacks), seeds, products);
    }

    /**
     * 本次区域交互独占的收成，不随植株持久化。
     *
     * @param stacks 按品系排列的种子及末尾不携带基因的产物
     * @param seeds 各品系种子总数
     * @param products 产物总数
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.1
     * @version MC-1.4.0
     */
    private record Harvest(List<ItemStack> stacks, int seeds, int products) {
    }

    /** 观察界面只保留不可变值。执行清苗或恢复耕地前重新核对目标。 */
    private void inspect(FoliaOnlinePlayerRef player, Block block, FoliaBlockInstance instance,
                         CropFieldState plot, long now) {
        var position = FoliaBlockPosition.capture(block);
        var neighbors = field.neighbors(block, now);
        menus.openForViewer(player, "", viewer -> {
            var journal = new CropJournal(viewer.hasResourcePack());
            return new CropInspection(breeding, items, menus, journal, plot, neighbors, now,
                    current -> modify(current, position, instance, plot)).layout();
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "打开田间观察界面失败。", TaskFuture.unwrapException(failure));
            }
        });
    }

    /** 旧菜单不能操作新植株或已重新开辟的地块。交互距离按玩家当前属性计算。 */
    private void modify(Player player, FoliaBlockPosition position, FoliaBlockInstance expected, CropFieldState shown) {
        player.closeInventory();
        var world = player.getWorld();
        var reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        var eye = player.getEyeLocation();
        double dx = eye.getX() - Math.clamp(eye.getX(), position.x(), position.x() + 1);
        double dy = eye.getY() - Math.clamp(eye.getY(), position.y(), position.y() + 1);
        double dz = eye.getZ() - Math.clamp(eye.getZ(), position.z(), position.z() + 1);
        if (!canFarm(player) || reach == null || !position.worldId().equals(world.getUID())
                || dx * dx + dy * dy + dz * dz > reach.getValue() * reach.getValue()
                || !Bukkit.isOwnedByCurrentRegion(world, position.chunkX(), position.chunkZ())) {
            player.sendMessage("请回到育种田旁重新查看。");
            return;
        }
        if (!execution.visitLoadedBlock(world, position, block -> {
            if (block.getType() != carrier() || blocks.find(block).filter(expected::equals).isEmpty()) {
                player.sendMessage("育种田已经变动，请重新查看。");
                return;
            }
            long now = System.currentTimeMillis();
            var current = field.current(block, expected, now);
            if (shown.supported() != current.supported() || shown.plant() == null && current.supported()) {
                player.sendMessage("杂交架状态已改变，请重新查看。");
                return;
            }
            if (current.plant() == null && CropField.covered(block)) {
                player.sendMessage("请先移开育种田上方的方块。");
                return;
            }
            var plant = current.plant();
            if (shown.plant() == null) {
                if (plant != null || current.emptySince() != shown.emptySince()) {
                    player.sendMessage("这格田的状态已改变，请重新查看。");
                    return;
                }
                if (blocks.detach(block, FoliaBlockRemoval.PROGRAMMATIC).isEmpty()) {
                    player.sendMessage("育种田已经变动，请重新查看。");
                    return;
                }
                playSound(block, Sound.ITEM_HOE_TILL, 1.0f);
                player.sendActionBar(text("已恢复普通耕地，基肥不返还。", GREEN));
                return;
            }
            if (plant == null || !plant.id().equals(shown.plant().id())
                    || plant.pedigree() == null || plant.matureAt() <= now || plant.weed(now) > 0) {
                player.sendMessage("原来的幼苗已变动或成熟，请重新查看。");
                return;
            }
            field.change(block, expected, current, current.cleared(now), new FoliaInventoryChanges(), now);
            player.sendActionBar(text(current.supported() ? "已清苗，空架重新等待花粉。" : "已清苗，育种田可重新播种。", GREEN));
        })) {
            player.sendMessage("育种田所在区块已卸载。");
        }
    }
}
