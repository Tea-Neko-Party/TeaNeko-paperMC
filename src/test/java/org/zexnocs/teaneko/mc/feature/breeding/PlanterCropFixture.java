package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.NamespacedKey;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * 供栽培盆和田间共用正式登记的种袋、基肥、主产物和文案。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class PlanterCropFixture {
    public static final CropLabels LABELS = CropTestData.LABELS;
    public static final List<IFoliaItemDefinition> ITEMS = new NekoCrops(LABELS).items();
    public static final Map<NamespacedKey, IFoliaItemDefinition> HARVESTS = ITEMS.stream()
            .filter(ICropHarvest.class::isInstance)
            .collect(Collectors.toUnmodifiableMap(IFoliaItemDefinition::key, Function.identity()));

    private PlanterCropFixture() {
    }
}
