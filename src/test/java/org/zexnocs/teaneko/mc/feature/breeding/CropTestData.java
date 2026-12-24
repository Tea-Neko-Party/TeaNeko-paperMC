package org.zexnocs.teaneko.mc.feature.breeding;

/**
 * 离线测试共用内置育种文案，不读取运行服的配置目录。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.6.0
 */
final class CropTestData {
    static final CropLabels LABELS = new CropLabels("build/test-classes/breeding-defaults");

    private CropTestData() {
    }
}
