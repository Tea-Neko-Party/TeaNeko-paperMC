package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 在无客户端的测试里执行真实按钮动作，逐次限定会话工作范围，不开放生产按钮内部方法。
 *
 * @param player 由测试执行域持有的玩家
 * @param reference 当前连接身份
 * @param session 观察窗口会话
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public record FoliaMenuActionFixture(Player player, FoliaOnlinePlayerRef reference, UUID session) {
    /**
     * @param buttons 当前布局
     * @param slot 点击的格子
     * @param type 点击方式
     * @throws Exception 动作失败或未在限时内结束
     */
    public void click(Map<Integer, FoliaMenuButton> buttons, int slot, ClickType type) throws Exception {
        try (var work = new StageScope()) {
            var click = new FoliaMenuClick(reference, session, slot, type);
            buttons.get(slot).execute(click, player, work).toCompletableFuture().get(1, TimeUnit.SECONDS);
        }
    }
}
