package org.zexnocs.teaneko.mc.core.command;

import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandErrorHandler;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;

import java.util.concurrent.CompletionStage;

/**
 * 将 Core 指令分发错误转换成 Folia 安全消息。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since MC-1.0.0
 * @version MC-1.0.0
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
        return context.actor().sendMessage("该指令当前已关闭。");
    }

    /**
     * 提示未找到可执行的方法。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleMethodNotFound(CommandData<?> commandData) {
        return context.actor().sendMessage("未找到对应的指令用法：" + getUsage());
    }

    /**
     * 提示参数不符合方法签名。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleArgsError(CommandData<?> commandData) {
        return context.actor().sendMessage("指令参数不正确，用法：" + getUsage());
    }

    /**
     * 提示发送者没有权限。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleNoPermission(CommandData<?> commandData) {
        return context.actor().sendMessage("你没有执行该指令的权限。");
    }

    /**
     * 提示当前 Minecraft 作用域不允许执行指令。
     *
     * @param commandData Core 指令数据
     */
    @Override
    public CompletionStage<Void> handleNotInScope(CommandData<?> commandData) {
        return context.actor().sendMessage("该指令不能在当前 Minecraft 作用域执行。");
    }

    /**
     * 获取注解声明的用法，未声明时回退到实际指令标签。
     *
     * @return 指令用法
     */
    private String getUsage() {
        String usage = context.minecraftMetadata().usage();
        return usage.isBlank() ? "/" + context.label() : usage;
    }
}
