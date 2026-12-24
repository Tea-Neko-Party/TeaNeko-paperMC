package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;

import java.util.List;

/**
 * 供栽培盆使用与田间相同的测试种子、基肥、猫尾穗和文案。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class PlanterCropFixture {
    public static final CropLabels LABELS = CropTestData.LABELS;
    public static final List<IFoliaItemDefinition> ITEMS = new NekoCrops(LABELS).items();

    private PlanterCropFixture() {
    }
}
