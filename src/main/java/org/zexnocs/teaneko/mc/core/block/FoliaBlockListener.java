package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.block.BlockState;
import org.bukkit.entity.FallingBlock;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockGuard;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaPaidPlacement;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementEvents;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementCost;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaRemoval;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Consumer;

/**
 * 把已通过 Bukkit 取消与交互检查的事件分派到本次启用的方块运行实例。
 * 普通方块预备独立掉落，受保护实物只在原生移块确实成功后同步交给扩展。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.13.0
 */
final class FoliaBlockListener implements Listener, AutoCloseable {
    // 旧引导可能已加载同名交互类，但没有新增的拆除桥。此时保留实物，不借用其他工具。
    private static final boolean SAME_BRIDGE =
            IFoliaRemoval.class.getClassLoader() == FoliaPlacementUse.class.getClassLoader();
    private final FoliaBlockRuntime blocks;
    private final IFoliaItemRegistry items;
    private final FoliaMessages messages;
    private final ConcurrentMap<FoliaBlockPosition, Placement> placements = new ConcurrentHashMap<>();
    private final ConcurrentMap<FoliaBlockPosition, BreakPlan> breaks = new ConcurrentHashMap<>();

    FoliaBlockListener(FoliaBlockRuntime blocks, IFoliaItemRegistry items, FoliaMessages messages) {
        this.blocks = blocks;
        this.items = items;
        this.messages = messages;
    }

    /** 在原版完成放置前确认有完整的单格方块定义。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void validatePlacement(BlockPlaceEvent event) {
        try {
            if (event instanceof BlockMultiPlaceEvent multiple
                    ? multiple.getReplacedBlockStates().stream().anyMatch(state -> occupied(state.getBlock()))
                    : occupied(event.getBlockPlaced())) {
                event.setCancelled(true);
                return;
            }
            if (!items.hasIdentity(event.getItemInHand())) {
                return;
            }
            var type = items.keyOf(event.getItemInHand()).orElseThrow();
            var definition = blocks.definition(type);
            if (definition == null || definition.programmaticOnly() || event instanceof BlockMultiPlaceEvent
                    || event.getBlockPlaced().getType() != definition.carrier()) {
                event.setCancelled(true);
                event.getPlayer().sendMessage(messages.text("block.teaneko.undefined"));
                return;
            }
            var problem = definition.placementProblem(event.getBlockPlaced());
            if (problem != null) {
                event.setCancelled(true);
                event.getPlayer().sendMessage(problem);
            } else if (definition instanceof IFoliaPaidPlacement paid && event.getPlayer().getGameMode() != GameMode.CREATIVE) {
                var unavailable = paid.paymentProblem();
                if (unavailable != null) {
                    event.setCancelled(true);
                    event.getPlayer().sendMessage(unavailable);
                    return;
                }
                if (event.getPlayer().getGameMode() != GameMode.SURVIVAL
                        || !FoliaPlacementCost.reserve(event, slot -> {
                    var block = event.getBlockPlaced();
                    var stack = event.getPlayer().getInventory().getItem(slot);
                    if (event.getPlayer().getGameMode() != GameMode.SURVIVAL || stack == null
                            || !stack.equals(event.getItemInHand()) || occupied(block)
                            || blocks.find(block).isPresent() || definition.placementProblem(block) != null) {
                        return false;
                    }
                    blocks.attach(block, type, stack.clone(), event, slot);
                    return true;
                })) {
                    event.setCancelled(true);
                    event.getPlayer().sendMessage(messages.text("block.teaneko.interaction_failed"));
                }
            } else if (definition instanceof IFoliaBlockGuard guard) {
                var position = FoliaBlockPosition.capture(event.getBlockPlaced());
                var ticket = UUID.randomUUID();
                if (!guard.beginPlacement(event.getBlockPlaced(), event.getPlayer(), ticket)) {
                    event.setCancelled(true);
                } else if (placements.putIfAbsent(position, new Placement(new WeakReference<>(event), ticket, guard)) != null) {
                    guard.abortPlacement(position, ticket, false);
                    event.setCancelled(true);
                }
            }
        } catch (RuntimeException failure) {
            event.setCancelled(true);
            event.getPlayer().sendMessage(messages.text("block.teaneko.unrecognized"));
            blocks.report("验证扩展方块放置失败。", failure);
        }
    }

    /** 受保护实物拆下后身份已撤，正式取证及清标仍需要保留其原格。 */
    private boolean occupied(Block block) {
        return guarded(block) || blocks.refillPending(block);
    }

    /** 最终取消检查通过后才写入身份，普通覆盖也会清理旧身份。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void placed(BlockPlaceEvent event) {
        if (FoliaPlacementCost.requested(event)) {
            return;
        }
        if (!event.isCancelled() && items.hasIdentity(event.getItemInHand())
                && event.getPlayer().getGameMode() != GameMode.CREATIVE
                && items.keyOf(event.getItemInHand()).map(blocks::definition).orElse(null) instanceof IFoliaPaidPlacement) {
            event.setCancelled(true);
            return;
        }
        FoliaPlacementEvents.after(event, this::finishPlacement);
    }

    /** 原生副手放置在最终校验后才可写入身份。常规放置仍在本次 MONITOR 内完成。 */
    private void finishPlacement(BlockPlaceEvent event) {
        Block block = event.getBlockPlaced();
        var position = FoliaBlockPosition.capture(block);
        var reservation = placements.get(position);
        if (reservation != null && (!reservation.event().refersTo(event) || !placements.remove(position, reservation))) {
            // 内层事件不能消耗同一坐标外层事件的预留。
            return;
        }
        if (event.isCancelled() || !event.canBuild()) {
            if (reservation != null) {
                reservation.guard().abortPlacement(position, reservation.ticket(), false);
            }
            return;
        }
        try {
            if (event instanceof BlockMultiPlaceEvent multiple) {
                removeAll(multiple.getReplacedBlockStates().stream().map(BlockState::getBlock).toList(),
                        FoliaBlockRemoval.REPLACED);
            } else {
                blocks.detach(block, FoliaBlockRemoval.REPLACED);
            }
            if (items.hasIdentity(event.getItemInHand())) {
                var key = items.keyOf(event.getItemInHand()).orElseThrow();
                var definition = blocks.definition(key);
                if (reservation != null && reservation.guard() != definition
                        || reservation == null && definition instanceof IFoliaBlockGuard) {
                    throw new IllegalStateException("扩展方块放置许可与最终身份不符：" + position);
                }
                blocks.attach(block, key, event.getItemInHand());
            } else if (reservation != null) {
                throw new IllegalStateException("通过预留的物品身份已变化：" + position);
            }
        } catch (RuntimeException failure) {
            if (reservation != null) {
                reservation.guard().abortPlacement(position, reservation.ticket(), true);
            }
            blocks.report("登记扩展方块失败。", failure);
        }
    }

    /** 用主手右键的不可变输入调用扩展，并尊重之前的交互拒绝。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void interacted(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND
                || event.getClickedBlock() == null
                || event.useInteractedBlock() == Event.Result.DENY && !items.hasIdentity(event.getItem())
                || FoliaPlacementUse.forTool(event.getItem()) != null) {
            return;
        }
        Block block = event.getClickedBlock();
        Consumer<RuntimeException> report = failure -> {
            event.setUseInteractedBlock(Event.Result.DENY);
            event.setUseItemInHand(Event.Result.DENY);
            try {
                event.getPlayer().sendMessage(messages.text("block.teaneko.interaction_failed"));
            } catch (RuntimeException feedback) {
                if (feedback != failure) {
                    failure.addSuppressed(feedback);
                }
            }
            blocks.report("执行扩展方块交互失败。", failure);
        };
        try {
            var instance = blocks.find(block).orElse(null);
            if (instance == null) {
                return;
            }
            var definition = blocks.definition(instance.type());
            var player = event.getPlayer();
            if (definition instanceof IFoliaBlockGuard guard
                    && items.keyOf(event.getItem()).filter(guard.breakTool()::equals).isPresent()) {
                if (!SAME_BRIDGE || !FoliaPlacementUse.Interaction.deferRemoval(event,
                        blocks.new Removal(block, instance, guard, player))) {
                    event.setUseInteractedBlock(Event.Result.DENY);
                    event.setUseItemInHand(Event.Result.DENY);
                    guard.breakRejected(player, IFoliaBlockGuard.Rejection.BLOCKED);
                }
                return;
            }
            if (event.useInteractedBlock() == Event.Result.DENY) {
                return;
            }
            if (block.getType() != instance.carrier()) {
                blocks.detach(block, FoliaBlockRemoval.REPLACED);
                return;
            }
            if (definition == null) {
                return;
            }
            var input = new FoliaBlockInteraction(
                    new FoliaOnlinePlayerRef(player.getUniqueId(), player.getName()), player.isSneaking(),
                    event.useItemInHand() != Event.Result.DENY);
            if (FoliaPlacementUse.Interaction.dispatch(event, report,
                    () -> definition.onInteract(block, instance, input))) {
                event.setUseInteractedBlock(Event.Result.DENY);
                event.setUseItemInHand(Event.Result.DENY);
            }
        } catch (RuntimeException failure) {
            report.accept(failure);
        }
    }

    /** 即使更早的监听器已取消，也要保留受保护实物的最终否决，防止之后反取消。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        try {
            var instance = blocks.find(block).orElse(null);
            if (instance == null) {
                return;
            }
            var definition = blocks.definition(instance.type());
            if (definition instanceof IFoliaBlockGuard guard) {
                if (!SAME_BRIDGE || !FoliaPlacementUse.guardBreak(event, instance.instanceId())) {
                    boolean explain = !event.isCancelled();
                    event.setCancelled(true);
                    if (explain) {
                        guard.breakRejected(event.getPlayer(), IFoliaBlockGuard.Rejection.TOOL_REQUIRED);
                    }
                }
                return;
            }
            if (blocks.refillPending(block)) {
                event.setCancelled(true);
                return;
            }
            if (event.isCancelled()) {
                return;
            }
            if (block.getType() != instance.carrier()) {
                blocks.detach(block, FoliaBlockRemoval.REPLACED);
                return;
            }
            if (definition == null) {
                throw new IllegalStateException("方块定义暂时不可用。");
            }
            var type = instance.type();
            List<ItemStack> drops = new ArrayList<>();
            if (event.isDropItems() && event.getPlayer().getGameMode() != GameMode.CREATIVE) {
                var declared = Objects.requireNonNull(
                        definition.drops(block, instance, () -> items.create(type, 1)),
                        "方块掉落声明不能返回空值。");
                for (var stack : declared) {
                    if (stack == null) {
                        throw new IllegalArgumentException("方块掉落列表不能包含空值。");
                    }
                    var copy = stack.clone();
                    if (copy.isEmpty() || !copy.getType().isItem() || copy.getAmount() < 1
                            || copy.getAmount() > copy.getMaxStackSize()) {
                        throw new IllegalArgumentException("方块掉落必须是堆叠上限内的有效物品。");
                    }
                    drops.add(copy);
                }
            }
            var position = FoliaBlockPosition.capture(block);
            var plan = new BreakPlan(new WeakReference<>(event), instance, List.copyOf(drops));
            if (breaks.putIfAbsent(position, plan) != null) {
                event.setCancelled(true);
                return;
            }
            event.setDropItems(false);
        } catch (RuntimeException failure) {
            event.setCancelled(true);
            if (SAME_BRIDGE) {
                FoliaPlacementUse.guardBreak(event, null);
            }
            event.getPlayer().sendMessage(messages.text("block.teaneko.break_failed"));
            blocks.report("准备扩展方块破坏失败。", failure);
        }
    }

    /** 取消路径仅丢弃预备计划；成功路径恰好移除一次身份。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void broken(BlockBreakEvent event) {
        Block block = event.getBlock();
        var position = FoliaBlockPosition.capture(block);
        var plan = breaks.get(position);
        if (plan == null || !plan.event().refersTo(event) || !breaks.remove(position, plan)) {
            return;
        }
        try {
            if (event.isCancelled() || blocks.find(block).filter(plan.instance()::equals).isEmpty()) {
                return;
            }
            blocks.detach(block, FoliaBlockRemoval.PLAYER_BREAK);
            for (var drop : plan.drops()) {
                block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.5, 0.5), drop);
            }
        } catch (RuntimeException failure) {
            blocks.report("清理已破坏的扩展方块失败。", failure);
        }
    }

    /** 坐标持久状态的载体在平台层保持固定，避免活塞只移动原版方块。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pistonExtended(BlockPistonExtendEvent event) {
        if (containsManaged(event.getBlocks())) {
            event.setCancelled(true);
        }
    }

    /** 回缩与推出使用同一坐标状态约束。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void pistonRetracted(BlockPistonRetractEvent event) {
        if (containsManaged(event.getBlocks())) {
            event.setCancelled(true);
        }
    }

    /** 在事件仍可取消时保护需要显式回收的实物，不影响周围普通方块。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectFromExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(this::guarded);
    }

    /** 方块引起的爆炸与实体爆炸使用相同的排除范围。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectFromExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(this::guarded);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectFromFire(BlockBurnEvent event) {
        if (guarded(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectFromFading(BlockFadeEvent event) {
        if (event.getNewState().getType() != event.getBlock().getType() && guarded(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void protectFromReplacement(EntityChangeBlockEvent event) {
        // #31 取消落地事件会直接消除落沙。由原生拒绝写入，让原版按实际掉落规则收尾。
        if (event.getEntity() instanceof FallingBlock && blocks.refillPending(event.getBlock())) {
            return;
        }
        if (event.getTo() != event.getBlock().getType() && occupied(event.getBlock())) {
            event.setCancelled(true);
        }
    }

    private boolean guarded(Block block) {
        var current = blocks.find(block).orElse(null);
        return current != null && blocks.definition(current.type()) instanceof IFoliaBlockGuard;
    }

    /** 只处理最终爆炸列表中的方块，保护插件移除的条目不受影响。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exploded(EntityExplodeEvent event) {
        removeAll(event.blockList(), FoliaBlockRemoval.EXPLOSION);
    }

    /** 处理方块触发的爆炸。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void exploded(BlockExplodeEvent event) {
        removeAll(event.blockList(), FoliaBlockRemoval.EXPLOSION);
    }

    /** 自然烧毁会移除对应的持久身份。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void burned(BlockBurnEvent event) {
        removeAll(List.of(event.getBlock()), FoliaBlockRemoval.REPLACED);
    }

    /** 融化或自然消退的材质变化会结束旧实例。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void faded(BlockFadeEvent event) {
        if (event.getNewState().getType() != event.getBlock().getType()) {
            removeAll(List.of(event.getBlock()), FoliaBlockRemoval.REPLACED);
        }
    }

    /** 实体移除或覆盖载体时结束旧实例。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void entityChanged(EntityChangeBlockEvent event) {
        if (event.getTo() != event.getBlock().getType() && !blocks.refillPending(event.getBlock())) {
            removeAll(List.of(event.getBlock()), FoliaBlockRemoval.REPLACED);
        }
    }

    /** 恢复当前区域内加载的持久记录。 */
    @EventHandler
    public void loaded(ChunkLoadEvent event) {
        blocks.loaded(event.getChunk());
    }

    /** 在区块容器失效前结束其调度和运行期资源。 */
    @EventHandler
    public void unloaded(ChunkUnloadEvent event) {
        blocks.unloaded(event.getChunk());
    }

    /** 清理事件分派期间拥有的预备计划。 */
    @Override
    public void close() {
        placements.forEach((position, plan) -> plan.guard().abortPlacement(position, plan.ticket(), true));
        placements.clear();
        breaks.clear();
    }

    /** 无法读取身份时保留载体，避免移动后留下无法归属的持久状态。 */
    private boolean containsManaged(List<Block> affected) {
        for (var block : affected) {
            try {
                if (blocks.find(block).isPresent()) {
                    return true;
                }
            } catch (RuntimeException failure) {
                blocks.report("读取活塞路径中的扩展方块失败，已取消移动。", failure);
                return true;
            }
        }
        return false;
    }

    /** 单个损坏记录不妨碍同次爆炸中其他记录的清理。 */
    private void removeAll(List<Block> affected, FoliaBlockRemoval reason) {
        for (var block : affected) {
            try {
                if (!blocks.refillPending(block)) {
                    blocks.detach(block, reason);
                }
            } catch (RuntimeException failure) {
                blocks.report("清理已移除方块的持久身份失败。", failure);
            }
        }
    }

    /**
     * 仅在一次同步破坏事件分派期间持有的独立物品副本。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.0.0
     * @version MC-1.12.0
     */
    private record BreakPlan(WeakReference<BlockBreakEvent> event, FoliaBlockInstance instance,
                             List<ItemStack> drops) {
    }

    /**
     * 弱引用只用于匹配同一次分派，避免延长事件中的玩家和方块寿命。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Placement(WeakReference<BlockPlaceEvent> event, UUID ticket, IFoliaBlockGuard guard) {
    }
}
