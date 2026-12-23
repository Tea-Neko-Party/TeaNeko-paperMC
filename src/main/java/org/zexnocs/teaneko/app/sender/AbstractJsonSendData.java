package org.zexnocs.teaneko.app.sender;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.Getter;
import org.jspecify.annotations.NonNull;
import org.zexnocs.teaneko.app.sender.api.ISendData;
import org.zexnocs.teaneko.app.sender.api.ISendTransport;
import tools.jackson.databind.ObjectMapper;

import java.util.UUID;

/**
 * 为 JSON 请求生成关联标识，子类可通过 {@link JsonProperty} 声明平台字段。
 * @param <R> 响应列表的元素类型
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.9
 * @version MC-1.0.0
 */
public abstract class AbstractJsonSendData<R> implements ISendData<R> {
    @JsonIgnore
    private final String requestId;
    @JsonIgnore
    private final ScopedValue<String> serializing = ScopedValue.newInstance();

    @Getter
    @JsonIgnore
    private final ISendTransport<ISendData<?>> client;

    @Getter
    @JsonIgnore
    protected final ObjectMapper objectMapper;

    @Getter
    @JsonIgnore
    private final Class<R> responseType;

    /**
     * @param client 投递请求的通道
     * @param objectMapper 请求与响应共用的映射器
     * @param responseType 响应列表的元素类型
     */
    public AbstractJsonSendData(@NonNull ISendTransport<ISendData<?>> client,
                                @NonNull ObjectMapper objectMapper,
                                @NonNull Class<R> responseType) {
        this.client = client;
        this.objectMapper = objectMapper;
        this.responseType = responseType;
        this.requestId = UUID.randomUUID().toString();
    }

    /** 只在本次序列化的同步调用范围内替换协议字段，其他线程仍读取原请求标识。 */
    @Override
    @JsonProperty("echo")
    public String getEcho() {
        return serializing.orElse(requestId);
    }

    /** @return 使用本轮标识和平台映射器生成的 JSON，不修改请求对象 */
    @Override
    public @NonNull String toSendString(String echo) {
        return ScopedValue.where(serializing, echo).call(this::toSendString);
    }

    /**
     * 保留平台原有序列化规则。
     *
     * @return 转化后的字符串形式数据
     */
    @Override
    public @NonNull String toSendString() {
        return objectMapper.writeValueAsString(this);
    }
}
