package org.zexnocs.teaneko.mc.feature.breeding;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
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
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.List;
import java.util.function.BiConsumer;

/**
 * 在方块和物品服务就绪后接入改土、农田保护、旧种子更新与拾种引导。关闭时一并注销所有事件。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
@TeaNekoInitializer(dependsOn = {FoliaBlockService.class, IFoliaItemRegistry.class, FoliaStationService.class})
final class CropEvents implements ITeaNekoInitializer {
    private final Handler handler;
    private final RegistrationSlot<Handler> listener = new RegistrationSlot<>("育种田事件", HandlerList::unregisterAll);

    CropEvents(IFoliaItemRegistry items, FoliaBlockService blocks, BreedingField field, CropField plots,
               FoliaExecutionService execution, ILogger logger, CropBreeding breeding) {
        handler = new Handler(items, blocks, field, plots, execution, logger, breeding);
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
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    record Handler(IFoliaItemRegistry items, FoliaBlockService blocks, BreedingField field, CropField plots,
                   FoliaExecutionService execution, ILogger logger, CropBreeding breeding) implements Listener {
        private static final NamespacedKey SHOWN = new NamespacedKey("teaneko", "crop/first_seed_field");

        /**
         * 仅在方块和物品使用都获准时处理主手基肥。拦截原版行为后复核在线玩家和当前手持物。
         *
         * @param event 玩家对耕地的交互事件
         */
        @EventHandler(priority = EventPriority.HIGHEST)
        public void interact(PlayerInteractEvent event) {
            var block = event.getClickedBlock();
            if (block == null || block.getType() != Material.FARMLAND || event.useInteractedBlock() == Event.Result.DENY) {
                return;
            }
            if (event.getAction() == Action.PHYSICAL) {
                if (managed(block) != null) {
                    event.setCancelled(true);
                }
                return;
            }
            if (event.getAction() == Action.LEFT_CLICK_BLOCK && event.getHand() == EquipmentSlot.HAND
                    && event.getItem() == null) {
                var instance = managed(block);
                if (instance != null) {
                    var player = event.getPlayer();
                    var ref = new FoliaOnlinePlayerRef(player.getUniqueId(), player.getName());
                    execution.visitOwnedPlayer(ref, (ignored, owned) -> {
                        if (field.pullWeed(owned, block, instance)) {
                            event.setCancelled(true);
                        }
                    });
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
                player.sendMessage("开辟育种田失败，请联系管理员。");
                logger.error("育种田", "使用硝磷基肥失败。", failure);
            }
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
            if (event.getTo() == Material.DIRT && managed(event.getBlock()) != null) {
                event.setCancelled(true);
            }
        }

        /** @param event 从任意方向搭建时按落点保护已有植株和到期的子代 */
        @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
        public void above(BlockPlaceEvent event) {
            try {
                visitFieldsBelow(event, (soil, instance) -> {
                    var hand = event.getItemInHand();
                    if (items.hasIdentity(hand) && items.keyOf(hand).filter(NekoCrops.RACK::equals).isPresent()) {
                        // 杂交架已经由方块服务调用 CropRack.placementProblem 校验。
                        return;
                    }
                    if (!field.buildingBlock(hand) || !plots.canCover(soil, instance)) {
                        event.setCancelled(true);
                        event.getPlayer().sendMessage("这格育种田要留给作物，空手潜行右键可查看。");
                    }
                });
            } catch (RuntimeException failure) {
                event.setCancelled(true);
                event.getPlayer().sendMessage("无法确认育种田状态，已取消放置。");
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

        /** @param event 拆除顺序从上到下，避免留下悬空的杂交架 */
        @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
        public void breakSoil(BlockBreakEvent event) {
            var soil = event.getBlock();
            if (managed(soil) != null && blocks.find(soil.getRelative(BlockFace.UP))
                    .filter(instance -> instance.type().equals(NekoCrops.RACK)).isPresent()) {
                event.setCancelled(true);
                event.getPlayer().sendMessage("请先拆下杂交架。");
            }
        }

        /** @return 当前区域的育种田实例，普通耕地和其他方块返回空值 */
        private @Nullable FoliaBlockInstance managed(Block block) {
            if (block.getType() != Material.FARMLAND) {
                return null;
            }
            return blocks.find(block).filter(value -> value.type().equals(NekoCrops.FIELD)).orElse(null);
        }

        /** @param event 玩家进入实体执行域后，刷新背包中仍使用旧说明的品系种子 */
        @EventHandler(priority = EventPriority.HIGH)
        public void onJoin(PlayerJoinEvent event) {
            var inventory = event.getPlayer().getInventory();
            var contents = inventory.getContents();
            for (int slot = 0; slot < contents.length; slot++) {
                refreshSeed(inventory, slot, contents[slot]);
            }
        }

        /** @param event 旧种子从箱子等处进入背包时只检查变动的槽位，不改写容器或事件里的副本 */
        @EventHandler
        public void onSlotChange(PlayerInventorySlotChangeEvent event) {
            if (event.getNewItemStack().getType() != Material.PAPER) {
                return;
            }
            var inventory = event.getPlayer().getInventory();
            int slot = event.getSlot();
            if (slot >= 0 && slot < inventory.getSize()) {
                refreshSeed(inventory, slot, inventory.getItem(slot));
            }
        }

        /** 先核对真实槽位里的物品。刷新后的说明不会再次命中，损坏的旧种子保持原样。 */
        private void refreshSeed(PlayerInventory inventory, int slot, @Nullable ItemStack stack) {
            if (stack == null || stack.isEmpty() || !stack.getPersistentDataContainer().has(ICropSeedItem.STRAIN)
                    || !(stack.getItemMeta().itemName() instanceof TextComponent name)
                    || stack.getPersistentDataContainer().has(ICropSeedItem.DISPLAY)) {
                return;
            }
            try {
                var key = items.keyOf(stack).orElse(null);
                if (key == null || !breeding.seedKeys().contains(key)
                        || !name.content().equals(NekoCrops.OLD_SEED_NAMES.get(key))
                        && !name.content().equals(breeding.species(key).seedName())) {
                    return;
                }
                var changes = new FoliaInventoryChanges();
                changes.add(inventory, slot, stack, ICropSeedItem.refresh(stack, key, breeding));
                changes.commit();
            } catch (IllegalArgumentException failure) {
                logger.error("育种田", "无法识别背包第 " + (slot + 1) + " 格的旧种子，已保留原物品。", failure);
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
                player.sendActionBar(Component.text("火药和骨粉合成硝磷基肥。" + NekoCrops.RACK_RECIPE,
                        NamedTextColor.GOLD));
                data.set(SHOWN, PersistentDataType.BOOLEAN, true);
            }
        }
    }
}
