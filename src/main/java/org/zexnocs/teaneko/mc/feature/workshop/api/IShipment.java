package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;

/**
 * 从栽培盆或加工机面板进入本机物流。盆产改选、加工收集和相邻补料各自复核，互不继承。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
public interface IShipment {
    /**
     * 在操作者实体域构造物流摘要与管理入口。
     *
     * @param source 已授权的栽培盆、碾磨机或提取机
     * @param player 观测连接
     * @param textured 是否已加载对应资源包
     * @param back 复核入口后以同一连接重新打开原机，不保留玩家活对象
     * @return 只向该玩家展示的出货按钮
     */
    FoliaMenuButton button(MachineRef source, FoliaOnlinePlayerRef player, boolean textured, Runnable back);

    /**
     * @param source 当前观察的生产设备
     * @param changed 线路、交付或收货目标变化时调用，由菜单合并重画
     * @return 换页或关窗时释放的订阅
     */
    AutoCloseable watch(MachineRef source, Runnable changed);
}
