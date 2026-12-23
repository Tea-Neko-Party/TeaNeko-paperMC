package org.zexnocs.teaneko.app.message.content;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.zexnocs.teaneko.app.message.api.TeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.content.IAtTeaNekoContentPart;

/**
 * 内置的提及用户消息片段。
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
@TeaNekoContentPart(TeaNekoContentPart.PREFIX + IAtTeaNekoContentPart.TYPE)
public class AtTeaNekoContentPart implements IAtTeaNekoContentPart {
    /// 被 @ 用户的平台 ID
    /// 如果是 @ 全体成员，则为 "all"
    @JsonProperty("id")
    private String id;

    ///被 @ 用户的昵称
    @JsonProperty("name")
    private String name;
}
