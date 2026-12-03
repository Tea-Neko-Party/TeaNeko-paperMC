package org.zexnocs.teaneko.mc.core.menu.api;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuBuilder;

/**
 * 代码对本地前端模板的定制入口。每次打开和热更新都在玩家 Entity 域调用，
 * 因此这里只构建外观及动作，不执行扣款、发物品等业务副作用。
 * 实现可以持有受管服务，按钮闭包只保存不可变业务信息。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface IFoliaTemplatedMenu {
    /**
     * @param player 正在打开或更新菜单的玩家身份
     * @param menu 包含模板外观的临时构建器，可覆盖图标、标题与按钮动作
     */
    void customize(FoliaOnlinePlayerRef player, FoliaMenuBuilder menu);
}
