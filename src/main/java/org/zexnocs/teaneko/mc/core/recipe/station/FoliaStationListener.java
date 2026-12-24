package org.zexnocs.teaneko.mc.core.recipe.station;

import io.papermc.paper.event.player.PlayerStonecutterRecipeSelectEvent;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Crafter;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.FurnaceBurnEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.inventory.PrepareSmithingEvent;
import org.bukkit.inventory.CraftingInventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.Recipe;
import org.bukkit.inventory.SmithingInventory;
import org.bukkit.inventory.StonecutterInventory;
import org.bukkit.inventory.view.StonecutterView;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.Map;

/**
 * 玩家工作站在当前实体域判断，自动合成器与烧制在目标区域判断。只检查实际输入槽，普通物品沿用原版行为。
 * 无法识别的身份也受保护。配方命名空间、物品名称、模型和结果外观均不能单独授权消费特殊物品。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
final class FoliaStationListener implements Listener {
    private final IFoliaItemRegistry items;
    private final Map<NamespacedKey, FoliaStationRule> rules;

    FoliaStationListener(IFoliaItemRegistry items, Map<NamespacedKey, FoliaStationRule> rules) {
        this.items = items;
        this.rules = rules;
    }

    /** 清除背包合成和工作台中无权使用特殊原料的预览，保留玩家放入的全部物品。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareCraft(PrepareItemCraftEvent event) {
        var inventory = event.getInventory();
        if (blocked(event.getRecipe(), inventory.getMatrix(), inventory.getResult())) {
            inventory.setResult(null);
        }
    }

    /** 锻造模板、装备和添加材料均为输入，不得把特殊装备按其载体升级。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareSmithing(PrepareSmithingEvent event) {
        if (blockedSmithing(event.getInventory(), event.getResult())) {
            event.setResult(null);
        }
    }

    /** 选择配方时阻止按普通石料处理，取出阶段仍会重新读取被选中的配方。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void selectStonecutting(PlayerStonecutterRecipeSelectEvent event) {
        var recipe = event.getStonecuttingRecipe();
        ItemStack source = event.getStonecutterInventory().getInputItem();
        if (blocked(recipe, new ItemStack[]{source}, recipe.getResult())) {
            event.setCancelled(true);
        }
    }

    /** 结果槽的普通点击、快捷键与批量转移走同一检查，不干预取回输入原料的操作。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void takeResult(InventoryClickEvent event) {
        int slot = event.getRawSlot();
        var inventory = event.getInventory();
        boolean denied;
        if (slot == 0 && inventory instanceof CraftingInventory crafting) {
            var recipe = event instanceof CraftItemEvent craft ? craft.getRecipe() : crafting.getRecipe();
            denied = blocked(recipe, crafting.getMatrix(), event.getCurrentItem());
        } else if (slot == 3 && inventory instanceof SmithingInventory smithing) {
            denied = blockedSmithing(smithing, event.getCurrentItem());
        } else if (slot == 1 && inventory instanceof StonecutterInventory cutter) {
            Recipe selected = null;
            if (event.getView() instanceof StonecutterView view) {
                int index = view.getSelectedRecipeIndex();
                var available = view.getRecipes();
                if (index >= 0 && index < available.size()) {
                    selected = available.get(index);
                }
            }
            denied = blocked(selected, new ItemStack[]{cutter.getInputItem()}, event.getCurrentItem());
        } else {
            return;
        }
        if (denied) {
            event.setCancelled(true);
        }
    }

    /** 红石触发时读取合成器当前库存，不读取玩家视图或缓存方块。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void craftAutomatically(CrafterCraftEvent event) {
        var recipe = event.getRecipe();
        var rule = recipe instanceof Keyed keyed ? rules.get(keyed.getKey()) : null;
        if (rule != null && !rule.allowsAutomation()
                || !(event.getBlock().getState(false) instanceof Crafter crafter)
                || blocked(recipe, crafter.getInventory().getContents(), event.getResult())) {
            event.setCancelled(true);
        }
    }

    /** 同时覆盖熔炉、高炉、烟熏炉与营火。事件来源是本次实际烧制的原料。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void cook(BlockCookEvent event) {
        if (blocked(event.getRecipe(), new ItemStack[]{event.getSource()}, event.getResult())) {
            event.setCancelled(true);
        }
    }

    /** 禁止带身份的木材、煤等物品以普通燃料身份被消耗。 */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void burn(FurnaceBurnEvent event) {
        if (items.hasIdentity(event.getFuel())) {
            event.setCancelled(true);
        }
    }

    private boolean blockedSmithing(SmithingInventory inventory, @Nullable ItemStack output) {
        return blocked(inventory.getRecipe(), new ItemStack[]{
                inventory.getInputTemplate(), inventory.getInputEquipment(), inventory.getInputMineral()
        }, output);
    }

    /** 注册配方要完整匹配；未注册配方只要含任一身份字段就拒绝，不解码损坏的持久数据。 */
    private boolean blocked(@Nullable Recipe recipe, @Nullable ItemStack[] inputs, @Nullable ItemStack output) {
        var rule = recipe instanceof Keyed keyed ? rules.get(keyed.getKey()) : null;
        if (rule != null) {
            return !rule.permits(inputs, output);
        }
        for (var input : inputs) {
            if (items.hasIdentity(input)) {
                return true;
            }
        }
        return false;
    }
}
