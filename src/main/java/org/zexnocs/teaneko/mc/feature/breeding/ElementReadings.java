package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;

/**
 * 物品和田间报价共用同一组实存读数。只列真实持有的原项，不把折色后的散量当作可花库存。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record ElementReadings(CropLabels labels) {
    /** 以下标对应六项基础元素，田间吸收、选亲和移景共用相同的来源图。 */
    static final List<Material> SOURCES = List.of(Material.OAK_LEAVES, Material.WATER_BUCKET,
            Material.MAGMA_BLOCK, Material.MOSS_BLOCK, Material.STONE_BRICKS, Material.AMETHYST_BLOCK);

    String item(String id) {
        int index = ElementStock.BASE.indexOf(id);
        return labels.field(index < 0 ? "legacy.compound." + id : "initial.element" + index);
    }

    Component rank(ElementOrigin origin) {
        return text(labels.field("legacy.rank", Map.of("generation", origin.generation(), "tier", origin.tier())),
                labels.body);
    }

    /** 显示全部实存或只补原六项之外的复合。 */
    void append(List<Component> lines, ElementStock stock, boolean compoundsOnly) {
        amounts(stock, compoundsOnly).forEach(line -> lines.add(text(line, labels.body)));
    }

    /** 预览与确认共用按实存排序的正数项，复合按原项显示。 */
    List<String> amounts(ElementStock stock, boolean compoundsOnly) {
        var lines = new ArrayList<String>();
        for (String id : ElementStock.ITEMS) {
            if (compoundsOnly && !stock.compounds().containsKey(id)) {
                continue;
            }
            var amount = stock.amount(id);
            if (amount.signum() > 0) {
                lines.add(labels.field("initial.amount", Map.of("element", item(id),
                        "value", amount.stripTrailingZeros().toPlainString())));
            }
        }
        return lines;
    }

    Component available(ElementStock stock, String id) {
        return text(labels.field("legacy.stock", Map.of("stock", stock.amount(id).stripTrailingZeros().toPlainString(),
                "keep", stock.reserves().getOrDefault(id, 0),
                "free", stock.available(id).stripTrailingZeros().toPlainString())), labels.body);
    }
}
