package org.zexnocs.teaneko.mc.feature.workshop;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.recipe.station.FoliaStationService;
import org.zexnocs.teaneko.mc.core.spatial.FoliaSpatialService;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsService;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterPanel;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * 统一接入工坊目录、实物和观察者。先注册区块事件再恢复离线目录，最后补核已经加载的区块。
 * 玩家可能放盆时仅预热伸手可达的已加载区块。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
@TeaNekoInitializer(dependsOn = {FoliaBlockService.class, FoliaSpatialService.class, FoliaStationService.class,
        IFoliaItemRegistry.class, FoliaMenuService.class, FoliaExecutionService.class, LogisticsService.class,
        PlanterPanel.class, FoliaStorageService.class})
final class WorkshopLifecycle implements ITeaNekoInitializer, Listener {
    private final FoliaExecutionService execution;
    private final FoliaSpatialService spatial;
    private final IFoliaItemRegistry items;
    private final WorkshopEvents events;
    private final WorkshopSites sites;
    private final WorkshopStore store;
    private final WorkshopPresence presence;
    private final FoliaStorageService storage;
    private final IWorkshop workshop;
    private final IFoliaBlockDeclarations declarations;
    private final List<IWorkshopObserver> observers;
    private final ILogger logger;
    private final Set<WorkshopArea> warming = ConcurrentHashMap.newKeySet();
    private @Nullable CompletableFuture<Void> recovery;
    private volatile boolean closed;

    WorkshopLifecycle(FoliaExecutionService execution, FoliaSpatialService spatial, IFoliaItemRegistry items,
                      WorkshopEvents events, WorkshopSites sites, WorkshopStore store, WorkshopPresence presence,
                      List<IWorkshopObserver> observers, ILogger logger, FoliaStorageService storage,
                      IWorkshop workshop, IFoliaBlockDeclarations declarations) {
        this.execution = execution;
        this.spatial = spatial;
        this.items = items;
        this.events = events;
        this.sites = sites;
        this.store = store;
        this.presence = presence;
        this.observers = List.copyOf(observers);
        this.logger = logger;
        this.storage = storage;
        this.workshop = workshop;
        this.declarations = declarations;
    }

    /** 目录读取不阻塞启动执行域。恢复失败时保持入口关闭，不把缺失库存当空机。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        var machines = declarations.blockDefinitions().stream()
                .filter(WorkshopMachine.class::isInstance)
                .map(IFoliaBlockDefinition::key)
                .collect(Collectors.toUnmodifiableSet());
        store.codec().checkMachines(machines);
        var startup = store.writers().enter("恢复目录", storage.run());
        if (startup == null) {
            throw new IllegalStateException("停服期间不能重新打开工坊。");
        }
        try {
            storage.registerDrain(WorkshopLifecycle.class, workshop::drain, () ->
                    logger.info("猫猫工坊", "停服排空完成，已受理的工坊写入已全部结束。"));
            events.start(observers);
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
            recovery = store.restore()
                    .thenCombine(spatial.recovery(), (records, ignored) -> records)
                    .thenCompose(records -> execution.runAsync(() -> sites.restore(records)))
                    .thenCompose(ignored -> execution.forEachLoadedChunk(sites::scan))
                    .thenCompose(ignored -> sites.initialRegistrations())
                    .thenCompose(ignored -> execution.runAsync(() -> {
                        events.scanned();
                        sites.activateShells(null);
                    }))
                    .toCompletableFuture();
            recovery.whenComplete((ignored, failure) -> {
                if (closed) {
                    return;
                }
                if (failure != null) {
                    startup.fail(failure);
                    // 方块定义及保护监听继续工作，关闭工坊操作和自动生产，避免残缺目录被当成空机。
                    presence.close();
                    events.close();
                    sites.close();
                    logger.error("猫猫工坊", "工坊恢复失败，已保留方块保护并关闭生产与物流。", failure);
                } else {
                    try {
                        if (presence.active() && store.writers().accepting()) {
                            logger.info("猫猫工坊", "工坊恢复就绪，区块补扫和观察者初始化完成，生产与物流已开放。");
                        }
                    } finally {
                        startup.close();
                    }
                }
            });
        } catch (RuntimeException failure) {
            startup.fail(failure);
            close();
            throw failure;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void loaded(ChunkLoadEvent event) {
        sites.scan(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void unloaded(ChunkUnloadEvent event) {
        var chunk = event.getChunk();
        sites.unloading(new WorkshopArea(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void acquired(PlayerInventorySlotChangeEvent event) {
        if (planter(event.getNewItemStack())) {
            warm(event.getPlayer().getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void selected(PlayerItemHeldEvent event) {
        var player = event.getPlayer();
        if (planter(player.getInventory().getItem(event.getNewSlot()))) {
            warm(player.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(PlayerJoinEvent event) {
        if (holding(event.getPlayer())) {
            warm(event.getPlayer().getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void teleported(PlayerTeleportEvent event) {
        if (holding(event.getPlayer())) {
            warm(event.getTo());
        }
    }

    /** 只在可触达区块范围变化时检查手持物，原地转头不会触发预热。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void moved(PlayerMoveEvent event) {
        var from = event.getFrom();
        var to = event.getTo();
        if ((edge(from.getBlockX(), to.getBlockX()) || edge(from.getBlockZ(), to.getBlockZ()))
                && holding(event.getPlayer())) {
            warm(to);
        }
    }

    private static boolean edge(int from, int to) {
        return (from - 6 >> 4) != (to - 6 >> 4) || (from + 6 >> 4) != (to + 6 >> 4);
    }

    private boolean holding(Player player) {
        var inventory = player.getInventory();
        return planter(inventory.getItemInMainHand()) || planter(inventory.getItemInOffHand());
    }

    private boolean planter(@Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty() || !items.hasIdentity(stack)) {
            return false;
        }
        try {
            return items.keyOf(stack).filter(PlanterTier::isPlanter).isPresent();
        } catch (IllegalArgumentException invalid) {
            // 身份不完整的物品交由平台放置事件拒绝，不为其写放置许可。
            return false;
        }
    }

    /** runAtBlock 对已卸载区块只取消回调，永不因提前准备而生成或载入地形。 */
    private void warm(Location position) {
        var world = position.getWorld().getUID();
        for (int x = (position.getBlockX() - 6) >> 4; x <= (position.getBlockX() + 6) >> 4; x++) {
            for (int z = (position.getBlockZ() - 6) >> 4; z <= (position.getBlockZ() + 6) >> 4; z++) {
                var area = new WorkshopArea(world, x, z);
                if (!warming.add(area)) {
                    continue;
                }
                var target = new FoliaBlockPosition(world, x << 4, position.getBlockY(), z << 4);
                execution.runAtBlock(target, block -> sites.warm(area)).whenComplete((ignored, failure) -> {
                    warming.remove(area);
                    if (!closed && failure != null && !(failure instanceof CancellationException)
                            && !(failure.getCause() instanceof CancellationException)) {
                        logger.error("猫猫工坊", "预热放置区域失败：" + area, failure);
                    }
                });
            }
        }
    }

    /** 先停止接收现场操作，再解除订阅和代次。已保留而未确认的交付留待下次核查。 */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        store.writers().close();
        HandlerList.unregisterAll(this);
        if (recovery != null) {
            recovery.cancel(false);
        }
        warming.clear();
        presence.close();
        events.close();
        sites.close();
        store.close();
    }
}
