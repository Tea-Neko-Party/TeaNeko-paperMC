package org.zexnocs.teaneko.app.sender.api.sender_box;

import org.zexnocs.teaneko.app.response.api.IMessageSendResponseData;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;

import java.time.Duration;
import java.util.concurrent.CompletionStage;

/**
 * 普通、转发等消息共用的发送策略和完成语义。每个构建器只提交一次。
 *
 * @param <B> 支持继续添加平台消息内容的构建器类型
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IMessageSenderBuilder<B extends IMessageSenderBuilder<B>> {
    /**
     * @return 带平台响应数据的发送任务，调用方负责结束任务链
     */
    TaskFuture<? extends IMessageSendResponseData> sendWithFuture();

    /**
     * 将本次响应接入指令或事件的完成阶段。撤回或超时会同时结束对应的回执等待。
     *
     * @return 不需要读取响应数据时使用的完成阶段
     */
    default CompletionStage<Void> send() {
        return sendWithFuture().thenAcceptOwned(ignored -> {}).finishStage();
    }

    /**
     * @param delay 首次发送延迟
     * @return 当前构建器
     */
    B setDelay(Duration delay);

    /**
     * @param count 首次发送之外允许的重试次数
     * @return 当前构建器
     */
    B setRetryCount(int count);

    /**
     * @param interval 重试间隔
     * @return 当前构建器
     */
    B setRetryInterval(Duration interval);

    /**
     * @param recordFailed 是否由平台记录发送失败的消息
     * @return 当前构建器
     */
    B setRecordFailed(boolean recordFailed);
}
