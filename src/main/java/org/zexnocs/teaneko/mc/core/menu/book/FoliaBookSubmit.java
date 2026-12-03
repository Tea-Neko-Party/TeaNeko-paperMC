package org.zexnocs.teaneko.mc.core.menu.book;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.UUID;

/**
 * 一次书本确认产生的不可变结果。
 *
 * @param player 确认者身份
 * @param sessionId 已消费的会话标识
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaBookSubmit(FoliaOnlinePlayerRef player, UUID sessionId) {
}
