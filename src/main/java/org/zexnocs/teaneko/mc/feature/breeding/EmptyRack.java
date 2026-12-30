package org.zexnocs.teaneko.mc.feature.breeding;

import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

/**
 * 绑定一次空架的上下实物和载入代次。预览只读，不延长或重置授粉时间。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
record EmptyRack(FoliaBlockPosition soil, FoliaBlockInstance field, FoliaBlockInstance rack,
                 long emptySince, long epoch) {
}
