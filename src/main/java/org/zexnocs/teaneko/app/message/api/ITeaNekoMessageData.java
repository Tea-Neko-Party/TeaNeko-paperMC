package org.zexnocs.teaneko.app.message.api;

import org.jspecify.annotations.NonNull;

import java.time.Instant;
import java.util.List;

/**
 * 供消息查询、内容处理和回复构建器读取的消息数据。历史消息无需关联在线客户端。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
public interface ITeaNekoMessageData {
    /**
     * 获取消息的发送时间戳。
     *
     * @return 消息的发送时间戳
     */
    @NonNull
    Instant getTime();

    /**
     * 获取消息的 scope ID
     *
     * @return 消息的 scope ID
     */
    @NonNull
    String getScopeId();

    /**
     * 获取消息的唯一 ID
     *
     * @return 消息的唯一 ID
     */
    @NonNull
    String getMessageId();

    /**
     * 获取消息内容列表
     *
     * @return 消息内容列表，每个元素表示消息的一部分，可以是文本、图片、表情等不同类型的消息内容
     */
    @NonNull
    List<? extends ITeaNekoContent> getMessages();

    /**
     * 获取消息的类型。
     * 包括私人消息、群组消息和群组的临时对话等不同类型。
     *
     * @return {@link TeaNekoMessageType} 消息类型
     */
    @NonNull
    TeaNekoMessageType getMessageType();

    /**
     * 消息发送者的元信息。
     *
     * @return 消息发送者的元信息。
     */
    @NonNull
    ITeaNekoUserData getUserData();
}
