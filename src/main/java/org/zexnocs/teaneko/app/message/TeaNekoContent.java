package org.zexnocs.teaneko.app.message;

import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContent;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.TeaNekoContentPart;

/**
 * 消息片段的默认封装，序列化时保留类型与对应数据。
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
public class TeaNekoContent implements ITeaNekoContent {
    /**
     * 消息内容前缀，用于注册消息内容类。
     */
    public static final String PREFIX = TeaNekoContentPart.PREFIX;

    /**
     * 消息类型，例如 "text"、"image"、"at" 等。
     */
    @JsonProperty("type")
    protected String type;

    /**
     * 消息内容对象，具体类型根据消息类型而定。必须实现 ITeaNekoContentPart 接口。
     */
    @JsonProperty("data")
    protected ITeaNekoContentPart contentPart;
}
