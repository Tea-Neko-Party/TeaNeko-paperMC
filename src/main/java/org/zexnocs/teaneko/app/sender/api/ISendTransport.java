package org.zexnocs.teaneko.app.sender.api;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 仅向指定通道投递数据。发送任务无需知道通道如何接收消息或创建客户端工具。
 *
 * @param <T> 通道接受的数据类型
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface ISendTransport<T> {
    /**
     * @param data 本次投递的数据
     */
    void send(T data);

    /**
     * 标准投递等待该阶段完成后才接受提前到达的回执。同步通道沿用原实现。
     * 异步通道应交付本次写入的取消权，有独立取消句柄时用 ScopedStage.external 声明期限与必需前驱。
     *
     * @param data 已绑定本轮协议标识的请求
     * @return 本次实际写入的完成阶段
     */
    default CompletionStage<Void> sendAsync(T data) {
        send(data);
        return CompletableFuture.completedStage(null);
    }
}
