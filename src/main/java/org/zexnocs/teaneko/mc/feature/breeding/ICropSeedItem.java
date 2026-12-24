package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropSpecies;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import static net.kyori.adventure.text.Component.text;

/**
 * 育种种子以纸为载体，由育种田入口校验品系后播种。普通收获物不使用这份品系数据。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.6.0
 */
public interface ICropSeedItem extends IFoliaItemDefinition {
    NamespacedKey STRAIN = new NamespacedKey("teaneko", "crop/strain");

    NamespacedKey DISPLAY = new NamespacedKey("teaneko", "crop/selection_lore");

    /** @return 与当前物种共用的文案和样式 */
    CropLabels labels();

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
        write(stack, species(), species().initial(), labels());
        return stack;
    }

    /**
     * 按登记的物品身份创建种苗。初始品系直接使用注册表的副本，其他品系同时更换外观、说明和数据。
     *
     * @param items 已就绪的物品注册表
     * @param species 作物声明
     * @param strain 当前品系
     * @param amount 种苗数量
     * @param labels 当前育种文案与样式
     * @return 可用于收种、展示或交易的独立物品
     * @throws IllegalArgumentException 品系或数量不符合物种声明
     * @throws IllegalStateException 无法写入物品数据
     */
    static ItemStack create(IFoliaItemRegistry items, CropSpecies species, CropStrain strain, int amount,
                            CropLabels labels) {
        species.validate(strain);
        var stack = items.create(strain.species(), amount);
        if (!species.initial().equals(strain)) {
            write(stack, species, strain, labels);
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
     * @param labels 当前育种文案与样式
     * @return 可以与当前同品系收获合堆的副本
     * @throws IllegalArgumentException 原品系无效
     * @throws IllegalStateException 无法更新物品说明
     */
    static ItemStack refresh(ItemStack stack, NamespacedKey key, CropBreeding breeding, CropLabels labels) {
        var strain = read(stack, key, breeding);
        var result = stack.clone();
        write(result, breeding.species(key), strain, labels);
        return result;
    }

    /** 完整替换品系说明，避免初始数值和真实数值并存。 */
    private static void write(ItemStack stack, CropSpecies species, CropStrain strain, CropLabels labels) {
        var lore = labels.seedLore(species, strain);
        if (!stack.editMeta(meta -> {
            meta.setItemModel(species.model(strain));
            meta.itemName(text(species.seedName(), labels.name));
            meta.lore(lore);
            meta.getPersistentDataContainer().set(DISPLAY, PersistentDataType.BOOLEAN, true);
            meta.getPersistentDataContainer().set(STRAIN, PersistentDataType.BYTE_ARRAY, CropData.seed(strain));
        })) {
            throw new IllegalStateException("无法保存种苗品系：" + strain.species());
        }
    }
}
