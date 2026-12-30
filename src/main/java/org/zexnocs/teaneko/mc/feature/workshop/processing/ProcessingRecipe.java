package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredient;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;

import java.util.List;

import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.EXTRACTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.GRINDER;

/**
 * 图鉴、投料与结算共用的单份加工规则。枚举名随原料存档，成品均为普通原版物品。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
enum ProcessingRecipe implements IFoliaIngredientMatcher {
    COBBLESTONE(GRINDER, Material.COBBLESTONE, Material.GRAVEL),
    GRAVEL(GRINDER, Material.GRAVEL, Material.SAND),
    FIRE_EAR(GRINDER, "fire_ear", Material.GUNPOWDER, 1),
    BONE_TUFT(GRINDER, "bone_tuft", Material.BONE_MEAL, 1),
    FOLDSTAR_BEAN(GRINDER, "foldstar_bean", Material.PURPLE_DYE, 1),
    DREAM_COCOON(EXTRACTOR, "dream_cocoon", Material.SPIDER_EYE, 1),
    BRINE_SUGAR(EXTRACTOR, "brine_sugar", Material.SUGAR, 3),
    CAT_TAIL_EAR(EXTRACTOR, "cat_tail_ear", Material.WHEAT, 1),
    SPRUCE_CORE(EXTRACTOR, "spruce_core", Material.SPRUCE_LOG, 3, 1),
    JUNGLE_CORE(EXTRACTOR, "jungle_core", Material.JUNGLE_LOG, 3, 1),
    OAK_CORE(EXTRACTOR, "oak_core", Material.OAK_LOG, 3, 1),
    BIRCH_CORE(EXTRACTOR, "birch_core", Material.BIRCH_LOG, 3, 1),
    CHERRY_CORE(EXTRACTOR, "cherry_core", Material.CHERRY_LOG, 3, 1),
    POPLAR_CORE(EXTRACTOR, "poplar_core", Material.POPLAR_LOG, 3, 1);

    final NamespacedKey machine;
    final NamespacedKey ingredient;
    final @Nullable Material vanilla;
    final Material output;
    final int amount;
    /** 手工产量为零时只登记机器加工。 */
    final int handAmount;

    ProcessingRecipe(NamespacedKey machine, Material input, Material output) {
        this.machine = machine;
        ingredient = input.getKey();
        vanilla = input;
        this.output = output;
        amount = 1;
        handAmount = 0;
    }

    ProcessingRecipe(NamespacedKey machine, String input, Material output, int amount) {
        this(machine, input, output, amount, 0);
    }

    ProcessingRecipe(NamespacedKey machine, String input, Material output, int amount, int handAmount) {
        this.machine = machine;
        ingredient = new NamespacedKey("teaneko", input);
        vanilla = null;
        this.output = output;
        this.amount = amount;
        this.handAmount = handAmount;
    }

    /** 物流选择的工艺与图鉴登记共用同一配方标识。 */
    NamespacedKey id() {
        return new NamespacedKey("teaneko", machine.getKey() + "/" + ingredient.getKey());
    }

    /** 以实物键作为加工范围，工作台不参与机器的逐份加工。 */
    FoliaProcessingRecipe declaration() {
        return new FoliaProcessingRecipe(id(), machine, List.of(new FoliaIngredient(this, 1, true)),
                List.of(ItemStack.of(output, amount)));
    }

    /** 手工、图鉴和实机投料均认同一登记身份。 */
    @Override
    public boolean matches(ItemStack stack, IFoliaItemRegistry items) {
        return identify(machine, stack, items) == this;
    }

    /** {@inheritDoc} */
    @Override
    public List<ItemStack> examples(IFoliaItemRegistry items) {
        return List.of(vanilla == null ? items.create(ingredient, 1) : ItemStack.of(vanilla));
    }

    /** 在物品所属域核验登记身份，原版材料还要排除改名及附带组件的样品。 */
    static @Nullable ProcessingRecipe identify(NamespacedKey machine, ItemStack input, IFoliaItemRegistry items) {
        var key = items.keyOf(input).orElseGet(() -> input.getType().getKey());
        for (var recipe : values()) {
            if (!recipe.machine.equals(machine) || !recipe.ingredient.equals(key)) {
                continue;
            }
            if (recipe.vanilla != null) {
                return !items.hasIdentity(input) && input.isSimilar(ItemStack.of(recipe.vanilla)) ? recipe : null;
            }
            // 木芯允许沿用旧物品名和旧说明，铁砧改名或携带种袋品系的物品不能走任一路径。
            if (recipe.handAmount > 0 && (input.getPersistentDataContainer().has(ICropSeedItem.STRAIN)
                    || input.getItemMeta().displayName() != null)) {
                return null;
            }
            return recipe;
        }
        return null;
    }

    /**
     * 配方与实物共用的加工范围，离线读取配方时不装配在线服务。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    static final class Machines {
        static final NamespacedKey GRINDER = new NamespacedKey("teaneko", "grinder");
        static final NamespacedKey EXTRACTOR = new NamespacedKey("teaneko", "extractor");
        static final NamespacedKey SMELTER = new NamespacedKey("teaneko", "smelter");
        static final NamespacedKey STORAGE_INTERFACE = new NamespacedKey("teaneko", "storage_interface");

        private Machines() {
        }
    }
}
