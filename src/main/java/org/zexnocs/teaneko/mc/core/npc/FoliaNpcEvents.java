package org.zexnocs.teaneko.mc.core.npc;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import com.destroystokyo.paper.event.entity.EntityRemoveFromWorldEvent;
import io.papermc.paper.event.entity.EntityKnockbackEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.PistonMoveReaction;
import org.bukkit.entity.Mannequin;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseArmorEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityMountEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPortalEnterEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.BoundingBox;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaEntityRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcInteraction;
import org.zexnocs.teaneko.mc.core.npc.bridge.IFoliaNpcGesture;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 只监听真实人形。普通人形、其他连接和其他物品手势不接入本服务。
 * 所有世界及玩家读取都发生在事件原属区域，延迟开窗时重新核对对应连接和本体。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaNpcEvents implements Listener, AutoCloseable {
    private final FoliaNpcPopulation population;
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final FoliaMenuService menus;
    private final Logger logger;
    private final Consumer<UUID> forgetConfirmation;
    private final Map<UUID, Gesture> gestures = new ConcurrentHashMap<>();

    FoliaNpcEvents(FoliaNpcPopulation population, FoliaExecutionService execution, FoliaPlayerDirectory players,
                   FoliaMenuService menus, Logger logger, Consumer<UUID> forgetConfirmation) {
        this.population = population;
        this.execution = execution;
        this.players = players;
        this.menus = menus;
        this.logger = logger;
        this.forgetConfirmation = forgetConfirmation;
    }

    /**
     * #31 的部位点击与父事件共用处理列表，只注册一次。副手阻断原生装备，不重复开窗。
     * 既有取消、失效目标和不合法的点击一律没有角色动作。
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        if (!(event.getRightClicked() instanceof Mannequin entity)) {
            return;
        }
        var actor = population.identify(entity);
        if (actor == null) {
            return;
        }
        event.setCancelled(true);
        var player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND || !FoliaNpcTarget.hits(player, entity)) {
            return;
        }
        var viewer = players.referenceOf(player);
        var record = actor.status().record();
        var catalog = population.requireReady();
        var role = catalog.require(record);
        if (!actor.available(record, role)) {
            return;
        }
        var tick = player.getTicksLived();
        var last = gestures.get(viewer.uuid());
        if (last != null && last.tick() == tick && last.viewer().equals(viewer) && last.target().equals(actor.ref)) {
            return;
        }
        var held = new EnumMap<EquipmentSlot, ItemStack>(EquipmentSlot.class);
        for (var slot : new EquipmentSlot[]{EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
            var item = player.getInventory().getItem(slot);
            if (item != null && !item.isEmpty()) {
                held.put(slot, item.clone());
            }
        }
        var gesture = new Gesture(viewer, actor.ref, tick, held);
        gestures.put(viewer.uuid(), gesture);
        execution.runForPlayerLater(viewer, 2, ignored -> gestures.remove(viewer.uuid(), gesture))
                .whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        gestures.remove(viewer.uuid(), gesture);
                    }
                });
        if (!held.isEmpty()) {
            // 实际玩家对象具备同一加载器定义的接口才可清缓存。缺少引导时仍尽力拦截常规用物事件。
            if (!(player instanceof IFoliaNpcGesture nativeGesture)) {
                player.sendActionBar(Component.text(catalog.messages().text("npc.empty_hands")));
                return;
            }
            nativeGesture.teaneko$beginNpcGesture();
        }
        var action = new FoliaNpcInteraction(viewer, record, "greet", role.messages());
        menus.openSession(viewer, "", borrowed -> {
            if (!actor.available(record, role) || !execution.checkOwnedEntity(actor.ref, target -> {
                if (!actor.owns(target) || !FoliaNpcTarget.hits(borrowed, target)) {
                    return false;
                }
                actor.greet((Mannequin) target, record, role);
                return true;
            })) {
                throw new CancellationException("NPC 交互目标或原窗口已经失效。");
            }
            return role.handler().greet(action);
        }).whenComplete((session, failure) -> {
            if (failure == null) {
                actor.keep(record, role, session);
            } else if (!(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.log(Level.WARNING, "NPC 简介打开失败：" + record.name(), TaskFuture.unwrapException(failure));
            }
        });
    }

    /**
     * 原版对人形交互返回 PASS 时可能紧跟一次使用手中物品。只拦同连接、同持物、同一按键
     * 且射线仍命中原体的后续使用，转身或换物后不影响桶、食物和普通方块。
     */
    @EventHandler(priority = EventPriority.LOWEST)
    public void heldItem(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        var player = event.getPlayer();
        var gesture = gestures.get(player.getUniqueId());
        if (gesture == null || event.getHand() == null || event.getItem() == null
                || Integer.compareUnsigned(player.getTicksLived() - gesture.tick(), 1) > 0
                || !players.isOnline(gesture.viewer()) || !gesture.viewer().equals(players.referenceOf(player))) {
            return;
        }
        var held = gesture.held().get(event.getHand());
        if (held != null && held.equals(event.getItem())
                && execution.checkOwnedEntity(gesture.target(), target -> FoliaNpcTarget.hits(player, target))) {
            gesture.held().remove(event.getHand());
            event.setUseItemInHand(Event.Result.DENY);
            event.setUseInteractedBlock(Event.Result.DENY);
        }
    }

    /** 活塞头伸出一格，即使没有待推方块也会扫过整个前格。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void extend(BlockPistonExtendEvent event) {
        if (sweepsBody(event.getBlock(), event.getDirection(), event.getBlocks(), true)) {
            event.setCancelled(true);
        }
    }

    /** #31 空列表回缩事件给出活塞朝向，有拉回方块时给出实际移动方向。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void retract(BlockPistonRetractEvent event) {
        var blocks = event.getBlocks();
        var movement = blocks.isEmpty() ? event.getDirection().getOppositeFace() : event.getDirection();
        if (sweepsBody(event.getBlock(), movement, blocks, false)) {
            event.setCancelled(true);
        }
    }

    /**
     * 在活塞所属区域只查询一次实体索引。先用整段外框取候选，再逐个碰撞盒复核，
     * 排除黏连结构的空隙和只会破碎的方块。回缩时推动实体的是厚四分之一格的头板背面。
     *
     * @param base 活塞底座
     * @param movement 本次实际移动方向
     * @param blocks 原生事件列出的移动及破碎方块
     * @param extending 是否伸出
     * @return 扫过范围内是否存在本轮认领的真身
     */
    private boolean sweepsBody(Block base, BlockFace movement, List<Block> blocks, boolean extending) {
        var world = base.getWorld();
        var offset = extending ? 1.0 : -0.75;
        var head = BoundingBox.of(base).shift(movement.getModX() * offset, movement.getModY() * offset,
                movement.getModZ() * offset);
        var bounds = head.clone();
        var shapes = new ArrayList<BoundingBox>();
        shapes.add(head);
        for (var block : blocks) {
            int x = block.getX();
            int z = block.getZ();
            if (!Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4) || !world.isChunkLoaded(x >> 4, z >> 4)
                    || block.getPistonMoveReaction() == PistonMoveReaction.BREAK) {
                continue;
            }
            for (var box : block.getCollisionShape().getBoundingBoxes()) {
                var swept = box.shift(x, block.getY(), z).expand(movement, 1);
                shapes.add(swept);
                bounds.union(swept);
            }
        }
        // 原生实体索引还会向四周各查两格，不能借此进入相邻执行域或加载区块。
        int minX = ((int) Math.floor(bounds.getMinX()) - 2) >> 4;
        int minZ = ((int) Math.floor(bounds.getMinZ()) - 2) >> 4;
        int maxX = ((int) Math.floor(bounds.getMaxX()) + 2) >> 4;
        int maxZ = ((int) Math.floor(bounds.getMaxZ()) + 2) >> 4;
        if (!Bukkit.isOwnedByCurrentRegion(world, minX, minZ, maxX, maxZ)) {
            return false;
        }
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!world.isChunkLoaded(x, z)) {
                    return false;
                }
            }
        }
        return !world.getNearbyEntities(bounds, entity -> {
            if (!(entity instanceof Mannequin) || !Bukkit.isOwnedByCurrentRegion(entity)
                    || population.identify(entity) == null) {
                return false;
            }
            var body = entity.getBoundingBox();
            return shapes.stream().anyMatch(body::overlaps);
        }).isEmpty();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void loaded(ChunkLoadEvent event) {
        population.loaded(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void entitiesLoaded(EntitiesLoadEvent event) {
        population.loaded(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void unloaded(ChunkUnloadEvent event) {
        population.unloaded(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void added(EntityAddToWorldEvent event) {
        if (event.getEntity() instanceof Mannequin mannequin) {
            population.inspect(mannequin);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void removed(EntityRemoveFromWorldEvent event) {
        if (event.getEntity() instanceof Mannequin mannequin) {
            population.departed(mannequin.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void quit(PlayerQuitEvent event) {
        var id = event.getPlayer().getUniqueId();
        gestures.remove(id);
        forgetConfirmation.accept(id);
        population.owners.invalidate(id);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void moved(PlayerTeleportEvent event) {
        population.owners.invalidate(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void died(PlayerDeathEvent event) {
        population.owners.invalidate(event.getEntity().getUniqueId());
    }

    /** 在原版攻击和装备逻辑之前保护本项目真身，不依赖创造模式可绕过的无敌标记。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void attack(PrePlayerAttackEntityEvent event) {
        if (population.identify(event.getAttacked()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void damage(EntityDamageEvent event) {
        if (population.identify(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void knockback(EntityKnockbackEvent event) {
        if (population.identify(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pickup(EntityPickupItemEvent event) {
        if (population.identify(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void equipment(BlockDispenseArmorEvent event) {
        if (population.identify(event.getTargetEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drops(EntityDeathEvent event) {
        if (population.identify(event.getEntity()) != null) {
            event.getDrops().clear();
            event.setDroppedExp(0);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void vehicle(EntityMountEvent event) {
        if (population.identify(event.getEntity()) != null || population.identify(event.getMount()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void portalEntry(EntityPortalEnterEvent event) {
        if (population.identify(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void portal(EntityPortalEvent event) {
        if (population.identify(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void relocate(EntityTeleportEvent event) {
        if (population.identify(event.getEntity()) != null) {
            event.setCancelled(true);
        }
    }

    /** 停用时清空尚未过期的手势，不影响已经转交给真实事务的其他功能。 */
    @Override
    public void close() {
        HandlerList.unregisterAll(this);
        gestures.clear();
    }

    /**
     * 同连接至多保留一份短时手势，持物是独立副本，只由该玩家实体域核对和消费。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Gesture(FoliaOnlinePlayerRef viewer, FoliaEntityRef target, int tick,
                           Map<EquipmentSlot, ItemStack> held) {
    }
}
