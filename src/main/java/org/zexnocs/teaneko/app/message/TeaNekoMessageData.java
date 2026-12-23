package org.zexnocs.teaneko.app.message;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContent;
import org.zexnocs.teaneko.app.message.api.ITeaNekoMessageData;
import org.zexnocs.teaneko.app.message.api.ITeaNekoUserData;
import org.zexnocs.teaneko.app.message.api.TeaNekoMessageType;

import java.time.Instant;
import java.util.List;

/**
 * 通用消息数据，保存消息内容、作用域和发送者信息。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
@Getter
@Setter
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
public class TeaNekoMessageData implements ITeaNekoMessageData {
    /// 消息的发送时间戳
    protected Instant time;

    /// 消息的唯一 ID
    protected String messageId;

    /// 消息内容列表
    protected List<? extends ITeaNekoContent> messages;

    /// 获取消息的类型。
    /// 包括私人消息、群组消息和群组的临时对话等不同类型。
    protected TeaNekoMessageType messageType;

    /// 区域 ID，表示发送环境的 ID
    protected String scopeId;

    /// 消息发送者的元信息
    protected ITeaNekoUserData userData;
}
