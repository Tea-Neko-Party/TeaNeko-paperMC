package org.zexnocs.teaneko.app.inbound;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.jspecify.annotations.NonNull;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.app.message.TeaNekoMessageData;

/**
 * 客户端接收事件的默认消息实现。通过继承复用通用消息字段和构建器。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Getter
@Setter
@SuperBuilder
@NoArgsConstructor
public class TeaNekoReceivedMessage extends TeaNekoMessageData implements ITeaNekoReceivedMessage {
    protected @NonNull ITeaNekoClient client;
}
