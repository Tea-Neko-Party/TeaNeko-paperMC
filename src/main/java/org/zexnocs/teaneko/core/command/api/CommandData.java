package org.zexnocs.teaneko.core.command.api;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.NonNull;

/**
 * 承载一次指令调用的参数、发送者、作用域和平台上下文。
 *
 * @param <T> 平台提供的原始上下文类型
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Getter
@Builder
public class CommandData<T> {
    /// 指令体
    private final String body;

    /// 指令参数
    private final String[] args;

    /// 指令的执行作用域
    private final CommandScope scope;

    /// 指令所属的客户端类型
    private final Class<? extends ICommandClient> clientClass;

    /// 指令的执行作用域的 ID。
    /// 例如如果是群聊，则是 clientId + group@groupId
    /// 如果是私聊，则是 private@userId
    private final String scopeId;

    /// 指令发送者的实际权限
    private final CommandPermission permission;

    /// 指令发送者的识别 ID。
    private final String senderId;

    /// 指令被解析前的数据，应该永远不为 null
    @NonNull
    private final T rawData;

    /**
     * 获取指令被解析前的数据的类型
     *
     * @return 本次调用实际上下文的类型
     */
    @SuppressWarnings("unchecked")
    public Class<T> getRawDataType() {
        return (Class<T>) rawData.getClass();
    }
}
