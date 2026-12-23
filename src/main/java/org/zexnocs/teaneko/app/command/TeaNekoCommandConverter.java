package org.zexnocs.teaneko.app.command;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.app.message.api.*;
import org.zexnocs.teaneko.app.utils.TeaNekoScopeService;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.interfaces.ICommandConverter;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 将收件上下文转换为指令，保留来源客户端与原消息用于权限判断和回复。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
@Service
@RequiredArgsConstructor
public class TeaNekoCommandConverter implements ICommandConverter<ITeaNekoReceivedMessage> {
    private final TeaNekoScopeService teaNekoScopeService;

    /**
     * 将数据解析成指令数据对象。
     *
     * @param data 需要被转化的数据
     * @return 可分派的指令，没有有效参数时返回空值
     */
    @Override
    public @Nullable CommandData<ITeaNekoReceivedMessage> __parse(ITeaNekoReceivedMessage data) {
        var senderData = data.getUserData();
        var parsedList = _getParsedList(_preProcessMessageList(data.getMessages()));
        if (parsedList.isEmpty()) {
            return null;
        }

        return CommandData.<ITeaNekoReceivedMessage>builder()
                .body(parsedList.getFirst())
                .args(parsedList.subList(1, parsedList.size()).toArray(new String[0]))
                .scope(getScope(data))
                .scopeId(data.getScopeId())
                .permission(senderData.getRole())
                .senderId(senderData.getUuid().toString())
                .rawData(data)
                .clientClass(data.getClient().getClass())
                .build();
    }

    /**
     * @param data 只需读取消息类型的消息数据
     * @return 指令作用域
     */
    public CommandScope getScope(ITeaNekoMessageData data) {
        return switch (data.getMessageType()) {
            case PRIVATE, PRIVATE_TEMP -> CommandScope.PRIVATE;
            case GROUP -> CommandScope.GROUP;
            default -> CommandScope.OTHER;
        };
    }

    /**
     * 预处理 messageList，删除 reply + at 的情况。
     *
     * @param messageList 需要被转化的数据
     * @return 预处理后的消息列表
     */
    List<? extends ITeaNekoContent> _preProcessMessageList(List<? extends ITeaNekoContent> messageList) {
        var result = new ArrayList<>(messageList);
        // 处理 reply 的情况：如果第一个是 reply，则删除
        if(!result.isEmpty() && result.getFirst().getType().equalsIgnoreCase("reply")) {
            // 删除 reply
            result.removeFirst();
            // 一般 reply 后面会跟着一个 at 信息，如果是 at 信息，则删除
            if(!result.isEmpty() && result.getFirst().getType().equalsIgnoreCase("at")) {
                result.removeFirst();
            }
        }
        return result;
    }

    /**
     * 获取解析后的消息列表
     * @param messageList 消息列表
     * @return 解析后的消息列表
     */
    private List<String> _getParsedList(List<? extends ITeaNekoContent> messageList) {
        return messageList
                .stream()
                .map(ITeaNekoContent::getContentPart)      // 转化成 Stream<ITeaNekoContent>
                .map(ITeaNekoContentPart::toCommandArgs)   // 转化成 Stream<String[]>
                .flatMap(Arrays::stream)               // 扁平化为 Stream<String>
                .filter(s -> !s.isBlank())       // 过滤掉空字符串
                .toList();
    }


    /**
     * 根据消息类型和用户数据，构造一个作用域 ID，用于在 TeaNeko 中区分不同来源的消息。
     *
     * @param type 消息类型
     * @param userData 用户数据
     * @param client 客户端，用于构造群消息的作用域 ID
     * @return {@link String } 构造后的作用域 ID
     */
    public String getScopeId(TeaNekoMessageType type,
                             ITeaNekoUserData userData,
                             ITeaNekoClient client) {
        // 构造作用域 ID
        return switch (type) {
            case PRIVATE, PRIVATE_TEMP -> teaNekoScopeService.getPrivateScopeId(userData.getUuid());
            case GROUP -> teaNekoScopeService.getGroupScopeId(client, userData.getGroupId());
            default -> "other@" + userData.getUuid();
        };
    }
}
