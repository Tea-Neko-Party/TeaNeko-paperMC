package org.zexnocs.teaneko.app.message.content;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.zexnocs.teaneko.app.message.api.TeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.content.ITextTeaNekoContentPart;

/**
 * 内置的文本消息片段。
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
@TeaNekoContentPart(TeaNekoContentPart.PREFIX + ITextTeaNekoContentPart.TYPE)
public class TextTeaNekoContentPart implements ITextTeaNekoContentPart {
    /// 文本内容
    @JsonProperty("text")
    private String text;
}
