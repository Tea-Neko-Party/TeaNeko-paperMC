package org.zexnocs.teaneko.mc.core.npc.bridge;

/**
 * 同版引导直接为真实玩家提供的交互能力。未安装时，角色只接受双手为空的招呼。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public interface IFoliaNpcGesture {
    /** 仅在玩家实体域确认角色命中后调用，让后续用物重新经过原版事件判定。 */
    void teaneko$beginNpcGesture();
}
