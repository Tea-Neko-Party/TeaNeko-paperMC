package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;

/**
 * 从栽培盆面板进入当前收集规则，物流侧独立核实可见性和确认操作。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IShipment {
    /**
     * 在操作者实体域构造出货摘要和改选入口。
     *
     * @param planter 已授权的栽培盆
     * @param player 观测连接
     * @param textured 是否已加载对应资源包
     * @param back 复核入口后以同一连接重新打开原盆，不保留玩家活对象
     * @return 只向该玩家展示的出货按钮
     */
    FoliaMenuButton button(MachineRef planter, FoliaOnlinePlayerRef player, boolean textured, Runnable back);

    /**
     * @param planter 当前观察的盆
     * @param changed 箱桶变化或未提交的物流状态改变时调用，由菜单合并重画
     * @return 换页或关窗时释放的订阅
     */
    AutoCloseable watch(MachineRef planter, Runnable changed);
}
