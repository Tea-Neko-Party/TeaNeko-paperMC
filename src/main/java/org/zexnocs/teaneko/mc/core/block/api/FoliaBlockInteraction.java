package org.zexnocs.teaneko.mc.core.block.api;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

/**
 * 将主手右键的玩家身份和蹲伏状态传给方块扩展。
 *
 * @param player 玩家安全引用
 * @param sneaking 触发时是否蹲伏
 * @param itemAllowed 其他监听器是否允许使用手中物品
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public record FoliaBlockInteraction(FoliaOnlinePlayerRef player, boolean sneaking, boolean itemAllowed) {
    /** 保留已完成授权的程序化交互入口。 */
    public FoliaBlockInteraction(FoliaOnlinePlayerRef player, boolean sneaking) {
        this(player, sneaking, true);
    }
}
