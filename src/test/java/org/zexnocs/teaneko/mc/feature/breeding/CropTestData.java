package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.util.List;

/**
 * 离线测试共用内置育种文案和旧档样本，不读取运行服的配置目录。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.6.0
 * @version MC-1.14.0
 */
public final class CropTestData {
    /** 旧版自然出苗的双尾麦。出生基准与现株分别折算为潜力 0 和 1，不能据此认定突破。 */
    static final String LEGACY_CHILD =
            "AQEAAAAAAAAAAP//////////AQAAAAAAAAAAAAAAAAAAAAMAAAAAAAKnsAAQdGVhbmVrbzpjYXRfdGFpbAYEBQAL"
                    + "R2cgWXkgUnIgVHQAAAABAAZzcHJpbmcGAAAAAAAAAb1QABp0ZWFuZWtvOmRhbmRlbGlvbl9zZWVkbGluZwYEBgAL"
                    + "Z2cgWVkgcnIgVFQAAAABAAVmbHVmZgYBAAAAAAAB7DAAFnRlYW5la286d2hlYXRfc2VlZGxpbmcEBgQAC0dHIHl5"
                    + "IFJSIHR0AAAAAQAHdGlsbGVycwRAFAAAAAAAAEAUAAAAAAAAQBQAAAAAAAAAEHRlYW5la286Y2F0X3RhaWwFBQUA"
                    + "C0dnIFl5IFJyIFR0AAAAAQAGc3ByaW5nBQ==";

    static final CropLabels LABELS = new CropLabels("build/test-classes/breeding-defaults");

    private CropTestData() {
    }

    /** @return 按生产作物族声明装配的起步作物及其全部特性规则 */
    public static CropBreeding breeding() {
        return new CropBreeding(List.of(new NekoCrops(LABELS)));
    }
}
