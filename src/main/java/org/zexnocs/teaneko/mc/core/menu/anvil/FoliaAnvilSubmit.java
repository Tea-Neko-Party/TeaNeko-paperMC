package org.zexnocs.teaneko.mc.core.menu.anvil;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.UUID;

/**
 * 铁砧确认产生的不可变结果，可通过完成阶段继续组合异步业务。
 *
 * @param player 确认者身份
 * @param sessionId 本次输入会话标识
 * @param text 确认时捕获的原始文本，业务校验由调用方负责
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaAnvilSubmit(FoliaOnlinePlayerRef player, UUID sessionId, String text) {
}
