package org.zexnocs.teaneko.app.sender.api;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;

/**
 * 平台请求的序列化、投递及响应元数据。通道、类型和映射器均不属于协议载荷。
 * @param <R> 响应列表的元素类型
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface ISendData<R> {
    /**
     * @return 发送给平台的协议文本
     */
    @NonNull
    default String toSendString() {
        return toSendString(getEcho());
    }

    /**
     * 在不修改共享请求的前提下编码本次投递，平台必须原样回传该标识。
     *
     * @param echo 本轮投递的协议标识
     * @return 可供传输的完整协议文本
     * @since MC-1.0.0
     */
    @NonNull
    String toSendString(String echo);

    /**
     * @return 原请求的本地标识，或传输通道收到的本轮协议标识
     */
    @NonNull
    String getEcho();

    /**
     * @return 响应元素类型，空值和 {@link Void} 表示只需成功状态
     */
    @Nullable
    Class<R> getResponseType();

    /**
     * @return 投递请求的通道，不参与协议序列化
     */
    @NonNull
    ISendTransport<ISendData<?>> getClient();

    /**
     * @return 响应转换使用的映射器，空值表示使用默认映射器
     */
    @Nullable
    ObjectMapper getObjectMapper();
}
