package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.NamespacedKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.station.FoliaStationService;

import java.util.Map;

/**
 * 首次实际获得猫尾穗时，在玩家实体域提示竖排做盆、保留种子和配方查询入口。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@TeaNekoInitializer(dependsOn = {IFoliaItemRegistry.class, FoliaStationService.class})
final class PlanterGuide implements ITeaNekoInitializer, Listener {
    private static final NamespacedKey SHOWN = new NamespacedKey("teaneko", "workshop/first_ear");
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("首次获穗引导", HandlerList::unregisterAll);
    private final IFoliaItemRegistry items;
    private final Component message;

    PlanterGuide(IFoliaItemRegistry items, PlanterContent content) {
        this.items = items;
        var labels = content.messages;
        var template = labels.format("planter.teaneko.first_ear", Map.of(
                "ear", labels.text("item.teaneko.cat_tail_ear.name"), "seed", labels.text("item.teaneko.cat_tail.name"),
                "planter", labels.text("item.teaneko.planter.name"), "command", "/recipes",
                "dirt", "{dirt}", "composter", "{composter}"));
        message = Component.text(template, NamedTextColor.GOLD)
                .replaceText(rule -> rule.matchLiteral("{dirt}").replacement(Component.translatable("block.minecraft.dirt")))
                .replaceText(rule -> rule.matchLiteral("{composter}")
                        .replacement(Component.translatable("block.minecraft.composter")));
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        listener.close();
    }

    /**
     * 只读真实变更槽，不把预览图标、同名纸张或未成功入包的掉落视作首次获取。
     *
     * @param event 玩家背包的实际槽位变动
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        var incoming = event.getNewItemStack();
        if (incoming.isEmpty() || !items.hasIdentity(incoming)) {
            return;
        }
        var player = event.getPlayer();
        var data = player.getPersistentDataContainer();
        if (data.has(SHOWN)) {
            return;
        }
        var inventory = player.getInventory();
        int slot = event.getSlot();
        if (slot < 0 || slot >= inventory.getSize()) {
            return;
        }
        var stack = inventory.getItem(slot);
        if (stack == null || stack.isEmpty()) {
            return;
        }
        try {
            if (items.keyOf(stack).filter(PlanterContent.EAR::equals).isEmpty()) {
                return;
            }
        } catch (IllegalArgumentException damaged) {
            // 身份损坏的物品不触发引导，旧育种物品由田间监听负责诊断。
            return;
        }
        player.discoverRecipe(PlanterContent.PLANTER);
        player.sendMessage(message);
        data.set(SHOWN, PersistentDataType.BOOLEAN, true);
    }
}
