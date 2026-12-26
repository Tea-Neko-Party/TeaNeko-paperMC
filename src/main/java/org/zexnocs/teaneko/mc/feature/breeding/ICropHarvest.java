package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.util.Map;

/**
 * 自定义收成只共用纸载体，物品标识、名称、用途和模型分别登记。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
interface ICropHarvest extends IFoliaItemDefinition {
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
