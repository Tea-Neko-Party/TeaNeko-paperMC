package org.zexnocs.teaneko.app.message.content;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContent;
import org.zexnocs.teaneko.app.message.api.TeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.content.INodeTeaNekoContentPart;

import java.util.List;

/**
 * 内置的转发节点消息片段。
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
@TeaNekoContentPart(TeaNekoContentPart.PREFIX + INodeTeaNekoContentPart.TYPE)
public class NodeTeaNekoContentPart implements INodeTeaNekoContentPart {
    /// 被转发消息的用户 ID
    @JsonProperty("userId")
    private String userId;

    /// 被转发消息的昵称
    @JsonProperty("nickname")
    private String nickname;

    /// 被转发消息的内容列表
    @JsonProperty("content")
    private List<? extends ITeaNekoContent> contents;
}
