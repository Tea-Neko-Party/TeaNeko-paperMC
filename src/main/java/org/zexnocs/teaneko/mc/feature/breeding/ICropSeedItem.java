package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.ArrayList;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 育种种子以纸为载体，由育种田入口校验品系后播种。普通收获物不使用这份品系数据。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
public interface ICropSeedItem extends IFoliaItemDefinition {
    NamespacedKey STRAIN = new NamespacedKey("teaneko", "crop/strain");

    NamespacedKey DISPLAY = new NamespacedKey("teaneko", "crop/selection_lore");

    /** @return 此种子声明的物种 */
    CropSpecies species();

    /** {@inheritDoc} */
    @Override
    default NamespacedKey key() {
        return species().initial().species();
    }

    /** @return 图鉴和管理员预览使用的初始品系样品 */
    @Override
    default ItemStack createStack() {
        var stack = ItemStack.of(Material.PAPER);
        write(stack, species(), species().initial());
        return stack;
    }

    /**
     * 按登记的物品身份创建种苗。初始品系直接使用注册表的副本，其他品系同时更换外观、说明和数据。
     *
     * @param items 已就绪的物品注册表
     * @param species 作物声明
     * @param strain 当前品系
     * @param amount 种苗数量
     * @return 可用于收种、展示或交易的独立物品
     * @throws IllegalArgumentException 品系或数量不符合物种声明
     * @throws IllegalStateException 无法写入物品数据
     */
    static ItemStack create(IFoliaItemRegistry items, CropSpecies species, CropStrain strain, int amount) {
        species.validate(strain);
        var stack = items.create(strain.species(), amount);
        if (!species.initial().equals(strain)) {
            write(stack, species, strain);
        }
        return stack;
    }

    /**
     * 播种和旧种子更新共用同一套身份校验，不能把缺失或损坏的品系降级成起始品系。
     *
     * @param stack 已核对平台身份的种子
     * @param key 物品注册表确认的物种标识
     * @param breeding 已注册的物种及特性
     * @return 保存的完整品系
     * @throws IllegalArgumentException 品系缺失、损坏或与物种不符
     */
    static CropStrain read(ItemStack stack, NamespacedKey key, CropBreeding breeding) {
        var bytes = stack.getPersistentDataContainer().get(STRAIN, PersistentDataType.BYTE_ARRAY);
        if (bytes == null) {
            throw new IllegalArgumentException("种子缺少品系数据。");
        }
        return CropData.seed(bytes, key, breeding);
    }

    /**
     * 以旧物品的副本为基础更新显示，保留数量、原始基因、玩家自定义名和其他附加数据。
     *
     * @param stack 已确定需要更新说明的旧种子
     * @param key 物品注册表确认的物种标识
     * @param breeding 已注册的物种及特性
     * @return 可以与当前同品系收获合堆的副本
     * @throws IllegalArgumentException 原品系无效
     * @throws IllegalStateException 无法更新物品说明
     */
    static ItemStack refresh(ItemStack stack, NamespacedKey key, CropBreeding breeding) {
        var strain = read(stack, key, breeding);
        var result = stack.clone();
        write(result, breeding.species(key), strain);
        return result;
    }

    /** 完整替换品系说明，避免初始数值和真实数值并存。 */
    private static void write(ItemStack stack, CropSpecies species, CropStrain strain) {
        var lore = new ArrayList<Component>();
        lore.add(text(species.name() + " · " + species.tier() + " 阶 · " + species.appearance(strain), GREEN));
        lore.add(text(CropText.potential(strain), GOLD));
        lore.add(text("生长 " + strain.growth() + "   产量 " + strain.yield() + "   抗性 " + strain.resistance(), AQUA));
        lore.add(text("基础 " + strain.baseSeconds() + " 秒 · " + CropText.duration(strain.growthMillis())
                + "成熟", LIGHT_PURPLE));
        lore.add(text(CropText.risk(strain), strain.weedChance() == 0 ? GREEN : RED));
        strain.traits().forEach((key, value) -> lore.add(text(CropText.trait(species, key, value), YELLOW)));
        for (var attribute : strain.attributes()) {
            lore.add(text(attribute.describe(strain.components()), LIGHT_PURPLE));
        }
        var product = species.product();
        lore.add(text("收 1 " + product.unit() + product.name() + "，" + CropText.percent(strain.extraYield())
                + " 多收一份。", AQUA));
        lore.add(text("结籽两次，每次 " + CropText.percent(strain.seedChance())
                + " · " + CropText.seeds(strain), YELLOW));
        species.hints().forEach(hint -> lore.add(text(hint, GRAY)));
        if (!stack.editMeta(meta -> {
            meta.setItemModel(species.model(strain));
            meta.itemName(text(species.seedName(), GOLD));
            meta.lore(lore.stream().map(line -> line.decoration(ITALIC, false)).toList());
            meta.getPersistentDataContainer().set(DISPLAY, PersistentDataType.BOOLEAN, true);
            meta.getPersistentDataContainer().set(STRAIN, PersistentDataType.BYTE_ARRAY, CropData.seed(strain));
        })) {
            throw new IllegalStateException("无法保存种苗品系：" + strain.species());
        }
    }
}
