package org.zexnocs.teaneko.mc.core.block.api;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

/**
 * 将主手右键的玩家身份和蹲伏状态传给方块扩展。
 *
 * @param player 玩家安全引用
 * @param sneaking 触发时是否蹲伏
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaBlockInteraction(FoliaOnlinePlayerRef player, boolean sneaking) {
}
