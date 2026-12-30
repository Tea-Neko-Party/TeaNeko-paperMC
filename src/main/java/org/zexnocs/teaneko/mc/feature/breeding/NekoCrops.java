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
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTrait;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitConflict;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropTraitScope;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.random.RandomGenerator;

import static net.kyori.adventure.text.Component.translatable;
import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;
import static org.zexnocs.teaneko.mc.feature.breeding.CropItemModels.CATEGORY;
import static org.zexnocs.teaneko.mc.feature.breeding.CropItemModels.FOCUS;
import static org.zexnocs.teaneko.mc.feature.breeding.CropItemModels.PACKET;

/**
 * 登记起步作物、专属特性、种袋、收成和配方。原版材料直接起种，夜苔和一阶作物用带品系的种袋复种。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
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
@FoliaItemCategory(value = CATEGORY, name = "i18n:breeding:category.teaneko.neko_tech", icon = Material.WHEAT,
        model = NekoCrops.TAIL_MODEL)
final class NekoCrops implements ICropFamily, IFoliaContentModule {
    static final NamespacedKey FIELD = new NamespacedKey("teaneko", "breeding_field");
    static final NamespacedKey FERTILIZER = new NamespacedKey("teaneko", "nitrophosphate");
    static final String FIELD_MODEL = "teaneko:crops/breeding_field";
    static final NamespacedKey RACK = new NamespacedKey("teaneko", "crop_rack");
    static final String SINGLE_MODEL = "teaneko:crops/rack_single";
    static final String DOUBLE_MODEL = "teaneko:crops/rack_double";
    static final NamespacedKey CAT_TAIL = new NamespacedKey("teaneko", "cat_tail");
    static final NamespacedKey CAT_TAIL_EAR = new NamespacedKey("teaneko", "cat_tail_ear");
    private static final NamespacedKey SPIDER_ORCHID = new NamespacedKey("teaneko", "spider_orchid");
    private static final NamespacedKey SPIDER_RECIPE = new NamespacedKey("teaneko", "spider_orchid_seed");
    static final String TAIL_MODEL = "teaneko:crops/cat_tail";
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
    private static final int DEW_COST = 1;
    private static final int FLESH_COST = 4;
    private static final int BEAD_COST = 4;
    private static final int CRAFT_AMOUNT = 1;

    private final CropLabels labels;
    private final List<ICropSeedItem> seeds;
    private final List<ICropHarvest> harvests;
    final Set<NamespacedKey> products;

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

    /**
     * 在装配作物族时核对首粒配方，避免配方服务尚未启动时发布没有实际来源的种袋。
     *
     * @param labels 当前物品和作物共用的文案
     * @throws IllegalArgumentException 物种、模型、首粒来源或收成与实物声明冲突
     */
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
                List.of(msg.text("guide.teaneko.plant.cat_tail")));
        var bags = new ArrayList<ICropSeedItem>(List.of(
                new Wheat(wheat, labels), new CatTail(twin, labels), new Dandelion(dandelion, labels),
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
                        (items, count) -> items.create(GEL_BEAD, count)), labels)));
        var declarations = HybridFile.bundled().species();
        if (!declarations.containsKey(SPIDER_ORCHID)) {
            throw new IllegalArgumentException("育种配置缺少配方 " + SPIDER_RECIPE + " 的产出物种：" + SPIDER_ORCHID);
        }
        for (var declaration : declarations.values()) {
            var binding = declaration.binding();
            var recipe = declaration.id().equals(SPIDER_ORCHID) ? SPIDER_RECIPE : null;
            if (!Objects.equals(binding.firstRecipe(), recipe)) {
                throw new IllegalArgumentException("育种配置中的首粒配方与工作台产物不符：" + declaration.id()
                        + "，登记配方为 " + binding.firstRecipe() + "，实际配方为 " + recipe);
            }
            if (Material.FERMENTED_SPIDER_EYE.getKey().equals(binding.starter())) {
                throw new IllegalArgumentException("发酵蜘蛛眼不能直接作为育种种源：" + declaration.id());
            }
            if (binding.kind().equals("standard")) {
                bags.add(standard(declaration));
            }
        }
        var ids = new HashSet<NamespacedKey>();
        for (var seed : bags) {
            var id = seed.key();
            var row = declarations.get(id);
            if (!ids.add(id) || row == null || row.tier() != seed.species().tier()
                    || !row.model().equals(seed.species().form().normalModel())
                    || !row.model().equals(FoliaItemModelUtils.declaredBy(seed.getClass()))) {
                throw new IllegalArgumentException("hybrid.json 与种袋标识、阶位或模型不符：" + id);
            }
        }
        if (!ids.equals(declarations.keySet())) {
            var missing = new HashSet<>(declarations.keySet());
            missing.removeAll(ids);
            throw new IllegalArgumentException("hybrid.json 缺少对应种袋：" + missing);
        }
        seeds = List.copyOf(bags);

        var yields = new ArrayList<ICropHarvest>(List.of(new CatTailEar(CAT_TAIL_EAR, labels),
                new NightDew(NIGHT_DEW, labels), new FireEar(FIRE_EAR, labels),
                new BoneTuft(BONE_TUFT, labels), new GelBead(GEL_BEAD, labels)));
        GeneratedCropItems.PRODUCTS.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .forEach(entry -> yields.add(entry.getValue().apply(entry.getKey(), labels)));
        var keys = new HashSet<NamespacedKey>();
        for (var item : yields) {
            if (!keys.add(item.key()) || ids.contains(item.key()) || item.key().equals(FERTILIZER)
                    || item.key().equals(RACK)) {
                throw new IllegalArgumentException("育种收成与已有物品标识冲突：" + item.key());
            }
        }
        harvests = List.copyOf(yields);
        products = Set.copyOf(keys);
    }

    /** 同模板物种共用起始品系与收获规则，只有物品类型及资源注解随构建生成。 */
    private ICropSeedItem standard(HybridConfig.Species row) {
        var id = row.id();
        var binding = row.binding();
        var initial = Objects.requireNonNull(binding.initial());
        var product = Objects.requireNonNull(binding.product());
        var msg = labels.messages;
        String suffix = id.getNamespace() + "." + id.getKey();
        String name = msg.text("species." + suffix);
        var values = Map.of("species", name);
        String packet = "item." + suffix + ".name";
        String seedName = msg.contains(packet) ? msg.text(packet) : msg.format("seed.standard.name", values);
        var strain = new CropStrain(id, 0, initial.seconds(), initial.growth(), initial.yield(), initial.resistance(),
                Map.of());
        String unitKey = "product." + suffix + ".unit";
        String unit = msg.text(msg.contains(unitKey) ? unitKey : "product.standard.unit");
        boolean sowsHarvest = product.kind().equals("vanilla") && product.id().equals(binding.starter());
        CropSpecies.Product harvest;
        if (product.kind().equals("vanilla")) {
            var material = material(product.id());
            String productKey = "product." + suffix + ".name";
            String output = msg.contains(productKey) ? msg.text(productKey)
                    : sowsHarvest ? name : msg.format("product.standard.name", values);
            harvest = new CropSpecies.Product(output, unit, (items, count) -> ItemStack.of(material, count));
        } else {
            String output = product.kind().equals("paper")
                    ? msg.text("item." + product.id().getNamespace() + "." + product.id().getKey() + ".name")
                    : msg.format("product.standard.name", values);
            harvest = new CropSpecies.Product(output, unit, (items, count) -> items.create(product.id(), count));
        }
        var form = new CropSpecies.Form(msg.text("form.teaneko.normal"), msg.text("form.standard.special"),
                row.model(), Objects.requireNonNull(binding.specialModel()));
        List<String> hints;
        if (sowsHarvest) {
            hints = List.of(msg.format("guide.standard.starter", Map.of("starter", harvest.name())));
        } else if (row.tier() > 0 && binding.starter() == null) {
            // 合成来源和当前规则下的杂交推荐由图鉴在建页时补充。
            hints = List.of();
        } else {
            hints = List.of(msg.format("guide.standard.plant", values));
        }
        var species = new CropSpecies(strain, name, seedName, row.tier(),
                initial.difficulty(), binding.starter() == null ? null : material(binding.starter()),
                harvest, form, null, seed -> 0, seed -> 0, hints);
        var factory = GeneratedCropItems.SEEDS.get(id);
        if (factory == null) {
            throw new IllegalArgumentException("未生成育种配置对应的种袋：" + id);
        }
        return factory.apply(species, labels);
    }

    /** 构建时只读取枚举，原版物品注册表须等到服务端初始化后才能访问。 */
    private static Material material(NamespacedKey id) {
        var material = Material.getMaterial(id.getKey().toUpperCase(Locale.ROOT));
        if (!id.getNamespace().equals("minecraft") || material == null || material == Material.AIR) {
            throw new IllegalArgumentException("育种配置声明的原版材料无效：" + id);
        }
        return material;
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

    /** {@inheritDoc} */
    @Override
    public boolean usesHybridRules() {
        return true;
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        var items = new ArrayList<IFoliaItemDefinition>();
        items.add(new Fertilizer(FERTILIZER, labels));
        items.add(new Rack(RACK, labels));
        items.addAll(seeds);
        items.addAll(harvests);
        return List.copyOf(items);
    }

    /**
     * 在全局域等待物品表完整发布后核实通用收成。不能将另一种种袋当作无品系的材料发放。
     *
     * @param items 已初始化的物品注册表
     * @throws IllegalArgumentException 原版材料不可存放，或登记的收成不存在、带品系
     */
    void validateProducts(IFoliaItemRegistry items) {
        for (var row : HybridFile.bundled().species().values()) {
            var binding = row.binding();
            var product = binding.product();
            if (product == null) {
                continue;
            }
            if (binding.starter() != null && !material(binding.starter()).isItem()
                    || product.kind().equals("vanilla") && !material(product.id()).isItem()) {
                throw new IllegalArgumentException("育种配置中的播种物或收成不是原版物品：" + row.id());
            }
            if (product.kind().equals("registered")
                    && items.create(product.id(), 1).getPersistentDataContainer().has(ICropSeedItem.STRAIN)) {
                throw new IllegalArgumentException("育种收成不能指向带品系的种子：" + product.id());
            }
        }
    }

    /**
     * 初始化时展开栅栏门标签，让任意木种共用一个合成结果和同一份图鉴条目。
     *
     * @param items 已初始化的物品注册表
     * @return 基肥与杂交架允许登记样板，蜘蛛种子、皮革与黏液球仅限工作台。
     *         灯孢和日镜片的转化可在背包、工作台和合成器中完成，每份原料独占一格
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
        var spore = FoliaIngredientMatchers.custom(new NamespacedKey("teaneko", "lamp_spore"));
        var mirror = FoliaIngredientMatchers.custom(new NamespacedKey("teaneko", "sun_mirror"));
        return List.of(
                FoliaStationRecipe.shapeless(FERTILIZER, items.create(FERTILIZER, 3),
                        FoliaIngredientMatchers.material(Material.GUNPOWDER),
                        FoliaIngredientMatchers.material(Material.BONE_MEAL)).allowPattern(1),
                FoliaStationRecipe.shapeless(RACK, items.create(RACK, 1),
                        FoliaIngredientMatchers.anyOf(gates),
                        FoliaIngredientMatchers.custom(FERTILIZER)).allowPattern(1),
                FoliaStationRecipe.shapeless(SPIDER_RECIPE, items.create(SPIDER_ORCHID, 1),
                        new EarIngredient(CAT_TAIL_EAR),
                        FoliaIngredientMatchers.plain(Material.FERMENTED_SPIDER_EYE)).workbenchOnly(),
                FoliaStationRecipe.shapeless(new NamespacedKey("teaneko", "night_dew_leather"),
                        ItemStack.of(Material.LEATHER, CRAFT_AMOUNT), leather).workbenchOnly(),
                FoliaStationRecipe.shapeless(new NamespacedKey("teaneko", "gel_bead_slime_ball"),
                        ItemStack.of(Material.SLIME_BALL, CRAFT_AMOUNT), slime).workbenchOnly(),
                FoliaStationRecipe.shapeless(new NamespacedKey("teaneko", "lamp_spore_glow_ink_sac"),
                        ItemStack.of(Material.GLOW_INK_SAC), spore, spore,
                        FoliaIngredientMatchers.plain(Material.INK_SAC)),
                FoliaStationRecipe.shapeless(new NamespacedKey("teaneko", "sun_mirror_tinted_glass"),
                        ItemStack.of(Material.TINTED_GLASS), mirror, mirror,
                        FoliaIngredientMatchers.plain(Material.GLASS)));
    }

    /**
     * 蛛瞳兰首粒配方按收成身份取穗，不依赖登记作物时的标签和工厂。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record EarIngredient(NamespacedKey key) implements IFoliaIngredientMatcher {
        /** 旧穗可能保留旧说明和物品名，铁砧另写的自定义名才表示玩家改名。 */
        @Override
        public boolean matches(ItemStack stack, IFoliaItemRegistry registry) {
            return registry.keyOf(stack).filter(key::equals).isPresent()
                    && !stack.getPersistentDataContainer().has(ICropSeedItem.STRAIN)
                    && stack.getItemMeta().displayName() == null;
        }

        /** {@inheritDoc} */
        @Override
        public List<ItemStack> examples(IFoliaItemRegistry registry) {
            return List.of(registry.create(key, 1));
        }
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
    private record CatTailEar(NamespacedKey key, CropLabels labels) implements ICropHarvest {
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
    private record NightDew(NamespacedKey key, CropLabels labels) implements ICropHarvest {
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
    private record FireEar(NamespacedKey key, CropLabels labels) implements ICropHarvest {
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
    private record BoneTuft(NamespacedKey key, CropLabels labels) implements ICropHarvest {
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
    private record GelBead(NamespacedKey key, CropLabels labels) implements ICropHarvest {
        /** {@inheritDoc} */
        @Override
        public Map<String, ?> usage() {
            return Map.of("beads", BEAD_COST, "amount", CRAFT_AMOUNT,
                    "result", translatable("item.minecraft.slime_ball"));
        }
    }
}
