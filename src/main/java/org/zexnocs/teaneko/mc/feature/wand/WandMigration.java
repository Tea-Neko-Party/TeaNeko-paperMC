package org.zexnocs.teaneko.mc.feature.wand;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;

import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;

import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 将旧版木棍手杖原槽换成回响碎片。事件只负责唤醒，在下一次玩家实体回调中重新读槽，
 * 不动光标、容器或工坊账本，也不依赖客户端是否开启预览。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
@TeaNekoInitializer(dependsOn = {IFoliaItemRegistry.class, FoliaPlayerDirectory.class, FoliaExecutionService.class,
        FoliaStorageService.class})
final class WandMigration implements ITeaNekoInitializer, Listener {
    private final IFoliaItemRegistry items;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final FoliaStorageService storage;
    private final ILogger logger;
    private final RegistrationSlot<Set<FoliaOnlinePlayerRef>> pending = new RegistrationSlot<>("旧手杖迁移", tasks -> {
        HandlerList.unregisterAll(this);
        tasks.clear();
    });

    WandMigration(IFoliaItemRegistry items, FoliaPlayerDirectory players, FoliaExecutionService execution,
                  FoliaStorageService storage, ILogger logger) {
        this.items = items;
        this.players = players;
        this.execution = execution;
        this.storage = storage;
        this.logger = logger;
    }

    /** 已在线的玩家也只核对一次，后续按实际库存变更唤醒。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (!storage.available()) {
            return;
        }
        pending.register(ConcurrentHashMap::newKeySet, ignored ->
                plugin.getServer().getPluginManager().registerEvents(this, plugin));
        players.onlinePlayers().forEach(this::schedule);
    }

    /** 失效的回调不能改写下次启用或重新登录后的库存。 */
    @Override
    public void close() {
        pending.close();
    }

    /** 登录时覆盖储物栏和副手中未被选中的旧杖。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(PlayerJoinEvent event) {
        changed(event.getPlayer());
    }

    /** 拾取、提取或交易产生的槽号可能相对于不同窗口，只用新物品筛选事件。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void acquired(PlayerInventorySlotChangeEvent event) {
        if (candidate(event.getNewItemStack())) {
            changed(event.getPlayer());
        }
    }

    /** 切换快捷栏也能唤醒前次因交付保护而未完成的换材。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void selected(PlayerItemHeldEvent event) {
        var player = event.getPlayer();
        if (candidate(player.getInventory().getItem(event.getNewSlot()))) {
            changed(player);
        }
    }

    /** 交换双手后才核对实际持有物。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void swapped(PlayerSwapHandItemsEvent event) {
        if (candidate(event.getMainHandItem()) || candidate(event.getOffHandItem())) {
            changed(event.getPlayer());
        }
    }

    /** 普通木棍和已换材的手杖都不需要创建副本。 */
    private boolean candidate(@Nullable ItemStack item) {
        return item != null && item.getType() == Material.STICK && items.hasIdentity(item);
    }

    /** 登录早期和离线清理都可能先收到背包事件，尚无当次连接时由正式加入接管。 */
    private void changed(Player player) {
        try {
            schedule(players.referenceOf(player));
        } catch (CancellationException ignored) {
            // 不按玩家名或账号另找可能属于下一次登录的库存。
        }
    }

    /** 每次连接最多保留一个待检查任务，不捕获玩家、事件和物品。 */
    private void schedule(FoliaOnlinePlayerRef reference) {
        var tasks = pending.current();
        if (tasks == null || !tasks.add(reference)) {
            return;
        }
        execution.runForPlayerLater(reference, 1, player -> {
            if (pending.current() == tasks && players.isOnline(reference) && player.isValid() && !player.isDead()) {
                migrate(player);
            }
        }).whenComplete((ignored, failure) -> {
            tasks.remove(reference);
            if (failure != null && pending.current() == tasks && players.isOnline(reference)
                    && !(failure instanceof CancellationException)) {
                logger.warn("建筑手杖", "旧手杖换材未完成，将在下次取得、切换或登录时重新核对。", failure);
            }
        });
    }

    /** 只复制显式的组件补丁及删除标记。注册表对新载体严格核验原键和版本，绝不放宽全局物品识别。 */
    private void migrate(Player player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            var current = inventory.getItem(slot);
            if (current == null || !candidate(current)) {
                continue;
            }
            var before = current.clone();
            if (before.getAmount() > before.getMaxStackSize()) {
                continue;
            }
            var after = ItemStack.of(Material.ECHO_SHARD, before.getAmount());
            after.copyDataFrom(before, before::isDataOverridden);
            try {
                if (items.keyOf(after).filter(DUSK_BELL_WAND::equals).isEmpty()) {
                    continue;
                }
            } catch (IllegalArgumentException unrelated) {
                // 身份损坏、旧版本不符或其他物品的材料不匹配时，保留原物。
                continue;
            }
            var live = inventory.getItem(slot);
            if (live == null || live.getAmount() != before.getAmount() || !before.isSimilar(live)) {
                continue;
            }
            if (storage.bridge().held(player.getUniqueId())) {
                return;
            }
            // 必须经受原生交付保护的 setItem 提交。占用时原生层在触碰实物前拒绝，绝不补发。
            var change = new FoliaInventoryChanges();
            change.add(inventory, slot, before, after);
            change.commit();
            var written = inventory.getItem(slot);
            if (written == null || written.getAmount() != after.getAmount() || !after.isSimilar(written)) {
                // 以实际槽位为准。回读不符时只纠正客户端显示，不能覆盖刚换入的物品。
                player.updateInventory();
                logger.warn("建筑手杖", "旧手杖换材后原槽回读不一致，已停止本次迁移并保留现物。");
                return;
            }
        }
    }
}
