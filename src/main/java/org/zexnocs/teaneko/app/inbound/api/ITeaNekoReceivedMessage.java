package org.zexnocs.teaneko.app.inbound.api;

import org.jspecify.annotations.NonNull;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.client.tools.IMessageSenderTools;
import org.zexnocs.teaneko.app.message.api.ITeaNekoMessageData;
import org.zexnocs.teaneko.app.sender.api.sender_box.IEasyMessageSenderBuilder;
import org.zexnocs.teaneko.app.sender.api.sender_box.IForwardMessageSenderBuilder;

/**
 * 将一条收到的消息与来源客户端关联。回复沿用该客户端的发送环境和消息路由。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface ITeaNekoReceivedMessage extends ITeaNekoMessageData {
    /**
     * @return 接收这条消息的客户端
     */
    @NonNull
    ITeaNekoClient getClient();

    /**
     * @param token 客户端的发送环境标识
     * @return 指定环境下的普通回复构建器
     */
    @NonNull
    default IEasyMessageSenderBuilder getMessageSender(String token) {
        return senderTools().getEasyBuilder(token, this);
    }

    /**
     * @return 客户端默认环境下的普通回复构建器
     */
    @NonNull
    default IEasyMessageSenderBuilder getMessageSender() {
        return senderTools().getEasyBuilder(this);
    }

    /**
     * @param token 客户端的发送环境标识
     * @return 指定环境下的转发构建器
     */
    @NonNull
    default IForwardMessageSenderBuilder getForwardMessageSender(String token) {
        return senderTools().getForwardBuilder(token, this);
    }

    /**
     * @return 客户端默认环境下的转发构建器
     */
    @NonNull
    default IForwardMessageSenderBuilder getForwardMessageSender() {
        return senderTools().getForwardBuilder(this);
    }

    private IMessageSenderTools senderTools() {
        return getClient().getTeaNekoToolbox().getMessageSenderTools();
    }
}
