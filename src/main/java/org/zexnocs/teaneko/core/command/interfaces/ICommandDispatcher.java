package org.zexnocs.teaneko.core.command.interfaces;

import org.zexnocs.teaneko.core.command.api.CommandData;

import java.util.concurrent.CompletionStage;

/**
 * 对已解析的指令进行条件校验与分发，完成阶段覆盖实际执行或错误反馈。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface ICommandDispatcher {
    /**
     * 调度指令。
     *
     * @param data                  指令数据
     * @param errorHandler          错误处理器
     * @param helpSubCommandHandler 帮助子指令处理器
     * @return 本次指令处理完成的阶段
     */
    CompletionStage<Void> dispatch(CommandData<?> data,
                                   ICommandErrorHandler errorHandler,
                                   IHelpSubCommandHandler helpSubCommandHandler);
}
