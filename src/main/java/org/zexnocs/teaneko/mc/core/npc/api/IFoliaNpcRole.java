package org.zexnocs.teaneko.mc.core.npc.api;

import io.papermc.paper.datacomponent.item.ResolvableProfile;
import org.bukkit.entity.Mannequin;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;

/**
 * 由角色所属业务注册为 Spring 组件。平台负责实例、跟踪、触距与窗口生命周期，
 * 角色只提供原生外观和本次招呼的只读布局。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public interface IFoliaNpcRole {
    /** @return 本次装配使用的稳定声明 */
    FoliaNpcDefinition definition();

    /** @return 无包也能显示的本地玩家档案，不在交互期间请求在线皮肤 */
    default ResolvableProfile profile() {
        return Mannequin.defaultProfile();
    }

    /**
     * 在点击者实体域、确认原体仍可交互后构造页面。按钮只允许展示。
     *
     * @param interaction 实际操作者与本次角色修订
     * @return 面向本连接的简介
     */
    FoliaMenu greet(FoliaNpcInteraction interaction);
}
