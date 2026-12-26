package org.zexnocs.teaneko.mc.core.command;

import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandErrorHandler;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;

import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * 将 Core 指令分发错误转换成 Folia 安全消息。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 * @see ICommandErrorHandler
 */
public final class FoliaCommandErrorHandler implements ICommandErrorHandler {
    private final FoliaCommandContext context;

    /**
     * 创建绑定到一次指令调用的错误处理器。
     *
     * @param context Folia 指令上下文
     */
    public FoliaCommandErrorHandler(FoliaCommandContext context) {
        this.context = context;
    }

    /**
     * 提示指令已经关闭。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleCommandClosed(CommandData<?> commandData) {
        return context.reply("command.closed");
    }

    /**
     * 提示未找到可执行的方法。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleMethodNotFound(CommandData<?> commandData) {
        return context.reply("command.unknown", Map.of("usage", context.display().usage(context.label())));
    }

    /**
     * 提示参数不符合方法签名。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleArgsError(CommandData<?> commandData) {
        return context.reply("command.arguments", Map.of("usage", context.display().usage(context.label())));
    }

    /**
     * 提示发送者没有权限。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleNoPermission(CommandData<?> commandData) {
        return context.reply("command.denied");
    }

    /**
     * 提示当前 Minecraft 作用域不允许执行指令。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleNotInScope(CommandData<?> commandData) {
        return context.reply("command.scope");
    }
}
