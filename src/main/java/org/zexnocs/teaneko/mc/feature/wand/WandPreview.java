package org.zexnocs.teaneko.mc.feature.wand;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.render.FoliaBlockPreview;
import org.zexnocs.teaneko.mc.core.render.FoliaLocalPreview;
import org.zexnocs.teaneko.mc.core.render.FoliaLocalPreview.Route;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;
import org.zexnocs.teaneko.view.BlockPreviewFrame;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 仅为仍需旧版虚影或个人粒子的持杖者复核准星。新版客户端接管后不再排瞄准回调。
 * 世界、命中和方块状态不会离开玩家实体回调，真实放置永远独立重新选面。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
@TeaNekoInitializer(dependsOn = {WandService.class, FoliaBlockPreview.class, FoliaPlayerDirectory.class,
        FoliaExecutionService.class})
final class WandPreview implements ITeaNekoInitializer, Listener {
    private final WandService wands;
    private final FoliaBlockPreview preview;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final RegistrationSlot<FoliaLocalPreview> routes =
            new RegistrationSlot<>("手杖本地预览", FoliaLocalPreview::close);
    private final RegistrationSlot<ConcurrentMap<FoliaOnlinePlayerRef, Aim>> watches =
            new RegistrationSlot<>("手杖瞄准", tracking -> {
                HandlerList.unregisterAll(this);
                tracking.clear();
            });

    /**
     * 一次登录的瞄准检查。只在玩家域借用眼位快照，空值表示下一刻必须按现场完整复核。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private static final class Aim {
        private @Nullable FoliaLocationSnapshot previous;
        private List<FoliaBlockPosition> marks = List.of();
        private int cursor;
    }

    WandPreview(WandService wands, FoliaBlockPreview preview, FoliaPlayerDirectory players,
                FoliaExecutionService execution, ILogger logger) {
        this.wands = wands;
        this.preview = preview;
        this.players = players;
        this.execution = execution;
        this.logger = logger;
    }

    /** 热启用时仅用在线引用各检查一次，此后靠持杖与通道变更唤醒。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        var tracking = new ConcurrentHashMap<FoliaOnlinePlayerRef, Aim>();
        watches.register(() -> tracking, ignored -> {
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
            routes.register(() -> new FoliaLocalPreview(plugin, players, execution, preview, wands.localRules(),
                    this::changed));
        });
        for (var reference : players.onlinePlayers()) {
            var aim = new Aim();
            if (tracking.putIfAbsent(reference, aim) == null) {
                schedule(tracking, reference, aim, 1);
            }
        }
    }

    /** 解除监听并使尚未执行的实体回调失效。 */
    @Override
    public void close() {
        watches.close();
        routes.close();
    }

    /** 登录完成后，仅随身持杖时安排首次检查。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(PlayerJoinEvent event) {
        var player = event.getPlayer();
        if (wands.holding(player.getInventory().getItemInMainHand())) {
            changed(player);
        }
    }

    /** 客户端可能在登录事件之后才声明预览能力。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void registered(PlayerRegisterChannelEvent event) {
        if (BlockPreviewFrame.CHANNEL.equals(event.getChannel())) {
            changed(event.getPlayer());
        }
    }

    /** 快捷栏选择最终生效后，下一刻核对实际选中物品。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void selected(PlayerItemHeldEvent event) {
        var player = event.getPlayer();
        if (wands.holding(player.getInventory().getItem(event.getNewSlot()))) {
            changed(player);
        }
    }

    /** 换手后以原事件提供的新主手判定是否需要唤醒。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void swapped(PlayerSwapHandItemsEvent event) {
        if (wands.holding(event.getMainHandItem())) {
            changed(event.getPlayer());
        }
    }

    /** 拾取、给予或合成时可能直接填入当前空手槽。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void acquired(PlayerInventorySlotChangeEvent event) {
        if (wands.holding(event.getNewItemStack())) {
            changed(event.getPlayer());
        }
    }

    /** 世界切换后重新取得新世界的准星，不能沿用上一世界的命中。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void moved(PlayerChangedWorldEvent event) {
        if (wands.holding(event.getPlayer().getInventory().getItemInMainHand())) {
            changed(event.getPlayer());
        }
    }

    /** 交互事件先于最终放置裁定。下一刻按实物和双手重算，零放置时不先撤掉仍有效的虚影。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void interacted(PlayerInteractEvent event) {
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getHand() == EquipmentSlot.HAND
                && wands.holding(event.getItem())) {
            changed(event.getPlayer());
        }
    }

    /** 在玩家目录清除本次连接前撤销其任务，不能按账号删除重连后的新任务。 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void quit(PlayerQuitEvent event) {
        var tracking = watches.current();
        if (tracking == null) {
            return;
        }
        try {
            tracking.remove(players.referenceOf(event.getPlayer()));
        } catch (CancellationException ignored) {
            // 该连接已从目录撤下，调度器会结束其剩余任务。
        }
    }

    /** 槽位切换与通道登记事件可能早于实际写入，下一刻在实体域复核真实双手。 */
    private void changed(Player player) {
        var tracking = watches.current();
        var channel = routes.current();
        if (tracking == null || channel == null) {
            return;
        }
        try {
            var reference = players.referenceOf(player);
            var route = channel.route(player, reference);
            if (route == Route.DISABLED || route == Route.LOCAL) {
                tracking.remove(reference);
                return;
            }
            var aim = new Aim();
            var current = tracking.putIfAbsent(reference, aim);
            if (current == null) {
                int delay = route == Route.PARTICLES ? 1 + Math.floorMod(reference.uuid().hashCode(), 4) : 1;
                schedule(tracking, reference, aim, delay);
            } else {
                current.previous = null;
            }
        } catch (CancellationException ignored) {
            // 尚未登记的登录由加入事件接管，已退出连接不再安排任务。
        }
    }

    /** 旧版虚影移动时每刻、静止时每两刻复核。粒子分别为四刻和八刻，事件只合并唤醒。 */
    private void schedule(ConcurrentMap<FoliaOnlinePlayerRef, Aim> tracking, FoliaOnlinePlayerRef reference, Aim aim,
                          int delay) {
        if (watches.current() != tracking || tracking.get(reference) != aim) {
            return;
        }
        execution.runForPlayerLater(reference, delay, player -> {
            var channel = routes.current();
            if (channel == null || watches.current() != tracking || tracking.get(reference) != aim) {
                return;
            }
            var route = channel.route(player, reference);
            if (route == Route.DISABLED || route == Route.LOCAL
                    || !wands.holding(player.getInventory().getItemInMainHand())) {
                tracking.remove(reference, aim);
                preview.clear(player);
                return;
            }
            var eye = player.getEyeLocation();
            var snapshot = FoliaLocationSnapshot.capture(eye);
            if (snapshot.equals(aim.previous)) {
                aim.previous = null;
            } else if (route == Route.LEGACY || preview.tryParticleProbe()) {
                aim.previous = snapshot;
                if (!show(player, eye, aim, route)) {
                    aim.marks = List.of();
                    aim.cursor = 0;
                    preview.clear(player);
                }
            }
            if (channel.route(player, reference) == route) {
                schedule(tracking, reference, aim, route == Route.PARTICLES ? 4 : 1);
            }
        }).whenComplete((ignored, failure) -> {
            if (failure != null && tracking.remove(reference, aim) && watches.current() == tracking
                    && players.isOnline(reference) && !(failure instanceof CancellationException)) {
                logger.warn("建筑手杖", "无法继续显示当前连接的方块虚影。", failure);
            }
        });
    }

    /** 覆盖整段准星射线可能经过的区块。遇到未加载或非本域区块时不以射线触发加载。 */
    private boolean show(Player player, Location eye, Aim aim, Route route) {
        var reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (reach == null || reach.getValue() <= 0 || player.isDead() || !player.isValid()) {
            return false;
        }
        double distance = reach.getValue();
        var end = eye.toVector().add(eye.getDirection().multiply(distance));
        var world = player.getWorld();
        int minX = Math.min(eye.getBlockX(), end.getBlockX()) >> 4;
        int maxX = Math.max(eye.getBlockX(), end.getBlockX()) >> 4;
        int minZ = Math.min(eye.getBlockZ(), end.getBlockZ()) >> 4;
        int maxZ = Math.max(eye.getBlockZ(), end.getBlockZ()) >> 4;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!Bukkit.isOwnedByCurrentRegion(world, x, z) || !world.isChunkLoaded(x, z)) {
                    return false;
                }
            }
        }
        var ray = player.rayTraceBlocks(distance, FluidCollisionMode.NEVER);
        if (ray == null || ray.getHitBlock() == null || ray.getHitBlockFace() == null
                || !ray.getHitBlockFace().isCartesian()) {
            return false;
        }
        var anchor = ray.getHitBlock();
        var face = ray.getHitBlockFace();
        var hit = ray.getHitPosition().subtract(new Vector(anchor.getX(), anchor.getY(), anchor.getZ()));
        var plan = wands.preview(player, anchor, face, hit);
        if (plan == null) {
            return false;
        }
        var targets = plan.targets();
        if (targets.isEmpty()) {
            return false;
        }
        if (route == Route.PARTICLES) {
            var marks = targets.keySet().stream().map(FoliaBlockPosition::capture).toList();
            if (!aim.marks.equals(marks)) {
                aim.marks = marks;
                aim.cursor = 0;
            }
            aim.cursor = preview.particles(player, anchor, face, targets, aim.cursor);
        } else {
            preview.show(player, anchor, face, DUSK_BELL_WAND, targets);
        }
        return true;
    }
}
