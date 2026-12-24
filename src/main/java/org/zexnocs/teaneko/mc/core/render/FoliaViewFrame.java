package org.zexnocs.teaneko.mc.core.render;

import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

/**
 * 由所属区域分配修订号的只读单格快照。一次性效果不进入可重放数据。
 *
 * @param position 实物位置
 * @param revision 本次渲染会话内单调递增的修订号
 * @param view 当前可见状态
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
record FoliaViewFrame(FoliaBlockPosition position, long revision, FoliaBlockView view) {
}
