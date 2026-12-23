package org.zexnocs.teaneko.mc.core.command.interfaces;

import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;

import java.util.concurrent.CompletionStage;

/**
 * Bukkit 回调只读取当前绑定的接收状态并分发指令，不负责注册或关闭指令。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandDispatcher {
    /** @return 绑定仍可接收指令和补全时为真 */
    boolean isActive();

    /**
     * @param context 当前发送者的安全上下文
     * @return 本次指令执行完成阶段，所属绑定失效时以失败或取消结束
     */
    CompletionStage<Void> dispatch(FoliaCommandContext context);
}
