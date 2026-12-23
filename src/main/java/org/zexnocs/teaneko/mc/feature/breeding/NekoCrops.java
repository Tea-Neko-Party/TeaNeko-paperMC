package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropCross;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.api.ICropFamily;

import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;

/**
 * 声明猫猫科技首批作物、配对和硝磷基肥配方。只有原版种子与花能直接转为基础品系。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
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
    static final String SINGLE_MODEL = "teaneko:crops/rack_single";
    static final String DOUBLE_MODEL = "teaneko:crops/rack_double";
    static final NamespacedKey CAT_TAIL = new NamespacedKey("teaneko", "cat_tail");
    static final NamespacedKey CAT_TAIL_EAR = new NamespacedKey("teaneko", "cat_tail_ear");
    static final String TAIL_MODEL = "teaneko:crops/cat_tail";
    private static final String PACKET = "teaneko:crops/seed_packet";
    private static final String CROSS = "teaneko:crops/cross";
    private static final String HEART_MODEL = "teaneko:crops/cat_tail_curled";
    private static final String WHEAT_MODEL = "teaneko:crops/wheat_seedling";
    private static final String LEAF_MODEL = "teaneko:crops/wheat_curled";
    private static final String FLOWER_MODEL = "teaneko:crops/dandelion_seedling";
    private static final String TUFT_MODEL = "teaneko:crops/dandelion_tuft";

    private static final CropSpecies WHEAT = new CropSpecies(
            new CropStrain(new NamespacedKey("teaneko", "wheat_seedling"), 4, 6, 4, Map.of("tillers", 4),
                    CropGenes.parse("GG yy RR tt")),
            "小麦", "育种小麦种子", Material.WHEAT_SEEDS,
            new CropSpecies.Product("小麦", "份", (items, count) -> ItemStack.of(Material.WHEAT, count)),
            new CropSpecies.Form("展叶", "卷叶", "tillers", count -> 2,
                    parse(WHEAT_MODEL, "展叶小麦"), parse(LEAF_MODEL, "卷叶小麦")),
            Map.of("tillers", new CropSpecies.Trait("分蘖", value -> "保底收种 " + (2 + value / 4) + " 粒")),
            strain -> 0, strain -> 2 + strain.traits().get("tillers") / 4,
            List.of("普通小麦种子也能播在空着的育种田里。", "收获的小麦可制作面包或喂养牲畜。"));
    private static final CropSpecies DANDELION = new CropSpecies(
            new CropStrain(new NamespacedKey("teaneko", "dandelion_seedling"), 6, 4, 6, Map.of("fluff", 6),
                    CropGenes.parse("gg YY rr TT")),
            "蒲公英", "蒲公英种子", Material.DANDELION,
            new CropSpecies.Product("蒲公英", "朵", (items, count) -> ItemStack.of(Material.DANDELION, count)),
            new CropSpecies.Form("散绒", "抱绒", "fluff", count -> count == 2 ? 2 : -2,
                    parse(FLOWER_MODEL, "散绒蒲公英"), parse(TUFT_MODEL, "抱绒蒲公英")),
            Map.of("fluff", new CropSpecies.Trait("绒长", value -> "开花后出苗提前 " + value * 2 + " 秒，取最长")),
            strain -> strain.traits().get("fluff") * 2, strain -> 2,
            List.of("收获的蒲公英能制黄色染料，整朵播种得到初始品系。",
                    "想保留本株性状，请用蒲公英种子复种。"));
    private static final CropSpecies TWIN = new CropSpecies(
            new CropStrain(CAT_TAIL, 5, 5, 5, Map.of("spring", 5), CropGenes.parse("Gg Yy Rr Tt")),
            "双尾麦", "双尾麦种子", null,
            new CropSpecies.Product("猫尾穗", "支", (items, count) -> items.create(CAT_TAIL_EAR, count)),
            new CropSpecies.Form("直尾", "卷尾", "spring", count -> 2,
                    parse(TAIL_MODEL, "直尾双尾麦"), parse(HEART_MODEL, "卷尾双尾麦")),
            Map.of("spring", new CropSpecies.Trait("回弹", value -> "回交时按 " + value + " 点计算")),
            strain -> 0, strain -> 2, List.of(
            "在空育种田的八邻格里种小麦和蒲公英。",
            "成熟的双尾麦，空手右键收获。",
            "种回育种田可保留原品系，两粒分种可选育卷尾。"));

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
                (wheat, flower) -> 1.0, Map.of("spring", new CropCross.Sources("tillers", "fluff"))));
    }

    /** {@inheritDoc} */
    @Override
    public List<IFoliaItemDefinition> items() {
        return List.of(new Fertilizer(FERTILIZER), new Rack(RACK), new Wheat(WHEAT),
                new Dandelion(DANDELION), new CatTail(TWIN), new CatTailEar(CAT_TAIL_EAR));
    }

    /** {@inheritDoc} */
    @Override
    public List<FoliaStationRecipe> recipes(IFoliaItemRegistry items) {
        return List.of(FoliaStationRecipe.shapeless(FERTILIZER, items.create(FERTILIZER, 3),
                FoliaIngredientMatchers.material(Material.GUNPOWDER),
                FoliaIngredientMatchers.material(Material.BONE_MEAL)));
    }

    /**
     * 每份基肥开辟一格育种田。土面作为展示变体随包校验，不注册可领取的耕地物品。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.2.0
     * @version MC-1.2.0
     */
    @FoliaItemModel(value = "teaneko:crops/nitrophosphate", variants = FIELD_MODEL, category = CATEGORY)
    private record Fertilizer(NamespacedKey key) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            var fertilizer = ItemStack.of(Material.SUGAR);
            if (!fertilizer.editMeta(meta -> {
                meta.itemName(text("硝磷基肥", GOLD));
                meta.lore(List.of(
                        text("右键普通耕地，消耗 1 份转化为育种田。", GRAY).decoration(ITALIC, false),
                        text("三格田里种一株小麦、一朵蒲公英，留一格等双尾麦。", GREEN).decoration(ITALIC, false)));
            })) {
                throw new IllegalStateException("无法写入硝磷基肥说明。");
            }
            return fertilizer;
        }
    }

    /**
     * 保留原物品身份和两种模型资源。新架只作支撑，暂不提供配方。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.2.0
     */
    @FoliaItemModel(value = "teaneko:crops/rack", variants = {SINGLE_MODEL, DOUBLE_MODEL}, category = CATEGORY)
    private record Rack(NamespacedKey key) implements IFoliaItemDefinition {
        /** {@inheritDoc} */
        @Override
        public ItemStack createStack() {
            var rack = ItemStack.of(Material.OAK_FENCE_GATE);
            if (!rack.editMeta(meta -> {
                meta.itemName(text("作物架", GOLD));
                meta.lore(List.of(
                        text("搭在空育种田上，为高级作物预留支撑。", GRAY).decoration(ITALIC, false),
                        text("空架不接粉，拆掉后恢复空田。", GREEN).decoration(ITALIC, false),
                        text("当前三种作物直接种在育种田里。", YELLOW).decoration(ITALIC, false)));
            })) {
                throw new IllegalStateException("无法写入作物架说明。");
            }
            return rack;
        }
    }

    /**
     * 小麦种子与田间成排麦苗的模型声明。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.3.1
     */
    @FoliaItemModel(value = LEAF_MODEL, variants = WHEAT_MODEL, category = CATEGORY, iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = "teaneko:crops/rows")
    private record Wheat(CropSpecies species) implements ICropSeedItem {
    }

    /**
     * 蒲公英种子与田间花株的模型声明。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.3.1
     */
    @FoliaItemModel(value = FLOWER_MODEL, variants = TUFT_MODEL, category = CATEGORY, iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS)
    private record Dandelion(CropSpecies species) implements ICropSeedItem {
    }

    /**
     * 双尾麦种子沿用旧版猫尾穗的物品标识，已有种子仍可按原品系播种。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.3.1
     */
    @FoliaItemModel(value = TAIL_MODEL, variants = HEART_MODEL, category = CATEGORY, iconTemplate = PACKET,
            stages = CropPlant.STAGES, stageTemplate = CROSS)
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
