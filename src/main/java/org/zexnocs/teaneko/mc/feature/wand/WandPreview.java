package org.zexnocs.teaneko.mc.feature.wand;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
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
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.render.FoliaBlockPreview;
import org.zexnocs.teaneko.view.BlockPreviewFrame;

import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;

import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 只对声明了虚影能力且正在持杖的连接持续复核准星。世界、命中和方块状态不会离开玩家实体回调。
 * 展示链路独立于手杖放置，通道不可用时不安排后续射线。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(dependsOn = {WandService.class, FoliaBlockPreview.class, FoliaPlayerDirectory.class,
        FoliaExecutionService.class})
final class WandPreview implements ITeaNekoInitializer, Listener {
    private final WandService wands;
    private final FoliaBlockPreview preview;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final RegistrationSlot<Set<FoliaOnlinePlayerRef>> watches =
            new RegistrationSlot<>("手杖瞄准", tracking -> {
                HandlerList.unregisterAll(this);
                tracking.clear();
            });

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
        Set<FoliaOnlinePlayerRef> tracking = ConcurrentHashMap.newKeySet();
        watches.register(() -> tracking, ignored -> plugin.getServer().getPluginManager().registerEvents(this, plugin));
        for (var reference : players.onlinePlayers()) {
            if (tracking.add(reference)) {
                schedule(tracking, reference, 1);
            }
        }
    }

    /** 解除监听并使尚未执行的实体回调失效。 */
    @Override
    public void close() {
        watches.close();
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

    /** 放置之前即撤掉原帧。后续只以放置后的准星和实际库存重算。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void interacted(PlayerInteractEvent event) {
        if (event.getAction() == Action.RIGHT_CLICK_BLOCK && event.getHand() == EquipmentSlot.HAND
                && wands.holding(event.getItem())) {
            preview.clear(event.getPlayer());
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
        if (tracking == null) {
            return;
        }
        try {
            var reference = players.referenceOf(player);
            if (tracking.add(reference)) {
                schedule(tracking, reference, 1);
            }
        } catch (CancellationException ignored) {
            // 尚未登记的登录由加入事件接管，已退出连接不再安排任务。
        }
    }

    /** 每个连接至多挂一个任务，以本轮集合的实例身份拒绝关闭或重启前的迟到任务。 */
    private void schedule(Set<FoliaOnlinePlayerRef> tracking, FoliaOnlinePlayerRef reference, long delay) {
        if (watches.current() != tracking || !tracking.contains(reference)) {
            return;
        }
        execution.runForPlayerLater(reference, delay, player -> {
            if (watches.current() != tracking || !tracking.contains(reference)) {
                return;
            }
            if (!preview.available(player) || !wands.holding(player.getInventory().getItemInMainHand())) {
                tracking.remove(reference);
                preview.clear(player);
                return;
            }
            if (!show(player)) {
                preview.clear(player);
            }
            schedule(tracking, reference, 2);
        }).whenComplete((ignored, failure) -> {
            if (failure != null && tracking.remove(reference) && watches.current() == tracking
                    && players.isOnline(reference) && !(failure instanceof CancellationException)) {
                logger.warn("建筑手杖", "无法继续显示当前连接的方块虚影。", failure);
            }
        });
    }

    /** 覆盖整段准星射线可能经过的区块。遇到未加载或非本域区块时不以射线触发加载。 */
    private boolean show(Player player) {
        var reach = player.getAttribute(Attribute.BLOCK_INTERACTION_RANGE);
        if (reach == null || reach.getValue() <= 0 || player.isDead() || !player.isValid()) {
            return false;
        }
        var eye = player.getEyeLocation();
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
        preview.show(player, anchor, face, DUSK_BELL_WAND, targets);
        return true;
    }
}
