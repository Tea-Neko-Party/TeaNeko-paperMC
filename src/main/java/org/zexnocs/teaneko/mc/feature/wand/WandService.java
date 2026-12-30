package org.zexnocs.teaneko.mc.feature.wand;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaPaidPlacement;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.placement.FoliaPlacementService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;
import org.zexnocs.teaneko.mc.core.render.FoliaLocalPreview;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;

import java.util.Comparator;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 手杖点击与预览共用的选面入口。只有同批引导已接管真实玩家输入时，才为本轮物品身份绑定右键。
 * 可选展示端独立订阅，未安装展示能力不改变实际放置及结算。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
@TeaNekoInitializer(dependsOn = {FoliaPlacementService.class, FoliaBlockService.class,
        IFoliaItemRegistry.class, IFoliaBlockDeclarations.class, FoliaExecutionService.class, FoliaPlayerDirectory.class})
final class WandService implements ITeaNekoInitializer {
    private final WandContent content;
    private final IFoliaItemRegistry items;
    private final IFoliaBlockDeclarations blocks;
    private final FoliaPlacementService service;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final RegistrationSlot<Tools> tools = new RegistrationSlot<>("建筑手杖", Tools::close);

    WandService(WandContent content, IFoliaItemRegistry items, IFoliaBlockDeclarations blocks,
                FoliaPlacementService service, FoliaPlayerDirectory players, FoliaExecutionService execution,
                ILogger logger) {
        this.content = content;
        this.items = items;
        this.blocks = blocks;
        this.service = service;
        this.players = players;
        this.execution = execution;
        this.logger = logger;
    }

    /** 仅收集允许玩家放置的非机器项目方块，避免用普通玻璃等载体去猜机器身份。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        var allowed = blocks.blockDefinitions().stream()
                .filter(block -> !block.programmaticOnly() && !(block instanceof WorkshopMachine)).toList();
        var placeable = allowed.stream().map(IFoliaBlockDefinition::key).collect(Collectors.toUnmodifiableSet());
        var paid = allowed.stream().filter(IFoliaPaidPlacement.class::isInstance)
                .map(IFoliaBlockDefinition::key).collect(Collectors.toUnmodifiableSet());
        tools.register(() -> new Tools(service.placement(), placeable, paid), active -> {
            if (!paid.isEmpty()) {
                plugin.getServer().getPluginManager().registerEvents(active, plugin);
            }
            active.binding = FoliaPlacementUse.bind(stack -> tools.current() == active && holding(stack),
                    event -> clicked(active, event), (player, reason) -> {
                        if (available(active, player)) {
                            var key = switch (reason) {
                                case INTERACTION_DENIED -> "wand.teaneko.interaction_denied";
                                case CHANGED -> "wand.teaneko.changed";
                            };
                            player.sendActionBar(Component.text(content.messages.text(key)));
                        }
                    });
        });
    }

    /** @return 主手为当前登记的暮铃手杖，损坏标记不能凭外观激活 */
    boolean holding(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || stack.getType() != Material.ECHO_SHARD) {
            return false;
        }
        try {
            return items.keyOf(stack).filter(DUSK_BELL_WAND::equals).isPresent();
        } catch (IllegalArgumentException invalidIdentity) {
            return false;
        }
    }

    /** 由本轮实放白名单生成一次声明。只发布真实物品的材料和版本，机器或纯程序放置物不在其中。 */
    FoliaLocalPreview.Definition localRules() {
        var allowed = tools.requireReady().placeable.stream()
                .sorted(Comparator.comparing(NamespacedKey::asString))
                .map(this::identity).toList();
        return new FoliaLocalPreview.Definition(identity(DUSK_BELL_WAND), content.limit, allowed);
    }

    private ILocalPreviewPacket.Item identity(NamespacedKey key) {
        var sample = items.create(key, 1);
        return new ILocalPreviewPacket.Item(key.asString(), items.definitionVersion(key), sample.getType().key().asString());
    }

    /** 只向当前玩家的同步瞄准回调借出本轮计划，禁止将其用于下一次右键。 */
    @Nullable WandPlan preview(Player player, Block anchor, BlockFace face, Vector hit) {
        var active = tools.current();
        return active == null ? null : plan(active, player, anchor, face, hit);
    }

    /** 停止接入新点击，已撤下的回调不能借用下一轮注册表。 */
    @Override
    public void close() {
        tools.close();
    }

    /** 仅向当轮仍在本域的有效操作者反馈，拒绝分支不访问背包。 */
    private boolean available(Tools active, Player player) {
        return tools.current() == active && Bukkit.isOwnedByCurrentRegion(player)
                && player.isOnline() && player.isValid() && !player.isDead()
                && (player.getGameMode() == GameMode.SURVIVAL || player.getGameMode() == GameMode.CREATIVE);
    }

    /** 入口来自已完成保护裁定的主手命中，绝不复用两刻前的预览计划。 */
    private void clicked(Tools active, PlayerInteractEvent event) {
        var player = event.getPlayer();
        if (!available(active, player) || active.batches.containsKey(player.getUniqueId())) {
            return;
        }
        try {
            var block = event.getClickedBlock();
            var hit = event.getClickedPosition();
            var face = event.getBlockFace();
            if (block == null || hit == null || !face.isCartesian() || player.getWorld() != block.getWorld()
                    || !holding(player.getInventory().getItemInMainHand())) {
                return;
            }
            var plan = plan(active, player, block, face, hit);
            if (plan == null) {
                player.sendActionBar(Component.text(content.messages.text("wand.teaneko.material")));
                return;
            }
            if (player.getGameMode() == GameMode.SURVIVAL
                    && items.keyOf(player.getInventory().getItemInOffHand()).filter(active.paid::contains).isPresent()) {
                var actor = players.referenceOf(player);
                var batch = new WandPlan.Paid(plan, block);
                if (active.batches.putIfAbsent(actor.uuid(), batch) != null) {
                    return;
                }
                try {
                    advance(active, actor, batch, player).whenComplete((ignored, failure) -> {
                        active.batches.remove(actor.uuid(), batch);
                        if (failure != null && !batch.stopped && !(failure instanceof CancellationException)) {
                            logger.error("建筑手杖", "等待单格放置结果失败，已停止余下位置。", failure);
                        }
                    });
                } catch (RuntimeException failure) {
                    active.batches.remove(actor.uuid(), batch);
                    throw failure;
                }
                return;
            }
            int placed = plan.place(player, active.placement);
            if (!available(active, player) || player.getWorld() != block.getWorld()) {
                return;
            }
            report(player, placed, plan.failureKey(), plan.partial(placed));
        } catch (RuntimeException failure) {
            // 事件内的异常必须终止本批，不能让原版回退到另一次副手使用。
            logger.error("建筑手杖", "执行副手放置失败，已停止余下位置。", failure);
        }
    }

    /** 每个原生事件返回后释放实体域。只在扣件和激活均已确认后，回到原连接尝试下一格。 */
    private CompletionStage<Void> advance(Tools active, FoliaOnlinePlayerRef actor, WandPlan.Paid batch, Player player) {
        if (batch.stopped || !available(active, player)) {
            return CompletableFuture.completedFuture(null);
        }
        var pending = batch.next(player, active.placement);
        if (pending == null) {
            if (!batch.stopped && available(active, player)) {
                report(player, batch.placed, batch.failureKey(), batch.partial());
            }
            return CompletableFuture.completedFuture(null);
        }
        return pending.thenCompose(activated -> {
            if (!activated || batch.stopped || tools.current() != active) {
                return CompletableFuture.completedFuture(null);
            }
            return execution.supplyForPlayer(actor, current -> {
                batch.placed++;
                return advance(active, actor, batch, current);
            }).thenCompose(Function.identity());
        });
    }

    /** 在玩家实体域按真正完成的格数反馈。 */
    private void report(Player player, int placed, String failureKey, boolean partial) {
        if (placed == 0) {
            player.sendActionBar(Component.text(content.messages.text(failureKey)));
        } else if (partial) {
            player.sendActionBar(Component.text(content.messages.format(
                    "wand.teaneko.partial", Map.of("placed", placed))));
        }
    }

    /** 物品注册表判定插件身份，原生桥判定副手是否具有实际放置入口。 */
    private @Nullable WandPlan plan(Tools active, Player player, Block anchor, BlockFace face, Vector hit) {
        var stack = player.getInventory().getItemInOffHand();
        try {
            var key = items.keyOf(stack);
            if (key.isPresent() && !active.placeable.contains(key.get())) {
                return null;
            }
        } catch (IllegalArgumentException invalidIdentity) {
            return null;
        }
        if (!active.placement.supports(player)) {
            return null;
        }
        return WandPlan.plan(player, anchor, face, hit, content.limit, active.placement);
    }

    /**
     * 一个初始化周期内的材料定义和原生能力。原生事件回调与预览均在玩家实体域现场重验。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.9.0
     * @version MC-1.13.0
     */
    private static final class Tools implements Listener {
        private final IFoliaBlockPlacement placement;
        private final Set<NamespacedKey> placeable;
        private final Set<NamespacedKey> paid;
        private final ConcurrentHashMap<UUID, WandPlan.Paid> batches = new ConcurrentHashMap<>();
        private @Nullable FoliaPlacementUse binding;

        Tools(IFoliaBlockPlacement placement, Set<NamespacedKey> placeable, Set<NamespacedKey> paid) {
            this.placement = placement;
            this.placeable = placeable;
            this.paid = paid;
        }

        /** 保留在途格的结算权，禁止换回原状态后继续下一格。 */
        private void stop(UUID player) {
            var batch = batches.get(player);
            if (batch != null) {
                batch.stopped = true;
            }
        }

        /** 改选槽后即使又切回也不能复用旧点击。 */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void selected(PlayerItemHeldEvent event) {
            stop(event.getPlayer().getUniqueId());
        }

        /** 交换两手结束批次。 */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void swapped(PlayerSwapHandItemsEvent event) {
            stop(event.getPlayer().getUniqueId());
        }

        /** 打开其他界面后释放余下落点。 */
        @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
        public void opened(InventoryOpenEvent event) {
            stop(event.getPlayer().getUniqueId());
        }

        /** 关窗后不能把旧操作延伸到新界面。 */
        @EventHandler(priority = EventPriority.MONITOR)
        public void closed(InventoryCloseEvent event) {
            stop(event.getPlayer().getUniqueId());
        }

        /** 跨世界后不复用原锚点。 */
        @EventHandler(priority = EventPriority.MONITOR)
        public void changed(PlayerChangedWorldEvent event) {
            stop(event.getPlayer().getUniqueId());
        }

        /** 新连接不能接续旧进度，也不必等待旧批次释放。 */
        @EventHandler(priority = EventPriority.MONITOR)
        public void quit(PlayerQuitEvent event) {
            var batch = batches.remove(event.getPlayer().getUniqueId());
            if (batch != null) {
                batch.stopped = true;
            }
        }

        /** 停止新点击和后续格，已交接的一格仍由公共票据结案。 */
        private void close() {
            if (binding != null) {
                binding.close();
            }
            HandlerList.unregisterAll(this);
            batches.values().forEach(batch -> batch.stopped = true);
            batches.clear();
        }
    }
}
