package org.zexnocs.teaneko.app.command;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandErrorHandler;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 将不同指令错误统一反馈给原消息的发送者。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
@Service
public class TeaNekoCommandErrorHandler implements ICommandErrorHandler {
    private final ILogger logger;

    public TeaNekoCommandErrorHandler(ILogger logger) {
        this.logger = logger;
    }

    /** 关闭时保持静默。 */
    @Override
    public CompletionStage<Void> handleCommandClosed(CommandData<?> commandData) {
        return CompletableFuture.completedFuture(null);
    }

    @Override
    public CompletionStage<Void> handleMethodNotFound(CommandData<?> commandData) {
        return reply(commandData, "未找到相应的指令。");
    }

    @Override
    public CompletionStage<Void> handleArgsError(CommandData<?> commandData) {
        return reply(commandData, "指令参数错误。");
    }

    @Override
    public CompletionStage<Void> handleNoPermission(CommandData<?> commandData) {
        return reply(commandData, "没有权限执行该指令。");
    }

    @Override
    public CompletionStage<Void> handleNotInScope(CommandData<?> commandData) {
        return reply(commandData, "指令不在作用域内。");
    }

    /**
     * 仅回复显式指令，避免向普通聊天消息发送错误提示。
     *
     * @param command 指令及其原始消息
     * @param text 反馈内容
     * @return 回复的完成阶段，无需回复时直接完成
     */
    private CompletionStage<Void> reply(CommandData<?> command, String text) {
        var body = command.getBody();
        if (body == null || !body.startsWith("/")) {
            return CompletableFuture.completedFuture(null);
        }
        if (!(command.getRawData() instanceof ITeaNekoReceivedMessage message)) {
            logger.errorWithReport(getClass().getSimpleName(), "指令缺少可回复的收件上下文。");
            return CompletableFuture.completedFuture(null);
        }
        return message.getMessageSender().sendAtReplyMessage(text);
    }
}
