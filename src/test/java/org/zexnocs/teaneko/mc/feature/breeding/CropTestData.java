package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.List;

/**
 * 离线测试共用内置育种文案，不读取运行服的配置目录。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public final class CropTestData {
    static final CropLabels LABELS = new CropLabels("build/test-classes/breeding-defaults");

    private CropTestData() {
    }

    /** @return 按生产作物族声明装配的三种作物及其全部特性规则 */
    public static CropBreeding breeding() {
        return new CropBreeding(List.of(new NekoCrops(LABELS)));
    }
}
