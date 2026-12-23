package org.zexnocs.teaneko.mc.feature.breeding.api;

import java.util.Collection;
import java.util.List;

/**
 * 通过 Spring 贡献作物与配对。所有物种收集完毕后统一验证跨模块引用。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public interface ICropFamily {
    /** @return 当前模块拥有的物种，种苗须同时登记为同键的内容物品 */
    Collection<CropSpecies> species();

    /** @return 当前模块新增的无序配对，每对只能声明一次 */
    default Collection<CropCross> crosses() {
        return List.of();
    }
}
