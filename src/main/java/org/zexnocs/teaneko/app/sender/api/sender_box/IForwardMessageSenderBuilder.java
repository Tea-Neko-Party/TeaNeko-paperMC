package org.zexnocs.teaneko.app.sender.api.sender_box;

import org.zexnocs.teaneko.app.message.api.ITeaNekoContent;
import org.zexnocs.teaneko.app.response.api.IMessageSendResponseData;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 组织转发节点、显示信息和分段发送。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
public interface IForwardMessageSenderBuilder extends IMessageSenderBuilder<IForwardMessageSenderBuilder> {
    @Override
    TaskFuture<IMessageSendResponseData> sendWithFuture();

    /**
     * @param partSize 每段包含的最大节点数
     * @return 所有分段的发送完成阶段，任一分段失败时传播异常
     */
    CompletionStage<Void> sendByPart(int partSize);

    /**
     * @return 机器人名称
     */
    String getBotName();

    /**
     * 获取 bot ID
     *
     * @return bot ID
     */
    String getBotId();

    /**
     * 设置外显
     *
     * @param prompt 外显文本
     * @return {@link IForwardMessageSenderBuilder }
     */
    IForwardMessageSenderBuilder setPrompt(String prompt);

    /**
     * 设置底下文本
     *
     * @param summary 底下文本
     * @return {@link IForwardMessageSenderBuilder }
     */
    IForwardMessageSenderBuilder setSummary(String summary);

    /**
     * 设置内容
     *
     * @param source 内容
     * @return {@link IForwardMessageSenderBuilder }
     */
    IForwardMessageSenderBuilder setSource(String source);

    /**
     * 使用 bot 作为发送者发送该消息。
     *
     * @param message 消息内容
     * @return {@link IForwardMessageSenderBuilder }
     */
    default IForwardMessageSenderBuilder addBotText(String message) {
        return addText(getBotId(), getBotName(), message);
    }

    /**
     * 添加一群文本
     *
     * @param textList 消息内容列表
     * @return {@link IForwardMessageSenderBuilder }
     */
    default IForwardMessageSenderBuilder addBotAllText(List<String> textList) {
        return addAllText(getBotId(), getBotName(), textList);
    }

    /**
     * 添加一个消息
     *
     * @param messageList 消息内容列表
     * @return 当前构造器实例
     */
    default IForwardMessageSenderBuilder addBotList(List<ITeaNekoContent> messageList) {
        return addList(getBotId(), getBotName(), messageList);
    }

    /**
     * 添加一群消息
     *
     * @param messageListList 消息内容列表
     * @return {@link IForwardMessageSenderBuilder }
     */
    default IForwardMessageSenderBuilder addBotAllList(List<List<ITeaNekoContent>> messageListList) {
        return addAllList(getBotId(), getBotName(), messageListList);
    }

    /**
     * 添加一个简单的消息
     *
     * @param userId   用户 ID
     * @param nickname 用户昵称
     * @param message  消息内容
     * @return {@link IForwardMessageSenderBuilder }
     */
    IForwardMessageSenderBuilder addText(String userId, String nickname, String message);

    /**
     * 添加一群文本
     *
     * @param userId   用户 ID
     * @param nickname 用户昵称
     * @param textList 消息内容列表
     * @return {@link IForwardMessageSenderBuilder }
     */
    default IForwardMessageSenderBuilder addAllText(String userId, String nickname, List<String> textList) {
        for (var item : textList) {
            addText(userId, nickname, item);
        }
        return this;
    }

    /**
     * 添加一个消息
     *
     * @param userId      用户 ID
     * @param nickname    用户昵称
     * @param messageList 消息内容列表
     * @return 当前构造器实例
     */
    IForwardMessageSenderBuilder addList(String userId, String nickname, List<ITeaNekoContent> messageList);

    /**
     * 添加一群消息
     *
     * @param userId          用户 ID
     * @param nickname        用户昵称
     * @param messageListList 消息内容列表
     * @return {@link IForwardMessageSenderBuilder }
     */
    default IForwardMessageSenderBuilder addAllList(
            String userId, String nickname, List<List<ITeaNekoContent>> messageListList) {
        for (var item : messageListList) {
            addList(userId, nickname, item);
        }
        return this;
    }
}
