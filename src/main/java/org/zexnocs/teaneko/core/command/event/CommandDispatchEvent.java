package org.zexnocs.teaneko.core.command.event;

import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.CommandDispatcher;
import org.zexnocs.teaneko.core.command.CommandMapData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandDispatcher;
import org.zexnocs.teaneko.core.command.interfaces.ICommandErrorHandler;
import org.zexnocs.teaneko.core.command.interfaces.IHelpSubCommandHandler;
import org.zexnocs.teaneko.core.event.AbstractEvent;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 指令被 dispatch 前推送的事件。
 * <br>当推送该事件时还没有检查是否符合执行条件
 * <br>取消该事件将会取消全部的指令执行流程，包括发送条件检查和权限检查等
 * <br>该事件只适用于 {@link CommandDispatcher}
 * 不适合其他的 {@link ICommandDispatcher}
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since 4.3.1
 * @version MC-1.0.0
 */
@Getter
@Setter
public class CommandDispatchEvent extends AbstractEvent<CommandData<?>> {
    /// 指令分发器
    private final CommandDispatcher dispatcher;

    /// 错误处理器
    @Nullable
    private ICommandErrorHandler errorHandler;

    /// 子指令处理器
    @Nullable
    private IHelpSubCommandHandler helpSubCommandHandler;

    /// 事件完成阶段
    private volatile CompletionStage<Void> completionStage = CompletableFuture.completedFuture(null);

    /**
     * 事件的构造函数。
     *
     * @param dispatcher            指令分发器
     * @param data                  事件数据
     * @param errorHandler          错误处理器
     * @param helpSubCommandHandler 子指令帮助处理器
     */
    public CommandDispatchEvent(CommandDispatcher dispatcher,
                                @NonNull CommandData<?> data,
                                @NonNull ICommandErrorHandler errorHandler,
                                @NonNull IHelpSubCommandHandler helpSubCommandHandler) {
        super(data);
        this.dispatcher = dispatcher;
        this.errorHandler = errorHandler;
        this.helpSubCommandHandler = helpSubCommandHandler;
    }

    /**
     * 处理完监听器，分发指令。
     */
    @Override
    public void _afterNotify() {
        // 如果为空则创建一个什么也不做的错误处理器
        var errorHandler = this.errorHandler != null ? this.errorHandler : new ICommandErrorHandler() {
            @Override public CompletionStage<Void> handleCommandClosed(CommandData<?> commandData) {
                return CompletableFuture.completedFuture(null);
            }
            @Override public CompletionStage<Void> handleMethodNotFound(CommandData<?> commandData) {
                return CompletableFuture.completedFuture(null);
            }
            @Override public CompletionStage<Void> handleArgsError(CommandData<?> commandData) {
                return CompletableFuture.completedFuture(null);
            }
            @Override public CompletionStage<Void> handleNoPermission(CommandData<?> commandData) {
                return CompletableFuture.completedFuture(null);
            }
            @Override public CompletionStage<Void> handleNotInScope(CommandData<?> commandData) {
                return CompletableFuture.completedFuture(null);
            }
        };
        // 如果为空则创建一个什么也不做的 handler
        var helpSubCommandHandler = this.helpSubCommandHandler != null ? this.helpSubCommandHandler : new IHelpSubCommandHandler() {
            @Override public String[] getHelpCommandKey() {return new String[0];}
            @Override public CompletionStage<Void> handleSubHelp(
                    CommandData<?> commandData, CommandMapData mapData, String[] args) {
                return CompletableFuture.completedFuture(null);
            }
        };
        completionStage = this.dispatcher.__dispatchForEvent(
                this.getData(), errorHandler, helpSubCommandHandler
        );
    }
}
