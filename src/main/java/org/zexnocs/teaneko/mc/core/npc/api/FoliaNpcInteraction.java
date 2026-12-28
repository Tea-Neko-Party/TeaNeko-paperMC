package org.zexnocs.teaneko.mc.core.npc.api;

import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;

/**
 * 通过命中复核后交给角色的动作上下文。执行者是实际点击者，不能用档案主人代替。
 *
 * @param actor 当前连接
 * @param npc 含实例和修订的已确认档案
 * @param action 已授权的动作键
 * @param messages 本次声明对应的语言快照
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcInteraction(FoliaOnlinePlayerRef actor, FoliaNpcRecord npc, String action,
                                  FoliaMessages messages) {
}
