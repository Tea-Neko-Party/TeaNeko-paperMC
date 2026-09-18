package org.zexnocs.teaneko.app.command;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.message.api.ITeaNekoMessageData;
import org.zexnocs.teaneko.app.sender.api.sender_box.IEasyMessageSenderBuilder;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandErrorHandler;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 指令错误处理器，用于报告指令错误。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since 4.0.9
 * @version MC-1.0.0
 */
@Service
public class TeaNekoCommandErrorHandler implements ICommandErrorHandler {
    private final ILogger logger;

    public TeaNekoCommandErrorHandler(ILogger logger) {
        this.logger = logger;
    }

    /**
     * 判断是否可以处理该错误。
     * @param commandData 指令数据
     * @return 是否可以处理
     */
    private boolean __cannotHandle(CommandData<?> commandData) {
        var body = commandData.getBody();
        return body == null || !body.startsWith("/");
    }

    /**
     * 根据 data 获取到 easy sender
     *
     * @param data message data
     * @return sender
     */
    private IEasyMessageSenderBuilder getMessageSender(ITeaNekoMessageData data) {
        return data.getClient()
                .getTeaNekoToolbox()
                .getMessageSenderTools()
                .getEasyBuilder(data);
    }

    /**
     * 处理指令关闭的情况。
     *
     * @param commandData 指令数据
     */
    @Override
    public CompletionStage<Void> handleCommandClosed(CommandData<?> commandData) {
        return completed();
    }

    /**
     * 处理没找到方法的情况。
     *
     * @param commandData 指令数据
     */
    @Override
    public CompletionStage<Void> handleMethodNotFound(CommandData<?> commandData) {
        if(__cannotHandle(commandData)) {
            return completed();
        }
        var rawData = commandData.getRawData();
        if (rawData instanceof ITeaNekoMessageData data) {
            getMessageSender(data).addAtReplyTextMessage("未找到相应的指令。").send();
        } else {
            logger.errorWithReport(this.getClass().getSimpleName(), """
                            指令数据错误，应：%s，实际：%s""".formatted(
                    ITeaNekoMessageData.class.getSimpleName(),
                    rawData.getClass().getSimpleName()));
        }
        return completed();
    }

    /**
     * 处理参数错误的情况
     *
     * @param commandData 指令数据
     */
    @Override
    public CompletionStage<Void> handleArgsError(CommandData<?> commandData) {
        if(__cannotHandle(commandData)) {
            return completed();
        }
        var rawData = commandData.getRawData();
        if (rawData instanceof ITeaNekoMessageData data) {
            getMessageSender(data).addAtReplyTextMessage("指令参数错误。").send();
        } else {
            logger.errorWithReport(this.getClass().getSimpleName(), """
                            指令数据错误，应：%s，实际：%s""".formatted(
                    ITeaNekoMessageData.class.getSimpleName(),
                    rawData.getClass().getSimpleName()));
        }
        return completed();
    }

    /**
     * 处理没有权限的情况。
     *
     * @param commandData 指令数据
     */
    @Override
    public CompletionStage<Void> handleNoPermission(CommandData<?> commandData) {
        if(__cannotHandle(commandData)) {
            return completed();
        }
        var rawData = commandData.getRawData();
        if (rawData instanceof ITeaNekoMessageData data) {
            getMessageSender(data).addAtReplyTextMessage("没有权限执行该指令。").send();
        } else {
            logger.errorWithReport(this.getClass().getSimpleName(), """
                            指令数据错误，应：%s，实际：%s""".formatted(
                    ITeaNekoMessageData.class.getSimpleName(),
                    rawData.getClass().getSimpleName()));
        }
        return completed();
    }

    /**
     * 处理不在作用域内的情况。
     *
     * @param commandData 指令数据
     */
    @Override
    public CompletionStage<Void> handleNotInScope(CommandData<?> commandData) {
        if(__cannotHandle(commandData)) {
            return completed();
        }
        var rawData = commandData.getRawData();
        if (rawData instanceof ITeaNekoMessageData data) {
            getMessageSender(data).addAtReplyTextMessage("指令不在作用域内。").send();
        } else {
            logger.errorWithReport(this.getClass().getSimpleName(), """
                            指令数据错误，应：%s，实际：%s""".formatted(
                    ITeaNekoMessageData.class.getSimpleName(),
                    rawData.getClass().getSimpleName()));
        }
        return completed();
    }

    /**
     * 创建已经完成的兼容阶段。
     *
     * @return 已完成阶段
     */
    private CompletionStage<Void> completed() {
        return CompletableFuture.completedFuture(null);
    }
}
