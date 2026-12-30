package org.zexnocs.teaneko.mc.feature.breeding;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.GameRules;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.station.FoliaStationService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;

/**
 * 在方块和物品服务就绪后接入改土、农田保护、种源掉落、育种物品更新与拾种引导。关闭时一并注销所有事件。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaBlockService.class, IFoliaItemRegistry.class, FoliaStationService.class})
final class CropEvents implements ITeaNekoInitializer {
    private final Handler handler;
    private final RegistrationSlot<Handler> listener = new RegistrationSlot<>("育种田事件", HandlerList::unregisterAll);

    CropEvents(IFoliaItemRegistry items, FoliaBlockService blocks, BreedingField field, CropField plots,
               FoliaExecutionService execution, ILogger logger, CropBreeding breeding, CropLabels labels, NekoCrops crops) {
        handler = new Handler(items, blocks, field, plots, execution, logger, breeding, labels, crops.products);
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> handler,
                events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        listener.close();
    }

    /**
     * 在事件所属区域处理已登记的育种田，其他地块维持原版规则。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.1.0
     * @version MC-1.14.0
     */
    record Handler(IFoliaItemRegistry items, FoliaBlockService blocks, BreedingField field, CropField plots,
                   FoliaExecutionService execution, ILogger logger, CropBreeding breeding, CropLabels labels,
                   Set<NamespacedKey> products) implements Listener {
        private static final NamespacedKey SHOWN = new NamespacedKey("teaneko", "crop/first_seed_field");
        private static final NamespacedKey MOSS_SHOWN = new NamespacedKey("teaneko", "crop/first_night_moss");
        private static final NamespacedKey EMPTY_LOOT = NamespacedKey.minecraft("empty");

        /**
         * 在普通僵尸的死亡现场独立追加种袋，允许原稀有掉落同时命中。玩家归属只看击杀记录，
         * 抢夺看实际伤害来源。环境致死或攻击者已不在本区域时不读取异域装备。
         *
         * @param event 含原版掉落物和致死来源的死亡事件
         */
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void dropNightMoss(EntityDeathEvent event) {
            if (event.getEntityType() != EntityType.ZOMBIE || !(event.getEntity() instanceof Zombie zombie)
                    || zombie.getKiller() == null
                    || !Boolean.TRUE.equals(zombie.getWorld().getGameRuleValue(GameRules.MOB_DROPS))) {
                return;
            }
            var table = zombie.getLootTable();
            if (table == null || EMPTY_LOOT.equals(table.getKey())) {
                return;
            }
            int looting = 0;
            if (event.getDamageSource().getCausingEntity() instanceof LivingEntity attacker
                    && Bukkit.isOwnedByCurrentRegion(attacker)) {
                var equipment = attacker.getEquipment();
                if (equipment != null) {
                    looting = equipment.getItemInMainHand().getEnchantmentLevel(Enchantment.LOOTING);
                }
            }
            if (NekoCrops.dropsNightMoss(looting, ThreadLocalRandom.current())) {
                event.getDrops().add(items.create(NekoCrops.MOSS_SEED, 1));
            }
        }

        /**
         * 仅在方块和物品使用都获准时处理主手基肥。拦截原版行为后复核在线玩家和当前手持物。
         *
         * @param event 玩家对耕地的交互事件
         */
        @EventHandler(priority = EventPriority.HIGHEST)
        public void interact(PlayerInteractEvent event) {
            var block = event.getClickedBlock();
            if (block == null || event.useInteractedBlock() == Event.Result.DENY) {
                return;
            }
            if (event.getAction() == Action.LEFT_CLICK_BLOCK && event.getHand() == EquipmentSlot.HAND) {
                leftClick(event, block);
                return;
            }
            if (block.getType() != Material.FARMLAND) {
                return;
            }
            if (event.getAction() == Action.PHYSICAL) {
                if (managed(block) != null) {
                    event.setCancelled(true);
                }
                return;
            }
            if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                    || event.useItemInHand() == Event.Result.DENY || event.getItem() == null
                    || !items.hasIdentity(event.getItem())) {
                return;
            }
            var player = event.getPlayer();
            try {
                if (items.keyOf(event.getItem()).filter(NekoCrops.FERTILIZER::equals).isEmpty()) {
                    return;
                }
                event.setUseInteractedBlock(Event.Result.DENY);
                event.setUseItemInHand(Event.Result.DENY);
                var reference = new FoliaOnlinePlayerRef(player.getUniqueId(), player.getName());
                execution.visitOwnedPlayer(reference, (ignored, owned) -> field.fertilize(block, owned));
            } catch (RuntimeException failure) {
                event.setCancelled(true);
                player.sendMessage(labels.field("guide.openFailed"));
                logger.error("育种田", "使用硝磷基肥失败。", failure);
            }
        }

        /** 点架和点田使用同一目标。先取消挖掘，防止操作后继续破坏刚腾空的田块。 */
        private void leftClick(PlayerInteractEvent event, Block block) {
            var soil = block;
            if (block.getType() == Material.LIGHT || block.getType() == Material.OAK_FENCE_GATE) {
                var support = blocks.find(block).orElse(null);
                if (support == null || support.carrier() != block.getType() || !support.type().equals(NekoCrops.RACK)
                        || block.getY() <= block.getWorld().getMinHeight()) {
                    return;
                }
                soil = block.getRelative(BlockFace.DOWN);
            }
            var target = soil;
            var instance = managed(target);
            if (instance == null) {
                return;
            }
            boolean allowed = event.useItemInHand() != Event.Result.DENY;
            event.setCancelled(true);
            if (!allowed) {
                return;
            }
            var player = event.getPlayer();
            var reference = new FoliaOnlinePlayerRef(player.getUniqueId(), player.getName());
            execution.visitOwnedPlayer(reference, (ignored, owned) -> field.leftClick(owned, target, instance));
        }

        /** @param event 原版干燥时会把没有原版植株的田变回泥土，育种田需要保留 */
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void dry(BlockFadeEvent event) {
            if (event.getNewState().getType() == Material.DIRT && managed(event.getBlock()) != null) {
                event.setCancelled(true);
            }
        }

        /** @param event 生物踩踏时只保护已经施肥的地块 */
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void trample(EntityChangeBlockEvent event) {
            // 落沙取消事件会吞掉实体。双格保护由原生写入返回失败，让原版处理落地失败。
            if (event.getEntity() instanceof FallingBlock) {
                var target = event.getBlock();
                if (target.getType() == Material.FARMLAND && CropField.pending(target)
                        || target.getY() > target.getWorld().getMinHeight()
                        && CropField.pending(target.getRelative(BlockFace.DOWN))) {
                    return;
                }
            }
            if (event.getTo() == Material.DIRT && managed(event.getBlock()) != null
                    || removalProblem(event.getBlock()) != null) {
                event.setCancelled(true);
            }
        }

        /** 旧门载体转换前也不能让火焰移走待领田上的原架。 */
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void burn(BlockBurnEvent event) {
            if (removalProblem(event.getBlock()) != null) {
                event.setCancelled(true);
            }
        }

        /** 爆炸清单要在平台移除身份之前同时排除待领原田及其杂交架。 */
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void explode(EntityExplodeEvent event) {
            event.blockList().removeIf(block -> removalProblem(block) != null);
        }

        /** @param event 方块触发的爆炸，同样保留整批原田 */
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void explodeBlock(BlockExplodeEvent event) {
            event.blockList().removeIf(block -> removalProblem(block) != null);
        }

        /** 解除田块身份后已无法阻止离田，破坏预检时一并保护原格与待拆空架的供粉株。 */
        private @Nullable String removalProblem(Block block) {
            var type = block.getType();
            if ((type == Material.LIGHT || type == Material.OAK_FENCE_GATE)
                    && block.getY() > block.getWorld().getMinHeight()
                    && blocks.find(block).filter(above -> above.type().equals(NekoCrops.RACK)).isPresent()) {
                block = block.getRelative(BlockFace.DOWN);
            }
            if (block.getType() != Material.FARMLAND) {
                return null;
            }
            if (CropField.pending(block)
                    || CropField.HARVEST.read(block.getChunk(), FoliaBlockPosition.capture(block)).isPresent()) {
                return "sample.pending";
            }
            // 仅移除上格支架会留下原株，不会断粉。
            var instance = type == Material.FARMLAND ? managed(block) : null;
            if (instance != null && plots.read(block, instance).element() != null) {
                return "initial.stop";
            }
            return instance != null && plots.departureBlocked(block, instance, System.currentTimeMillis())
                    ? "sample.busy" : null;
        }

        /** @param event 从任意方向搭建时按落点保护已有植株和到期的子代 */
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void above(BlockPlaceEvent event) {
            try {
                visitFieldsBelow(event, (soil, instance) -> {
                    var hand = event.getItemInHand();
                    if (items.hasIdentity(hand) && items.keyOf(hand).filter(NekoCrops.RACK::equals).isPresent()) {
                        // 作物架已经由方块服务调用 CropRack.placementProblem 校验。
                        return;
                    }
                    if (!field.buildingBlock(hand) || !plots.canCover(soil, instance)) {
                        event.setCancelled(true);
                        event.getPlayer().sendMessage(labels.field("guide.blocked"));
                    }
                });
            } catch (RuntimeException failure) {
                event.setCancelled(true);
                event.getPlayer().sendMessage(labels.field("guide.unsafe"));
                logger.error("育种田", "验证育种田上方的放置失败。", failure);
            }
        }

        /** 校验所有实际落点，床等多格方块的另一端也可能落在育种田上。 */
        private void visitFieldsBelow(BlockPlaceEvent event, BiConsumer<Block, FoliaBlockInstance> visit) {
            var targets = event instanceof BlockMultiPlaceEvent multiple
                    ? multiple.getReplacedBlockStates().stream().map(BlockState::getBlock).toList()
                    : List.of(event.getBlockPlaced());
            for (var block : targets) {
                if (block.getY() <= block.getWorld().getMinHeight()) {
                    continue;
                }
                var soil = block.getRelative(BlockFace.DOWN);
                var instance = managed(soil);
                if (instance != null) {
                    visit.accept(soil, instance);
                    if (event.isCancelled()) {
                        return;
                    }
                }
            }
        }

        /** @param event 拆除顺序从上到下，避免留下悬空的作物架 */
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void breakSoil(BlockBreakEvent event) {
            var soil = event.getBlock();
            // 创造和不产生掉落的挖掘不会进入 drops，必须在原版移块前保护已经定收的田。
            var problem = removalProblem(soil);
            if (problem != null) {
                event.setCancelled(true);
                event.getPlayer().sendMessage(labels.field(problem));
            } else if ((soil.getType() == Material.LIGHT || soil.getType() == Material.OAK_FENCE_GATE)
                    && blocks.find(soil).filter(above -> above.type().equals(NekoCrops.RACK)).isPresent()
                    || managed(soil) != null && blocks.find(soil.getRelative(BlockFace.UP))
                    .filter(above -> above.type().equals(NekoCrops.RACK)).isPresent()) {
                event.setCancelled(true);
                event.getPlayer().sendMessage(labels.field("guide.dismount"));
            }
        }

        /** @return 当前区域的育种田实例，普通耕地和其他方块返回空值 */
        private @Nullable FoliaBlockInstance managed(Block block) {
            if (block.getType() != Material.FARMLAND) {
                return null;
            }
            return blocks.find(block).filter(value -> value.type().equals(NekoCrops.FIELD)).orElse(null);
        }

        /** @param event 玩家进入实体执行域后，刷新背包中仍使用旧说明的育种物品 */
        @EventHandler(priority = EventPriority.HIGH)
        public void onJoin(PlayerJoinEvent event) {
            var inventory = event.getPlayer().getInventory();
            var contents = inventory.getContents();
            for (int slot = 0; slot < contents.length; slot++) {
                refreshItem(inventory, slot, contents[slot]);
            }
        }

        /** @param event 育种物品从箱子等处进入背包时只检查变动的槽位，不改写容器或事件里的副本 */
        @EventHandler
        public void onSlotChange(PlayerInventorySlotChangeEvent event) {
            if (event.getNewItemStack().isEmpty()) {
                return;
            }
            var inventory = event.getPlayer().getInventory();
            int slot = event.getSlot();
            if (slot < 0 || slot >= inventory.getSize()
                    || !NekoCrops.MOSS_SEED.equals(refreshItem(inventory, slot, inventory.getItem(slot)))) {
                return;
            }
            var player = event.getPlayer();
            var data = player.getPersistentDataContainer();
            if (!data.has(MOSS_SHOWN)) {
                var seed = breeding.species(NekoCrops.MOSS_SEED).seedName();
                player.sendActionBar(Component.text(labels.field("guide.first_moss", Map.of("seed", seed)), labels.action));
                data.set(MOSS_SHOWN, PersistentDataType.BOOLEAN, true);
            }
        }

        /** @return 真实槽中通过身份及品系校验的育种物品，未识别或损坏时不触发获得提示 */
        private @Nullable NamespacedKey refreshItem(PlayerInventory inventory, int slot, @Nullable ItemStack stack) {
            if (stack == null || !items.hasIdentity(stack)) {
                return null;
            }
            try {
                var key = items.keyOf(stack).orElseThrow();
                ItemStack result;
                if (breeding.seedKeys().contains(key)) {
                    result = ICropSeedItem.refresh(stack, key, breeding, labels);
                } else if (key.equals(NekoCrops.RACK) || key.equals(NekoCrops.FERTILIZER)
                        || products.contains(key)) {
                    var sample = items.create(key, 1).getItemMeta();
                    result = stack.clone();
                    if (!result.editMeta(meta -> {
                        meta.itemName(sample.itemName());
                        meta.lore(sample.lore());
                        meta.setItemModel(sample.getItemModel());
                    })) {
                        throw new IllegalStateException("无法更新育种物品：" + key);
                    }
                } else {
                    return null;
                }
                if (!stack.isSimilar(result)) {
                    var changes = new FoliaInventoryChanges();
                    changes.add(inventory, slot, stack, result);
                    changes.commit();
                }
                return key;
            } catch (IllegalArgumentException failure) {
                logger.error("育种田", "无法识别背包第 " + (slot + 1) + " 格的旧种子或物品，已保留原物品。", failure);
                return null;
            }
        }

        /** @param event 尚未取消的拾取事件 */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void show(EntityPickupItemEvent event) {
            if (!(event.getEntity() instanceof Player player)) {
                return;
            }
            var stack = event.getItem().getItemStack();
            if (stack.getType() != Material.WHEAT_SEEDS || items.hasIdentity(stack)) {
                return;
            }
            var data = player.getPersistentDataContainer();
            if (!data.has(SHOWN)) {
                player.discoverRecipe(NekoCrops.FERTILIZER);
                player.discoverRecipe(NekoCrops.RACK);
                player.sendActionBar(Component.text(labels.messages.text("guide.teaneko.recipe"),
                        NamedTextColor.GOLD));
                data.set(SHOWN, PersistentDataType.BOOLEAN, true);
            }
        }
    }
}
