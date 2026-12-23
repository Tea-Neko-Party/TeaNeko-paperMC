package org.zexnocs.teaneko.mc.feature.mainmenu.api;

import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;

import java.util.concurrent.CompletionStage;

/**
 * 为需要选择目标、确认等交互的入口提供自定义动作。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
@FunctionalInterface
public interface IFoliaMainMenuAction {
    /**
     * 在已校验会话和入口权限的玩家实体域执行。后续工作使用点击身份快照，
     * 子菜单通过菜单服务复核对应权限和会话。
     *
     * @param click 所属主菜单的点击与会话
     * @return 本次交互完成的阶段
     */
    CompletionStage<Void> open(FoliaMenuClick click);
}
