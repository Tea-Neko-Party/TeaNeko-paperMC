package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.io.IOException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 入盆物种与主产物的对应关系。分仓规则和确认票据持久化枚举名，已有名称不能随物品显示名更改。
 * 归类只认登记身份或无身份的原版材料，实际入仓和补货另按完整组件比较。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
public enum PlanterProduct {
    EAR("cat_tail", "cat_tail_ear"),
    WHEAT("wheat_seedling", Material.WHEAT),
    DANDELION("dandelion_seedling", Material.DANDELION),
    BEETROOT("beetroot_seedling", Material.BEETROOT),
    PUMPKIN("pumpkin_seedling", Material.PUMPKIN),
    MELON_SLICE("melon_seedling", Material.MELON_SLICE),
    CARROT("carrot_seedling", Material.CARROT),
    POTATO("potato_seedling", Material.POTATO),
    NIGHT_DEW("night_moss", "night_dew"),
    FIRE_EAR("fire_wheat", "fire_ear"),
    BONE_TUFT("bone_daisy", "bone_tuft"),
    GEL_BEAD("gel_flower", "gel_bead"),
    CHORUS_SEEDLING,
    GOLDEN_DANDELION_SEEDLING,
    KELP_SEEDLING,
    NETHER_WART_SEEDLING,
    SUGAR_CANE_SEEDLING,
    MUSHROOM_SEEDLING,
    GLOWSTONE_SPROUT,
    WITHER_ROSE_SEEDLING,
    LILY_SEEDLING,
    SUNFLOWER_SEEDLING,
    CANDLECAP,
    BRINE_REED,
    MIRROR_SUNFLOWER,
    DUSK_LILY,
    FOLDSTAR_POD,
    FLOAT_WHEAT,
    SPIDER_ORCHID,
    WOOD_GRASS,
    BAMBOO_GRASS,
    OAK_SAPLING,
    BIRCH_SAPLING,
    CHERRY_SAPLING,
    WILLOW_SAPLING;

    static final Map<NamespacedKey, PlanterProduct> SEEDS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(product -> product.seed, Function.identity()));
    private static final Map<NamespacedKey, PlanterProduct> PRODUCTS = Arrays.stream(values())
            .collect(Collectors.toUnmodifiableMap(product -> product.key, Function.identity()));
    private final NamespacedKey seed;
    private final NamespacedKey key;
    private final @Nullable Material vanilla;

    /** 标准作物按物种短名准入。主产物身份只取包内静态绑定，不随杂交数值热载改变。 */
    PlanterProduct() {
        seed = new NamespacedKey("teaneko", name().toLowerCase(Locale.ROOT));
        var row = HybridFile.bundled().species().get(seed);
        var product = row == null ? null : row.binding().product();
        if (product == null) {
            throw new IllegalArgumentException("栽培盆准入物种缺少标准主产物绑定：" + seed);
        }
        key = product.id();
        vanilla = product.kind().equals("vanilla") ? Material.valueOf(key.getKey().toUpperCase(Locale.ROOT)) : null;
    }

    PlanterProduct(String seed, String product) {
        this.seed = new NamespacedKey("teaneko", seed);
        key = new NamespacedKey("teaneko", product);
        vanilla = null;
    }

    PlanterProduct(String seed, Material material) {
        this.seed = new NamespacedKey("teaneko", seed);
        key = material.getKey();
        vanilla = material;
    }

    /**
     * @param items 当前物品注册表
     * @return 在物品所属域构造的分仓选项，不用于替换盆内封存的产品
     */
    public ItemStack create(IFoliaItemRegistry items) {
        return vanilla == null ? items.create(key, 1) : ItemStack.of(vanilla);
    }

    /**
     * Folia 26.3 构建 31 的物品解码器与 StackSample 均以 IllegalStateException 拒绝无效物品。
     * 读取压缩 NBT 失败时另有 RuntimeException 直接包装 IOException 的情况。
     * 仅在还原单件样品时转换，注册表未就绪及其他运行故障仍须中止恢复。
     *
     * @param sample 单件物品的持久样品
     * @return 还原的单件物品
     * @throws IllegalArgumentException 样品失效、堆叠上限变化或压缩数据损坏
     */
    static ItemStack restore(StackSample sample) {
        try {
            return sample.item(1);
        } catch (IllegalStateException invalid) {
            throw new IllegalArgumentException("栽培盆物品样品已失效。", invalid);
        } catch (RuntimeException failure) {
            if (failure.getClass() == RuntimeException.class && failure.getCause() instanceof IOException) {
                throw new IllegalArgumentException("栽培盆物品样品的压缩数据损坏。", failure);
            }
            throw failure;
        }
    }

    /**
     * @param items 当前物品注册表
     * @param sample 实存单件或已锁定的产物样品
     * @return 报价对应的产品类别
     * @throws IllegalArgumentException 样品不属于开放的盆产品
     */
    public static PlanterProduct identify(IFoliaItemRegistry items, StackSample sample) {
        return identify(items, restore(sample));
    }

    /** 入盆校验借用已还原的物品，避免为比较组件反复解码同一件样品。 */
    static PlanterProduct identify(IFoliaItemRegistry items, ItemStack stack) {
        var custom = items.keyOf(stack);
        var product = PRODUCTS.get(custom.orElseGet(() -> stack.getType().getKey()));
        if (product == null || custom.isPresent() != (product.vanilla == null)
                || stack.getPersistentDataContainer().has(ICropSeedItem.STRAIN)) {
            throw new IllegalArgumentException("栽培盆含有未开放的产品，已停止交付。");
        }
        return product;
    }
}
