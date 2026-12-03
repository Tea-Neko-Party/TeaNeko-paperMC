package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.event.inventory.ClickType;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.UUID;

/**
 * 传给菜单动作的不可变点击信息，可以进入异步业务链。
 *
 * @param player 发起操作的玩家身份
 * @param sessionId 本次打开产生的会话标识
 * @param slot 菜单内的按钮槽位
 * @param click 左键或右键
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaMenuClick(FoliaOnlinePlayerRef player, UUID sessionId, int slot, ClickType click) {
}
