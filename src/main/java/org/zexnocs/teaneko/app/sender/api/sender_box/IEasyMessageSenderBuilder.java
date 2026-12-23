package org.zexnocs.teaneko.app.sender.api.sender_box;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContent;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContentListBuilder;
import org.zexnocs.teaneko.app.message.api.ITeaNekoMessageData;
import org.zexnocs.teaneko.app.message.api.TeaNekoMessageType;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 组合消息片段并发送一次普通消息。引用和提及只读取原消息数据，无需原客户端在线。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.11
 * @version MC-1.0.0
 */
public interface IEasyMessageSenderBuilder extends IMessageSenderBuilder<IEasyMessageSenderBuilder> {

    /**
     * 获取当前发送器的消息构建器，用于构建消息内容。
     *
     * @return {@link ITeaNekoContentListBuilder } 消息构建器
     */
    ITeaNekoContentListBuilder getMessageListBuilder();

    /**
     * 获取当前发送器所回复的发送数据对象，用于获取发送相关的信息，例如消息类型、目标 ID 等。
     * <p>用于快速判断发送数据中的信息，例如消息类型、目标 ID 等，以便于根据这些信息来构建不同的消息内容。
     *
     * @return {@link ITeaNekoMessageData} 发送数据对象
     */
    @Nullable
    ITeaNekoMessageData getRepliedData();

    /**
     * 添加一个构造好的 {@link ITeaNekoContent}。
     *
     * @param message 已经构造好的消息对象
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addMessage(@NonNull ITeaNekoContent message) {
        getMessageListBuilder().addContent(message);
        return this;
    }

    /**
     * 添加一个构造好的 {@link ITeaNekoContent} 列表。
     *
     * @param messageList 已经构造好的消息对象列表
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addMessages(@NonNull List<ITeaNekoContent> messageList) {
        getMessageListBuilder().addContents(messageList);
        return this;
    }

    /**
     * 添加一个文本消息。
     *
     * @param text 文本内容
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addTextMessage(@Nullable String text) {
        getMessageListBuilder().addText(text);
        return this;
    }

    /**
     * 使用图片路径发送：
     * 1. 本地路径："file://path"，如 "file://D:/a.jpg"。
     * 2. 网络路径：网络路径，如 "http://"。
     * 3. base64："base64://"，如 "base64://base64字符串"。
     *
     * @param imageUrl 图片的 URL 地址
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addImageMessage(@Nullable String imageUrl) {
        getMessageListBuilder().addImage(imageUrl);
        return this;
    }

    /**
     * 添加一个 at 消息。
     *
     * @param atId 被 at 的用户 ID
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addAtMessage(@Nullable String atId) {
        getMessageListBuilder().addAt(atId);
        return this;
    }

    /**
     * 添加一个 reply 消息。
     *
     * @param replyId 被回复的消息 ID
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addReplyMessage(@Nullable String replyId) {
        getMessageListBuilder().addReply(replyId);
        return this;
    }

    /**
     * 根据 data 添加一个 at 消息。
     *
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addAtMessage() {
        var data = getRepliedData();
        if (data == null) {
            // 如果没有 repliedData，则不添加
            return this;
        }
        var senderData = data.getUserData();
        // 如果有 platformId 且是群消息，则添加 at 消息
        if (data.getMessageType().equals(TeaNekoMessageType.GROUP)) {
            var userId = senderData.getUserIdInPlatform();
            getMessageListBuilder().addAt(userId);
        }
        return this;
    }

    /**
     * 根据 data 添加一个 reply 消息。
     *
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addReplyMessage() {
        if(getRepliedData() == null) {
            // 如果没有 repliedData，则不添加
            return this;
        }
        getMessageListBuilder().addReply(getRepliedData().getMessageId());
        return this;
    }

    /**
     * 同时加入 reply 和 text
     *
     * @param text 文本内容
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addReplyTextMessage(String text) {
        return addReplyMessage().addTextMessage(text);
    }

    /**
     * 同时加入 at 、reply 和 text
     *
     * @param text 文本内容
     * @return 当前的构造器对象，以便于链式调用
     */
    default IEasyMessageSenderBuilder addAtReplyTextMessage(String text) {
        return addReplyMessage().addAtMessage().addTextMessage(" " + text);
    }

    /**
     * @param text 回复内容
     * @return 回复的完成阶段
     */
    default CompletionStage<Void> sendReplyMessage(String text) {
        return addReplyTextMessage(text).send();
    }

    /**
     * @param text 回复内容，群聊中同时提及原发送者
     * @return 回复的完成阶段
     */
    default CompletionStage<Void> sendAtReplyMessage(String text) {
        return addAtReplyTextMessage(text).send();
    }

    /**
     * @param text 普通文本
     * @return 发送的完成阶段
     */
    default CompletionStage<Void> sendTextMessage(String text) {
        return addTextMessage(text).send();
    }
}
