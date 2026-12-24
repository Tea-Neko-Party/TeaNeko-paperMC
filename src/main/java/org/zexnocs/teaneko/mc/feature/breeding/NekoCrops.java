package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Tag;
import org.bukkit.inventory.ItemStack;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.esc.EscSystem;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;

/**
 * 声明猫猫科技首批作物、配对、硝磷基肥和杂交架配方。只有原版种子与花能直接转为基础品系。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
@Component
@FoliaItemCategory(value = NekoCrops.CATEGORY, name = "猫猫科技", icon = Material.WHEAT,
        model = NekoCrops.TAIL_MODEL)
final class NekoCrops implements ICropFamily, IFoliaContentModule {
    static final String CATEGORY = "neko_tech";
    static final NamespacedKey FIELD = new NamespacedKey("teaneko", "breeding_field");
    static final NamespacedKey FERTILIZER = new NamespacedKey("teaneko", "nitrophosphate");
    static final String FIELD_MODEL = "teaneko:crops/breeding_field";
    static final NamespacedKey RACK = new NamespacedKey("teaneko", "crop_rack");
    static final String RACK_RECIPE = "任意栅栏门加一份硝磷基肥，合成杂交架。";
    static final String SINGLE_MODEL = "teaneko:crops/rack_single";
    static final String DOUBLE_MODEL = "teaneko:crops/rack_double";
    static final NamespacedKey CAT_TAIL = new NamespacedKey("teaneko", "cat_tail");
    static final NamespacedKey CAT_TAIL_EAR = new NamespacedKey("teaneko", "cat_tail_ear");
    static final String TAIL_MODEL = "teaneko:crops/cat_tail";
    private static final String PACKET = "teaneko:crops/seed_packet";
    static final String CROSS = "teaneko:crops/cross";
    private static final String HEART_MODEL = "teaneko:crops/cat_tail_curled";
    private static final String WHEAT_MODEL = "teaneko:crops/wheat_seedling";
    private static final String LEAF_MODEL = "teaneko:crops/wheat_curled";
    private static final String FLOWER_MODEL = "teaneko:crops/dandelion_seedling";
    private static final String TUFT_MODEL = "teaneko:crops/dandelion_tuft";

    private static final CropSpecies WHEAT = new CropSpecies(
            new CropStrain(new NamespacedKey("teaneko", "wheat_seedling"), 0, 120, 4, 5, 2, Map.of()),
            "小麦", "育种小麦种子", 0, 1, Material.WHEAT_SEEDS,
            new CropSpecies.Product("小麦", "份", (items, count) -> ItemStack.of(Material.WHEAT, count)),
            new CropSpecies.Form("展叶", "卷叶", parse(WHEAT_MODEL, "展叶小麦"), parse(LEAF_MODEL, "卷叶小麦")),
            new CropSpecies.Trait("tillers", "分蘖", 3, 40, "先收得至少一粒种子，\n再判定能否多收一粒。",
                    n -> "有种时 " + 20 * n + "% 加一粒"),
            strain -> 0, new CropSpecies.Effect(0, List.of(new EscSystem<>("teaneko:wheat/tillers", 0,
                    Set.of(CropStrain.TRAITS), (strain, initial, chance) -> chance + 20 * strain.level("tillers")))),
            List.of("普通小麦种子可播种。", "配蒲公英能育出双尾麦。"));
    private static final CropSpecies DANDELION = new CropSpecies(
            new CropStrain(new NamespacedKey("teaneko", "dandelion_seedling"), 0, 100, 5, 2, 4, Map.of()),
            "蒲公英", "蒲公英种子", 0, 1.1, Material.DANDELION,
            new CropSpecies.Product("蒲公英", "朵", (items, count) -> ItemStack.of(Material.DANDELION, count)),
            new CropSpecies.Form("散绒", "抱绒", parse(FLOWER_MODEL, "散绒蒲公英"), parse(TUFT_MODEL, "抱绒蒲公英")),
            new CropSpecies.Trait("fluff", "绒长", 3, 40, "成熟后为周围空架\n缩短下轮等待时间。\n多株取最高，不叠加。",
                    n -> "邻架等待减 " + n + " 秒"),
            new CropSpecies.Effect(0, List.of(new EscSystem<>("teaneko:dandelion/fluff", 0,
                    Set.of(CropStrain.TRAITS), (strain, initial, seconds) -> seconds + strain.level("fluff")))),
            strain -> 0, List.of("整朵播种得到起始品系。", "配小麦能育出双尾麦。"));
    private static final CropSpecies TWIN = new CropSpecies(
            new CropStrain(CAT_TAIL, 0, 180, 4, 4, 3, Map.of()), "双尾麦", "双尾麦种子", 1, 1.2, null,
            new CropSpecies.Product("猫尾穗", "支", (items, count) -> items.create(CAT_TAIL_EAR, count)),
            new CropSpecies.Form("直尾", "卷尾", parse(TAIL_MODEL, "直尾双尾麦"), parse(HEART_MODEL, "卷尾双尾麦")),
            new CropSpecies.Trait("spring", "回弹", 3, 40, "有回弹就会卷尾。\n让两株双尾麦供粉，\n可将回弹传给子代。\n等级不影响产量。",
                    n -> "卷尾外观，同族可遗传"),
            strain -> 0, strain -> 0, List.of("由小麦和蒲公英杂交。",
            "猫尾穗是材料，不能播种。"));

    // 旧物品只更新说明和外观，仍按平台身份与品系字节确认能否播种。
    static final Map<NamespacedKey, String> OLD_SEED_NAMES = Map.of(
            WHEAT.initial().species(), "小麦种苗",
            DANDELION.initial().species(), "蒲公英种苗",
            CAT_TAIL, "猫尾穗");

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return new NamespacedKey("teaneko", "crop_breeding");
    }

    /** {@inheritDoc} */
    @Override
    public List<CropSpecies> species() {
        return List.of(WHEAT, DANDELION, TWIN);
    }

    /** {@inheritDoc} */
    @Override
    public List<CropCross> crosses() {
        return List.of(new CropCross(WHEAT.initial().species(), DANDELION.initial().species(), TWIN.initial().species(),
                (wheat, flower) -> 0.20));
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        return List.of(new Fertilizer(FERTILIZER), new Rack(RACK), new Wheat(WHEAT),
                new Dandelion(DANDELION), new CatTail(TWIN), new CatTailEar(CAT_TAIL_EAR));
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
     * @date 2026/12/24
     * @since MC-1.2.0
     * @version MC-1.4.0
     */
    @FoliaItemModel(value = "teaneko:crops/nitrophosphate", variants = FIELD_MODEL, category = CATEGORY)
    @FoliaViewModel(value = FIELD_MODEL, connected = "teaneko:crops/breeding_rows")
    private record Fertilizer(NamespacedKey key) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            var fertilizer = ItemStack.of(Material.SUGAR);
            if (!fertilizer.editMeta(meta -> {
                meta.itemName(text("硝磷基肥", GOLD));
                meta.lore(List.of(
                        text("右键普通耕地，消耗 1 份转化为育种田。", GRAY).decoration(ITALIC, false),
                        text(RACK_RECIPE, YELLOW).decoration(ITALIC, false),
                        text("种小麦和蒲公英，第三格空田搭架接粉。", GREEN).decoration(ITALIC, false)));
            })) {
                throw new IllegalStateException("无法写入硝磷基肥说明。");
            }
            return fertilizer;
        }
    }

    /**
     * 沿用原物品身份和两种模型资源。单架标记杂交点，旧双架不再开放放置。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    @FoliaItemModel(value = "teaneko:crops/rack", variants = {SINGLE_MODEL, DOUBLE_MODEL}, category = CATEGORY)
    @FoliaViewModel(value = SINGLE_MODEL, rotations = {FoliaViewRotation.NONE, FoliaViewRotation.LEFT},
            carrier = Material.OAK_FENCE_GATE)
    private record Rack(NamespacedKey key) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            var rack = ItemStack.of(Material.OAK_FENCE_GATE);
            if (!rack.editMeta(meta -> {
                meta.itemName(text("杂交架", GOLD));
                meta.lore(List.of(
                        text("搭在空育种田上，让邻近的成熟植株供粉。", GRAY).decoration(ITALIC, false),
                        text("空架接粉，收获留架，拆架留苗。", GREEN).decoration(ITALIC, false),
                        text("潜行空手右键查看下一次检测。", YELLOW).decoration(ITALIC, false)));
            })) {
                throw new IllegalStateException("无法写入杂交架说明。");
            }
            return rack;
        }
    }

    /**
     * 小麦种子与田间成排麦苗的模型声明。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    @FoliaItemModel(value = WHEAT_MODEL, variants = LEAF_MODEL, category = CATEGORY, iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = "teaneko:crops/rows")
    @FoliaViewModel(lift = 15f / 16)
    private record Wheat(CropSpecies species) implements ICropSeedItem {
    }

    /**
     * 蒲公英种子与田间花株的模型声明。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    @FoliaItemModel(value = FLOWER_MODEL, variants = TUFT_MODEL, category = CATEGORY, iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS)
    @FoliaViewModel(lift = 15f / 16)
    private record Dandelion(CropSpecies species) implements ICropSeedItem {
    }

    /**
     * 双尾麦种子沿用旧版猫尾穗的物品标识，已有种子仍可按原品系播种。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.1.0
     * @version MC-1.4.0
     */
    @FoliaItemModel(value = TAIL_MODEL, variants = HEART_MODEL, category = CATEGORY, iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS)
    @FoliaViewModel(lift = 15f / 16)
    private record CatTail(CropSpecies species) implements ICropSeedItem {
    }

    /**
     * 不带品系的猫尾穗。直尾与卷尾的产物共用相同身份和外观。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.3.1
     * @version MC-1.3.1
     */
    @FoliaItemModel(value = "teaneko:crops/cat_tail_ear", category = CATEGORY)
    private record CatTailEar(NamespacedKey key) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            var ear = ItemStack.of(Material.PAPER);
            if (!ear.editMeta(meta -> {
                meta.itemName(text("猫尾穗", GOLD));
                meta.lore(List.of(
                        text("成熟的双尾麦，空手右键收获。", GRAY).decoration(ITALIC, false),
                        text("加工材料，可跨品系合堆，不能播种。", AQUA).decoration(ITALIC, false),
                        text("复种请使用双尾麦种子。", GREEN).decoration(ITALIC, false)));
            })) {
                throw new IllegalStateException("无法写入猫尾穗说明。");
            }
            return ear;
        }
    }
}
