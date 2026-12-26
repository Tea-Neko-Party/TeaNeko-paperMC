package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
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
import org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitConflict;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitScope;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.random.RandomGenerator;

import static net.kyori.adventure.text.Component.translatable;
import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;
import static org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage.Component.FLUFF;
import static org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage.Component.GRAIN;
import static org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage.Component.PULP;
import static org.zexnocs.teaneko.mc.feature.breeding.api.CropLineage.Component.RED;

/**
 * 登记起步作物、专属特性、种袋、收成和配方。原版材料直接起种，夜苔和一阶作物用带品系的种袋复种。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
@Component
@CropTraitScope(trait = "tillers", include = "teaneko:wheat_seedling")
@CropTraitScope(trait = "fluff", include = "teaneko:dandelion_seedling")
@CropTraitScope(trait = "spring", include = "teaneko:cat_tail")
@CropTraitScope(trait = "sugar", include = "teaneko:beetroot_seedling")
@CropTraitScope(trait = "rind", include = "teaneko:pumpkin_seedling")
@CropTraitScope(trait = "juicy", include = "teaneko:melon_seedling")
@CropTraitScope(trait = "fork", include = "teaneko:carrot_seedling")
@CropTraitScope(trait = "eyes", include = "teaneko:potato_seedling")
@CropTraitScope(trait = "dew", include = "teaneko:night_moss")
@CropTraitScope(trait = "sunny", include = "teaneko:fire_wheat")
@CropTraitScope(trait = "companion", include = "teaneko:bone_daisy")
@CropTraitScope(trait = "sticky", include = "teaneko:gel_flower")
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
    private static final String CROPS = "teaneko:crops/";
    private static final String BEETROOT = "beetroot_seedling";
    private static final String BEETROOT_FORM = "beetroot_heart";
    private static final String PUMPKIN = "pumpkin_seedling";
    private static final String PUMPKIN_FORM = "pumpkin_thick";
    private static final String MELON = "melon_seedling";
    private static final String MELON_FORM = "melon_red";
    private static final String CARROT = "carrot_seedling";
    private static final String CARROT_FORM = "carrot_forked";
    private static final String POTATO = "potato_seedling";
    private static final String POTATO_FORM = "potato_sprouted";
    private static final String NIGHT_MOSS = "night_moss";
    private static final String NIGHT_MOSS_FORM = "night_moss_dewy";
    private static final String FIRE_WHEAT = "fire_wheat";
    private static final String FIRE_WHEAT_FORM = "fire_wheat_golden";
    private static final String BONE_DAISY = "bone_daisy";
    private static final String BONE_DAISY_FORM = "bone_daisy_twin";
    private static final String GEL_FLOWER = "gel_flower";
    private static final String GEL_FLOWER_FORM = "gel_flower_sticky";
    static final NamespacedKey MOSS_SEED = new NamespacedKey("teaneko", NIGHT_MOSS);
    static final NamespacedKey FIRE_SEED = new NamespacedKey("teaneko", FIRE_WHEAT);
    private static final NamespacedKey NIGHT_DEW = new NamespacedKey("teaneko", "night_dew");
    private static final NamespacedKey FIRE_EAR = new NamespacedKey("teaneko", "fire_ear");
    private static final NamespacedKey BONE_TUFT = new NamespacedKey("teaneko", "bone_tuft");
    private static final NamespacedKey GEL_BEAD = new NamespacedKey("teaneko", "gel_bead");
    static final Set<NamespacedKey> PRODUCTS = Set.of(CAT_TAIL_EAR, NIGHT_DEW, FIRE_EAR, BONE_TUFT, GEL_BEAD);
    private static final int DEW_COST = 1;
    private static final int FLESH_COST = 4;
    private static final int BEAD_COST = 4;
    private static final int CRAFT_AMOUNT = 1;

    private final CropLabels labels;
    private final List<ICropSeedItem> seeds;

    /**
     * 额外一粒夜苔的机会与原版稀有池中一项等值。用整数票数保留三等分精度。
     *
     * @param looting 致死攻击者的有效抢夺等级，无加成时为零
     * @param rolls 当前死亡事件所在域的随机源
     * @return 是否额外掉落一粒完整种袋
     */
    static boolean dropsNightMoss(int looting, RandomGenerator rolls) {
        return rolls.nextInt(600) < 5 + 2 * looting;
    }

    NekoCrops(CropLabels labels) {
        this.labels = labels;
        var msg = labels.messages;
        var wheat = new CropSpecies(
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
        var dandelion = new CropSpecies(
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
        var twin = new CropSpecies(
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
        seeds = List.of(new Wheat(wheat, labels), new CatTail(twin, labels), new Dandelion(dandelion, labels),
                new Beetroot(crop(new CropStrain(new NamespacedKey("teaneko", BEETROOT), 0, 120, 3, 5, 3, Map.of()),
                        0, Material.BEETROOT_SEEDS, BEETROOT_FORM, msg.text("product.teaneko.beetroot_seedling.name"),
                        (items, count) -> ItemStack.of(Material.BEETROOT, count)), labels),
                new Pumpkin(crop(new CropStrain(new NamespacedKey("teaneko", PUMPKIN), 0, 160, 2, 5, 4, Map.of()),
                        0, Material.PUMPKIN_SEEDS, PUMPKIN_FORM, msg.text("product.teaneko.pumpkin_seedling.name"),
                        (items, count) -> ItemStack.of(Material.PUMPKIN, count)), labels),
                new Melon(crop(new CropStrain(new NamespacedKey("teaneko", MELON), 0, 140, 4, 4, 3, Map.of()),
                        0, Material.MELON_SEEDS, MELON_FORM, msg.text("product.teaneko.melon_seedling.name"),
                        (items, count) -> ItemStack.of(Material.MELON_SLICE, count)), labels),
                new Carrot(crop(new CropStrain(new NamespacedKey("teaneko", CARROT), 0, 100, 5, 3, 3, Map.of()),
                        0, Material.CARROT, CARROT_FORM, msg.text("product.teaneko.carrot_seedling.name"),
                        (items, count) -> ItemStack.of(Material.CARROT, count)), labels),
                new Potato(crop(new CropStrain(new NamespacedKey("teaneko", POTATO), 0, 120, 3, 4, 4, Map.of()),
                        0, Material.POTATO, POTATO_FORM, msg.text("product.teaneko.potato_seedling.name"),
                        (items, count) -> ItemStack.of(Material.POTATO, count)), labels),
                new NightMoss(crop(new CropStrain(MOSS_SEED, 0, 160, 3, 3, 5, Map.of()),
                        0, null, NIGHT_MOSS_FORM, msg.text("item.teaneko.night_dew.name"),
                        (items, count) -> items.create(NIGHT_DEW, count)), labels),
                new FireWheat(crop(new CropStrain(FIRE_SEED, 0, 200, 4, 4, 3, Map.of()),
                        1, null, FIRE_WHEAT_FORM, msg.text("item.teaneko.fire_ear.name"),
                        (items, count) -> items.create(FIRE_EAR, count)), labels),
                new BoneDaisy(crop(new CropStrain(new NamespacedKey("teaneko", BONE_DAISY), 0, 180, 4, 4, 3, Map.of()),
                        1, null, BONE_DAISY_FORM, msg.text("item.teaneko.bone_tuft.name"),
                        (items, count) -> items.create(BONE_TUFT, count)), labels),
                new GelFlower(crop(new CropStrain(new NamespacedKey("teaneko", GEL_FLOWER), 0, 200, 4, 4, 3, Map.of()),
                        1, null, GEL_FLOWER_FORM, msg.text("item.teaneko.gel_bead.name"),
                        (items, count) -> items.create(GEL_BEAD, count)), labels));
    }

    /** 起步作物沿用相同的成长和收获流程。新增种袋没有旧基因位点，不能借旧格式凭空恢复专属特性。 */
    private CropSpecies crop(CropStrain initial, int tier, @Nullable Material starter, String special,
                             String product, BiFunction<IFoliaItemRegistry, Integer, ItemStack> factory) {
        var msg = labels.messages;
        var id = initial.species().getKey();
        return new CropSpecies(initial, msg.text("species.teaneko." + id), msg.text("item.teaneko." + id + ".name"),
                tier, tier == 0 ? 1.0 : 1.2, starter,
                new CropSpecies.Product(product, msg.text("product.teaneko." + id + ".unit"), factory),
                new CropSpecies.Form(msg.text("form.teaneko.normal"), msg.text("form.teaneko." + id + ".special"),
                        parse(CROPS + id, id), parse(CROPS + special, special)),
                null, strain -> 0, strain -> 0, List.of(msg.text("guide.teaneko.plant." + id)));
    }

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("teaneko", "crop_breeding");
    }

    /** {@inheritDoc} */
    @Override
    public List<CropSpecies> species() {
        return seeds.stream().map(ICropSeedItem::species).toList();
    }

    /** @return 每项只声明一次，未绑定到物种的定义不会进入物品或图鉴 */
    @Override
    public List<CropTrait> traits() {
        return NekoTraits.definitions(labels.messages);
    }

    /** 育出需求与成熟供粉分别声明。旧双尾麦也由此编译，不再额外登记固定配对。 */
    @Override
    public Map<NamespacedKey, CropLineage> lineages() {
        return Map.ofEntries(
                Map.entry(new NamespacedKey("teaneko", "wheat_seedling"),
                        new CropLineage(Map.of(GRAIN, 100), Map.of(GRAIN, 100))),
                Map.entry(new NamespacedKey("teaneko", "dandelion_seedling"),
                        new CropLineage(Map.of(FLUFF, 100), Map.of(FLUFF, 100))),
                Map.entry(new NamespacedKey("teaneko", BEETROOT),
                        new CropLineage(Map.of(RED, 100), Map.of(RED, 100))),
                Map.entry(new NamespacedKey("teaneko", PUMPKIN),
                        new CropLineage(Map.of(FLUFF, 80, RED, 20), Map.of(FLUFF, 70, RED, 30))),
                Map.entry(new NamespacedKey("teaneko", MELON),
                        new CropLineage(Map.of(RED, 20, PULP, 80), Map.of(FLUFF, 20, PULP, 80))),
                Map.entry(new NamespacedKey("teaneko", CARROT),
                        new CropLineage(Map.of(RED, 80, PULP, 20), Map.of(GRAIN, 20, RED, 80))),
                Map.entry(new NamespacedKey("teaneko", POTATO),
                        new CropLineage(Map.of(GRAIN, 80, PULP, 20), Map.of(GRAIN, 90, PULP, 10))),
                Map.entry(MOSS_SEED,
                        new CropLineage(Map.of(PULP, 100), Map.of(PULP, 100))),
                Map.entry(CAT_TAIL,
                        new CropLineage(Map.of(GRAIN, 50, FLUFF, 50), Map.of(GRAIN, 60, FLUFF, 40))),
                Map.entry(FIRE_SEED,
                        new CropLineage(Map.of(GRAIN, 50, RED, 50), Map.of(GRAIN, 70, RED, 30))),
                Map.entry(new NamespacedKey("teaneko", BONE_DAISY),
                        new CropLineage(Map.of(FLUFF, 50, RED, 50), Map.of(FLUFF, 30, RED, 70))),
                Map.entry(new NamespacedKey("teaneko", GEL_FLOWER),
                        new CropLineage(Map.of(FLUFF, 50, PULP, 50), Map.of(FLUFF, 60, PULP, 40))));
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        var items = new ArrayList<IFoliaItemDefinition>();
        items.add(new Fertilizer(FERTILIZER, labels));
        items.add(new Rack(RACK, labels));
        items.addAll(seeds);
        items.add(new CatTailEar(CAT_TAIL_EAR, labels));
        items.add(new NightDew(NIGHT_DEW, labels));
        items.add(new FireEar(FIRE_EAR, labels));
        items.add(new BoneTuft(BONE_TUFT, labels));
        items.add(new GelBead(GEL_BEAD, labels));
        return List.copyOf(items);
    }

    /**
     * 初始化时展开栅栏门标签，让任意木种共用一个合成结果和同一份图鉴条目。
     *
     * @param items 已初始化的物品注册表
     * @return 基肥与作物架可在背包合成，两种材料转化仅限工作台，每份原料独占一格
     */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        var gates = Tag.ITEMS_FENCE_GATES.getValues().stream()
                .sorted()
                .map(FoliaIngredientMatchers::material)
                .toArray(IFoliaIngredientMatcher[]::new);
        var leather = new IFoliaIngredientMatcher[DEW_COST + FLESH_COST];
        Arrays.fill(leather, 0, DEW_COST, FoliaIngredientMatchers.custom(NIGHT_DEW));
        Arrays.fill(leather, DEW_COST, leather.length, FoliaIngredientMatchers.material(Material.ROTTEN_FLESH));
        var slime = new IFoliaIngredientMatcher[BEAD_COST];
        Arrays.fill(slime, FoliaIngredientMatchers.custom(GEL_BEAD));
        return List.of(
                FoliaStationRecipe.shapeless(FERTILIZER, items.create(FERTILIZER, 3),
                        FoliaIngredientMatchers.material(Material.GUNPOWDER),
                        FoliaIngredientMatchers.material(Material.BONE_MEAL)),
                FoliaStationRecipe.shapeless(RACK, items.create(RACK, 1),
                        FoliaIngredientMatchers.anyOf(gates),
                        FoliaIngredientMatchers.custom(FERTILIZER)),
                FoliaStationRecipe.shapeless(new NamespacedKey("teaneko", "night_dew_leather"),
                        ItemStack.of(Material.LEATHER, CRAFT_AMOUNT), leather).workbenchOnly(),
                FoliaStationRecipe.shapeless(new NamespacedKey("teaneko", "gel_bead_slime_ball"),
                        ItemStack.of(Material.SLIME_BALL, CRAFT_AMOUNT), slime).workbenchOnly());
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
            return labels.ordinary(key, Material.SUGAR, Map.of());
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
            return labels.ordinary(key, Material.OAK_FENCE_GATE, Map.of());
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
     * 甜菜种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + BEETROOT, variants = CROPS + BEETROOT_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.BEETROOT_SEEDS)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record Beetroot(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 南瓜种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + PUMPKIN, variants = CROPS + PUMPKIN_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.PUMPKIN_SEEDS)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record Pumpkin(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 西瓜种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + MELON, variants = CROPS + MELON_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.MELON_SEEDS)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record Melon(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 胡萝卜种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + CARROT, variants = CROPS + CARROT_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.CARROT)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record Carrot(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 马铃薯种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + POTATO, variants = CROPS + POTATO_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.POTATO)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record Potato(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 夜苔种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + NIGHT_MOSS, variants = CROPS + NIGHT_MOSS_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.MOSS_CARPET)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record NightMoss(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 火绒麦种袋和成排麦苗共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + FIRE_WHEAT, variants = CROPS + FIRE_WHEAT_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = "teaneko:crops/rows", menuFallback = Material.WHEAT_SEEDS)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record FireWheat(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 骨绒菊种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + BONE_DAISY, variants = CROPS + BONE_DAISY_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.OXEYE_DAISY)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record BoneDaisy(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 凝胶花种袋和交叉植株共用两套形态。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = CROPS + GEL_FLOWER, variants = CROPS + GEL_FLOWER_FORM,
            category = CATEGORY, recipeCategory = "seeds", iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS, menuFallback = Material.PINK_TULIP)
    @FoliaMenuIcons(stages = {5, 7}, focus = FOCUS)
    @FoliaViewModel(lift = 15f / 16)
    private record GelFlower(CropSpecies species, CropLabels labels) implements ICropSeedItem {
    }

    /**
     * 自定义收成只共用纸载体，物品标识、名称、用途和模型分别登记。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private interface IHarvest extends IFoliaItemDefinition {
        /** @return 与种袋和田间共用的文案 */
        CropLabels labels();

        /** @return 由实际配方提供的用量及可翻译原版材料，普通材料不需要参数 */
        default Map<String, ?> usage() {
            return Map.of();
        }

        /** {@inheritDoc} */
        @Override
        default ItemStack createStack() {
            return labels().ordinary(key(), Material.PAPER, usage());
        }
    }

    /**
     * 不带品系的猫尾穗。直尾与卷尾的产物共用相同身份和外观。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.3.1
     * @version MC-1.8.0
     */
    @FoliaItemCategory(value = "products", name = "i18n:item-browser:browser.teaneko.category.products",
            icon = Material.WHEAT, model = "teaneko:crops/cat_tail_ear")
    @FoliaItemModel(value = "teaneko:crops/cat_tail_ear",
            category = CATEGORY, recipeCategory = "products", menuFallback = Material.WHEAT)
    private record CatTailEar(NamespacedKey key, CropLabels labels) implements IHarvest {
    }

    /**
     * 夜露只登记材料身份，不写入母株品系。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:crops/night_dew",
            category = CATEGORY, recipeCategory = "products", menuFallback = Material.GHAST_TEAR)
    private record NightDew(NamespacedKey key, CropLabels labels) implements IHarvest {
        /** {@inheritDoc} */
        @Override
        public Map<String, ?> usage() {
            return Map.of("dew", DEW_COST, "flesh", FLESH_COST, "input", translatable("item.minecraft.rotten_flesh"),
                    "amount", CRAFT_AMOUNT, "result", translatable("item.minecraft.leather"));
        }
    }

    /**
     * 火绒穗只登记材料身份，不写入母株品系。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:crops/fire_ear",
            category = CATEGORY, recipeCategory = "products", menuFallback = Material.BLAZE_POWDER)
    private record FireEar(NamespacedKey key, CropLabels labels) implements IHarvest {
    }

    /**
     * 骨绒球只登记材料身份，不写入母株品系。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:crops/bone_tuft",
            category = CATEGORY, recipeCategory = "products", menuFallback = Material.BONE_MEAL)
    private record BoneTuft(NamespacedKey key, CropLabels labels) implements IHarvest {
    }

    /**
     * 胶珠只登记材料身份，不写入母株品系。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FoliaItemModel(value = "teaneko:crops/gel_bead",
            category = CATEGORY, recipeCategory = "products", menuFallback = Material.SLIME_BALL)
    private record GelBead(NamespacedKey key, CropLabels labels) implements IHarvest {
        /** {@inheritDoc} */
        @Override
        public Map<String, ?> usage() {
            return Map.of("beads", BEAD_COST, "amount", CRAFT_AMOUNT,
                    "result", translatable("item.minecraft.slime_ball"));
        }
    }
}
