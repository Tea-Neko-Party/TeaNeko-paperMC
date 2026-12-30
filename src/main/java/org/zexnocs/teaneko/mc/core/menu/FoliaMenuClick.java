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
 * @param click 原始左键或右键，显式开启的上栏按钮还可收到 Shift 左键或 Shift 右键
 * @param clickId 受理一次点击时分配的标识，同一次动作重提时沿用
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
public record FoliaMenuClick(FoliaOnlinePlayerRef player, UUID sessionId, int slot, ClickType click, UUID clickId) {
    /** 同一会话连续点击同一槽位也属于独立动作。 */
    public FoliaMenuClick(FoliaOnlinePlayerRef player, UUID sessionId, int slot, ClickType click) {
        this(player, sessionId, slot, click, UUID.randomUUID());
    }
}
