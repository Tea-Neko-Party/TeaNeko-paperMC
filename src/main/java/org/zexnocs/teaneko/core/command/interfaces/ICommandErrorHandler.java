package org.zexnocs.teaneko.core.command.interfaces;

import org.zexnocs.teaneko.core.command.api.CommandData;

import java.util.concurrent.CompletionStage;

/**
 * 指令分发期间的错误反馈。返回的完成阶段决定调用方何时收到最终结果。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ICommandErrorHandler {
    /**
     * 处理指令关闭的情况。
     * @param commandData 指令数据
     */
    CompletionStage<Void> handleCommandClosed(CommandData<?> commandData);

    /**
     * 处理没找到方法的情况。
     * @param commandData 指令数据
     */
    CompletionStage<Void> handleMethodNotFound(CommandData<?> commandData);

    /**
     * 处理参数错误的情况
     * @param commandData 指令数据
     */
    CompletionStage<Void> handleArgsError(CommandData<?> commandData);

    /**
     * 处理没有权限的情况。
     * @param commandData 指令数据
     */
    CompletionStage<Void> handleNoPermission(CommandData<?> commandData);

    /**
     * 处理不在作用域内的情况。
     * @param commandData 指令数据
     */
    CompletionStage<Void> handleNotInScope(CommandData<?> commandData);
}
