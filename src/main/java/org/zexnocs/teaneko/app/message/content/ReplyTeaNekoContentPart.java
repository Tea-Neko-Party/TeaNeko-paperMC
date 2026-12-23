package org.zexnocs.teaneko.app.message.content;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.zexnocs.teaneko.app.message.api.TeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.content.IReplyTeaNekoContentPart;

/**
 * 内置的回复引用消息片段。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.10
 * @version MC-1.0.0
 */
@Getter
@Setter
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
@TeaNekoContentPart(TeaNekoContentPart.PREFIX + IReplyTeaNekoContentPart.TYPE)
public class ReplyTeaNekoContentPart implements IReplyTeaNekoContentPart {
    /// 回复的消息 ID
    @JsonProperty("id")
    private String id;
}
