package org.zexnocs.teaneko.app.response.api;

/**
 * 发送成功后由平台分配的消息标识。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
public interface IMessageSendResponseData {
    /**
     * 获取消息 ID。
     *
     * @return 消息 ID
     */
    String getMessageId();
}
