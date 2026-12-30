package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.inventory.FoliaInventoryChanges;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;

import java.util.List;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 只更新玩家背包内两种旧盆壳的官方说明。事件仅用于唤醒，实际写入须在原连接实体域重读原槽，
 * 容器、待领凭据与正在交付的玩家库存均不参与。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
@TeaNekoInitializer(dependsOn = {IFoliaItemRegistry.class, FoliaPlayerDirectory.class, FoliaExecutionService.class,
        FoliaStorageService.class})
final class PlanterLoreMigration implements ITeaNekoInitializer, Listener {
    private final IFoliaItemRegistry items;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final FoliaStorageService storage;
    private final ILogger logger;
    private final FoliaMessages original = FoliaMessages.bundled("workshop-machines");
    private final Component unavailable = text(original.text("item.teaneko.machine.unavailable"), WHITE)
            .decoration(ITALIC, false);
    private final RegistrationSlot<Set<FoliaOnlinePlayerRef>> pending = new RegistrationSlot<>("旧盆说明更新", tasks -> {
        HandlerList.unregisterAll(this);
        tasks.clear();
    });

    PlanterLoreMigration(IFoliaItemRegistry items, FoliaPlayerDirectory players, FoliaExecutionService execution,
                         FoliaStorageService storage, ILogger logger) {
        this.items = items;
        this.players = players;
        this.execution = execution;
        this.storage = storage;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (storage.available()) {
            pending.register(ConcurrentHashMap::newKeySet, ignored ->
                    plugin.getServer().getPluginManager().registerEvents(this, plugin));
            players.onlinePlayers().forEach(this::schedule);
        }
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        pending.close();
    }

    /** 登录时核对储物栏和副手，包含未被手持的旧盆。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void joined(PlayerJoinEvent event) {
        changed(event.getPlayer());
    }

    /** 外部窗口的槽号不能当作玩家背包下标。只以带旧说明的实物变动唤醒检查。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void acquired(PlayerInventorySlotChangeEvent event) {
        if (legacy(event.getNewItemStack()) != null) {
            changed(event.getPlayer());
        }
    }

    /** 目录尚未登记的早期背包通知由加入事件接管，绝不通过账号改投下一条连接。 */
    private void changed(Player player) {
        FoliaOnlinePlayerRef ref;
        try {
            ref = players.referenceOf(player);
        } catch (CancellationException ignored) {
            return;
        }
        schedule(ref);
    }

    /** 合并同一连接的变更通知，等原版库存操作结束后再检查。 */
    private void schedule(FoliaOnlinePlayerRef ref) {
        var tasks = pending.current();
        if (tasks == null || !tasks.add(ref)) {
            return;
        }
        execution.runForPlayerLater(ref, 1, player -> {
            if (pending.current() == tasks && players.isOnline(ref) && player.isValid() && !player.isDead()
                    && storage.available()) {
                refresh(player);
            }
        }).whenComplete((ignored, failure) -> {
            tasks.remove(ref);
            if (failure != null && !(failure instanceof CancellationException)
                    && pending.current() == tasks && players.isOnline(ref)) {
                logger.warn("栽培盆", "旧盆说明更新中止，等待下次入包或登录时核对。", failure);
            }
        });
    }

    /** 仅认官方旧机身名、故事与未开放说明的完整组件。铁砧自定义名独立于机身名。 */
    private @Nullable NamespacedKey legacy(@Nullable ItemStack stack) {
        if (stack == null || stack.getType() != Material.GLASS || stack.isEmpty()) {
            return null;
        }
        NamespacedKey key;
        try {
            key = items.keyOf(stack).orElse(null);
        } catch (IllegalArgumentException damaged) {
            // 身份或版本损坏时保留现场，不能仅靠文字认领物品。
            return null;
        }
        if (!PlanterContent.POWERED.equals(key) && !PlanterContent.AUTO.equals(key)) {
            return null;
        }
        var meta = stack.getItemMeta();
        var lore = meta.lore();
        if (lore == null || lore.size() != 2 || !unavailable.equals(lore.get(1))) {
            return null;
        }
        var prefix = "item.teaneko." + key.getKey();
        return text(original.text(prefix + ".name"), GOLD).equals(meta.itemName())
                && text(original.text(prefix + ".story"), GRAY).decoration(ITALIC, false).equals(lore.getFirst())
                ? key : null;
    }

    /** 只借新样品的用途行。提交前复核原槽与交付占用，回读不符时停止，不补物或重放。 */
    private void refresh(Player player) {
        var inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            var current = inventory.getItem(slot);
            var key = legacy(current);
            if (current == null || key == null || current.getAmount() > current.getMaxStackSize()) {
                continue;
            }
            var before = current.clone();
            var template = items.create(key, 1).getItemMeta();
            var replacement = template.lore();
            var meta = before.getItemMeta();
            var lore = meta.lore();
            var model = template.getItemModel();
            if (lore == null || replacement == null || replacement.size() != 2 || unavailable.equals(replacement.get(1))
                    || model == null || !model.equals(meta.getItemModel())) {
                continue;
            }
            var after = before.clone();
            if (!after.editMeta(edit -> edit.lore(List.of(lore.getFirst(), replacement.get(1))))) {
                continue;
            }
            if (storage.bridge().held(player.getUniqueId())) {
                return;
            }
            var live = inventory.getItem(slot);
            if (live == null || live.getAmount() != before.getAmount() || !before.isSimilar(live)) {
                continue;
            }
            var changes = new FoliaInventoryChanges();
            changes.add(inventory, slot, before, after);
            changes.commit();
            var written = inventory.getItem(slot);
            if (written == null || written.getAmount() != after.getAmount() || !after.isSimilar(written)) {
                player.updateInventory();
                logger.warn("栽培盆", "旧盆说明更新后原槽已变化，已停止本次更新并保留现物。");
                return;
            }
        }
    }
}
