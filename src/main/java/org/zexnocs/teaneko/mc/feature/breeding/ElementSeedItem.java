package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 噬元种随身凭证。组件只写一次性携带号与公开读数，阶段和可用量必须回查原成交。
 * 原型不列入可领取目录，不具备普通种袋的合成、种植或供粉身份。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@org.springframework.stereotype.Component
record ElementSeedItem(CropLabels labels) implements IFoliaItemDefinition {
    static final NamespacedKey KEY = new NamespacedKey("teaneko", "element_seed");
    private static final NamespacedKey TAG = new NamespacedKey("teaneko", "crop/element_seed");
    private static final NamespacedKey MODEL = new NamespacedKey("teaneko", "crops/journal/sprout");

    /** {@inheritDoc} */
    @Override
    public NamespacedKey key() {
        return KEY;
    }

    /** @return 未签发、不可播种的单件模板 */
    @Override
    public ItemStack createStack() {
        var item = ItemStack.of(Material.CLOCK);
        if (!item.editMeta(meta -> {
            meta.setMaxStackSize(1);
            meta.setItemModel(MODEL);
            meta.itemName(text(labels.field("initial.item"), labels.name));
        })) {
            throw new IllegalStateException("无法写入噬元种外观。");
        }
        return item;
    }

    /** 只允许完整的单件噬元种继续查询正式回执。 */
    static @Nullable UUID id(IFoliaItemRegistry items, @Nullable ItemStack stack) {
        return CropSampleItem.certificateId(items, stack, KEY, TAG);
    }

    /** 凭证沿用实收种粒的公开属性，仓储精度不受展示格式影响。 */
    static ItemStack create(IFoliaItemRegistry items, CropLabels labels, CropBreeding breeding, UUID ticket,
                            ElementPlant plant) {
        var item = CropSampleItem.certificate(items, KEY, TAG, ticket);
        var origin = plant.origin();
        var species = breeding.species(origin.seed().species());
        var lines = new ArrayList<Component>();
        lines.add(text(labels.field("initial.lineage", Map.of("strain", species.name())), labels.name));
        var readings = new ElementReadings(labels);
        lines.add(readings.rank(origin));
        lines.add(text(labels.field("initial.progress", Map.of("count", plant.completed())), labels.body));
        var total = plant.stock().occupied();
        lines.add(text(labels.field("initial.stock", Map.of("stored", total.stripTrailingZeros().toPlainString(),
                "capacity", origin.capacity())), labels.body));
        for (int i = 0; i < plant.stored().size(); i++) {
            lines.add(text(labels.field("initial.amount", Map.of("element", labels.field("initial.element" + i),
                    "value", plant.stored().get(i).stripTrailingZeros().toPlainString())), labels.body));
        }
        readings.append(lines, plant.stock(), true);
        lines.add(text(labels.field("initial.tolerance", Map.of(
                "heat", origin.heat().stripTrailingZeros().toPlainString(),
                "wet", origin.wet().stripTrailingZeros().toPlainString())), labels.body));
        lines.add(text(labels.field("initial.pairing", Map.of(
                "heat", origin.heatPair().stripTrailingZeros().toPlainString(),
                "wet", origin.wetPair().stripTrailingZeros().toPlainString())), labels.body));
        lines.add(text(labels.field("initial.plant"), labels.action));
        lines.add(text(labels.field("initial.carry"), labels.body));
        lines.addAll(labels.seedLore(species, origin.seed()));
        if (!item.editMeta(meta -> meta.lore(lines.stream().map(line -> line.decoration(ITALIC, false)).toList()))) {
            throw new IllegalStateException("无法写入噬元种的随身读数。");
        }
        return item;
    }
}
