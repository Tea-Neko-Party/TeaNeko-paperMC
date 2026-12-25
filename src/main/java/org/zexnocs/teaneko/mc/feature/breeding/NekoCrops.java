package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.inventory.ItemStack;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.item.api.FoliaMenuIcons;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitConflict;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitScope;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.List;
import java.util.Map;

import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;

/**
 * 声明猫猫科技首批作物、配对、硝磷基肥和作物架配方。只有原版种子与花能直接转为基础品系。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@Component
@CropTraitScope(trait = "tillers", include = "teaneko:wheat_seedling")
@CropTraitScope(trait = "fluff", include = "teaneko:dandelion_seedling")
@CropTraitScope(trait = "spring", include = "teaneko:cat_tail")
@CropTraitScope(trait = "affinity", tiers = 2)
@CropTraitScope(trait = "rooted", tiers = 3)
@CropTraitConflict({"early", "late"})
@CropTraitConflict(value = {"fertile", "shriveled"}, legacy = true)
@FoliaItemCategory(value = NekoCrops.CATEGORY, name = "i18n:breeding:category.teaneko.neko_tech", icon = Material.WHEAT,
        model = NekoCrops.TAIL_MODEL)
final class NekoCrops implements ICropFamily, IFoliaContentModule {
    static final String CATEGORY = "neko_tech";
    static final NamespacedKey FIELD = new NamespacedKey("teaneko", "breeding_field");
    static final NamespacedKey FERTILIZER = new NamespacedKey("teaneko", "nitrophosphate");
    static final String FIELD_MODEL = "teaneko:crops/breeding_field";
    static final NamespacedKey RACK = new NamespacedKey("teaneko", "crop_rack");
    static final String SINGLE_MODEL = "teaneko:crops/rack_single";
    static final String DOUBLE_MODEL = "teaneko:crops/rack_double";
    static final NamespacedKey CAT_TAIL = new NamespacedKey("teaneko", "cat_tail");
    static final NamespacedKey CAT_TAIL_EAR = new NamespacedKey("teaneko", "cat_tail_ear");
    static final String TAIL_MODEL = "teaneko:crops/cat_tail";
    private static final String PACKET = "teaneko:crops/seed_packet";
    static final String FOCUS = "teaneko:crops/journal/field_focus";
    static final String CROSS = "teaneko:crops/cross";
    private static final String HEART_MODEL = "teaneko:crops/cat_tail_curled";
    private static final String WHEAT_MODEL = "teaneko:crops/wheat_seedling";
    private static final String LEAF_MODEL = "teaneko:crops/wheat_curled";
    private static final String FLOWER_MODEL = "teaneko:crops/dandelion_seedling";
    private static final String TUFT_MODEL = "teaneko:crops/dandelion_tuft";

    private final CropLabels labels;
    private final CropSpecies wheat;
    private final CropSpecies dandelion;
    private final CropSpecies twin;

    NekoCrops(CropLabels labels) {
        this.labels = labels;
        var msg = labels.messages;
        wheat = new CropSpecies(
                new CropStrain(new NamespacedKey("teaneko", "wheat_seedling"), 0, 120, 4, 5, 2, Map.of()),
                msg.text("species.teaneko.wheat_seedling"), msg.text("item.teaneko.wheat_seedling.name"),
                0, 1, Material.WHEAT_SEEDS,
                new CropSpecies.Product(msg.text("species.teaneko.wheat_seedling"),
                        msg.text("product.teaneko.wheat_seedling.unit"),
                        (items, count) -> ItemStack.of(Material.WHEAT, count)),
                new CropSpecies.Form(msg.text("form.teaneko.wheat_seedling.normal"),
                        msg.text("form.teaneko.wheat_seedling.curled"),
                        parse(WHEAT_MODEL, "展叶小麦"), parse(LEAF_MODEL, "卷叶小麦")),
                "tillers", strain -> 0, strain -> 0,
                List.of(msg.text("guide.teaneko.plant.wheat_seedling")));
        dandelion = new CropSpecies(
                new CropStrain(new NamespacedKey("teaneko", "dandelion_seedling"), 0, 100, 5, 2, 4, Map.of()),
                msg.text("species.teaneko.dandelion_seedling"), msg.text("item.teaneko.dandelion_seedling.name"),
                0, 1.1, Material.DANDELION,
                new CropSpecies.Product(msg.text("species.teaneko.dandelion_seedling"),
                        msg.text("product.teaneko.dandelion_seedling.unit"),
                        (items, count) -> ItemStack.of(Material.DANDELION, count)),
                new CropSpecies.Form(msg.text("form.teaneko.dandelion_seedling.normal"),
                        msg.text("form.teaneko.dandelion_seedling.tuft"),
                        parse(FLOWER_MODEL, "散绒蒲公英"), parse(TUFT_MODEL, "抱绒蒲公英")),
                "fluff", strain -> 0, strain -> 0, List.of(msg.text("guide.teaneko.plant.dandelion_seedling")));
        twin = new CropSpecies(
                new CropStrain(CAT_TAIL, 0, 180, 4, 4, 3, Map.of()),
                msg.text("species.teaneko.cat_tail"), msg.text("item.teaneko.cat_tail.name"),
                1, 1.2, null,
                new CropSpecies.Product(msg.text("item.teaneko.cat_tail_ear.name"),
                        msg.text("product.teaneko.cat_tail.unit"),
                        (items, count) -> items.create(CAT_TAIL_EAR, count)),
                new CropSpecies.Form(msg.text("form.teaneko.cat_tail.straight"),
                        msg.text("form.teaneko.cat_tail.curled"),
                        parse(TAIL_MODEL, "直尾双尾麦"), parse(HEART_MODEL, "卷尾双尾麦")),
                "spring",
                strain -> 0, strain -> 0,
                List.of(msg.text("guide.teaneko.plant.cat_tail")), 0.20);
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("teaneko", "crop_breeding");
    }

    /** {@inheritDoc} */
    @Override
    public List<CropSpecies> species() {
        return List.of(wheat, twin, dandelion);
    }

    /** @return 每项只声明一次，未绑定到物种的定义不会进入物品或图鉴 */
    @Override
    public List<CropTrait> traits() {
        return NekoTraits.definitions(labels.messages);
    }

    /** {@inheritDoc} */
    @Override
    public List<CropCross> crosses() {
        return List.of(new CropCross(wheat.initial().species(), dandelion.initial().species(), CAT_TAIL));
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        return List.of(new Fertilizer(FERTILIZER, labels), new Rack(RACK, labels), new Wheat(wheat, labels),
                new Dandelion(dandelion, labels), new CatTail(twin, labels), new CatTailEar(CAT_TAIL_EAR, labels));
    }

    /**
     * 初始化时展开栅栏门标签，让任意木种共用一个合成结果和同一份图鉴条目。
     *
     * @param items 已初始化的物品注册表
     * @return 可在背包和工作台完成的两条无序配方
     */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        var gates = Tag.ITEMS_FENCE_GATES.getValues().stream()
                .sorted()
                .map(FoliaIngredientMatchers::material)
                .toArray(IFoliaIngredientMatcher[]::new);
        return List.of(
                FoliaStationRecipe.shapeless(FERTILIZER, items.create(FERTILIZER, 3),
                        FoliaIngredientMatchers.material(Material.GUNPOWDER),
                        FoliaIngredientMatchers.material(Material.BONE_MEAL)),
                FoliaStationRecipe.shapeless(RACK, items.create(RACK, 1),
                        FoliaIngredientMatchers.anyOf(gates),
                        FoliaIngredientMatchers.custom(FERTILIZER)));
    }

    /**
     * 每份基肥开辟一格育种田。土面作为展示变体随包校验，不注册可领取的耕地物品。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.2.0
     * @version MC-1.8.0
     */
    @FoliaItemCategory(value = "supplies", name = "i18n:item-browser:browser.teaneko.category.supplies",
            icon = Material.BONE_MEAL, model = "teaneko:crops/nitrophosphate")
    @FoliaItemModel(value = "teaneko:crops/nitrophosphate", variants = FIELD_MODEL,
            category = CATEGORY, recipeCategory = "supplies")
    @FoliaViewModel(value = FIELD_MODEL, connected = "teaneko:crops/breeding_rows")
    private record Fertilizer(NamespacedKey key, CropLabels labels) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            return labels.ordinary(key, Material.SUGAR);
        }
    }

    /**
     * 沿用原物品身份和两种模型资源。单架标记杂交点，旧双架不再开放放置。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.1.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:crops/rack", variants = {SINGLE_MODEL, DOUBLE_MODEL},
            category = CATEGORY, recipeCategory = "supplies")
    private record Rack(NamespacedKey key, CropLabels labels) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            return labels.ordinary(key, Material.OAK_FENCE_GATE);
        }
    }

    /**
     * 小麦种子与田间成排麦苗的模型声明。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.1.0
     * @version MC-1.8.0
     */
    @FoliaItemCategory(value = "seeds", name = "i18n:item-browser:browser.teaneko.category.seeds",
            icon = Material.WHEAT_SEEDS, model = WHEAT_MODEL)
    @FoliaItemModel(value = WHEAT_MODEL, variants = LEAF_MODEL,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = "teaneko:crops/rows", menuFallback = Material.WHEAT_SEEDS)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record Wheat(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 蒲公英种子与田间花株的模型声明。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.1.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = FLOWER_MODEL, variants = TUFT_MODEL,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.DANDELION)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record Dandelion(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 双尾麦种子沿用旧版猫尾穗的物品标识，已有种子仍可按原品系播种。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.1.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = TAIL_MODEL, variants = HEART_MODEL,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.TORCHFLOWER_SEEDS)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record CatTail(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 不带品系的猫尾穗。直尾与卷尾的产物共用相同身份和外观。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.3.1
     * @version MC-1.8.0
     */
    @FoliaItemCategory(value = "products", name = "i18n:item-browser:browser.teaneko.category.products",
            icon = Material.WHEAT, model = "teaneko:crops/cat_tail_ear")
    @FoliaItemModel(value = "teaneko:crops/cat_tail_ear",
            category = CATEGORY, recipeCategory = "products", menuFallback = Material.WHEAT)
    private record CatTailEar(NamespacedKey key, CropLabels labels) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            return labels.ordinary(key, Material.PAPER);
        }
    }
}
