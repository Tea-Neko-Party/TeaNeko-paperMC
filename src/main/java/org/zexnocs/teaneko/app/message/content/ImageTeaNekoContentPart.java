package org.zexnocs.teaneko.app.message.content;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.jspecify.annotations.NonNull;
import org.zexnocs.teaneko.app.message.api.TeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.content.IImageTeaNekoContentPart;

/**
 * 内置的图片消息片段。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.10
 * @version MC-1.0.0
 */
@Setter
@NoArgsConstructor
@AllArgsConstructor
@TeaNekoContentPart(TeaNekoContentPart.PREFIX + IImageTeaNekoContentPart.TYPE)
public class ImageTeaNekoContentPart implements IImageTeaNekoContentPart {
    /// 图片来源 URL（file/http/base64）
    @JsonProperty("url")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String url;

    /// 同 url，可能有一个为 null
    @JsonProperty("file")
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String file;

    /**
     * 获取图片来源 URL。
     * <p>可能为以下格式之一：</p>
     * <ul>
     *     <li>本地路径："file://D:/a.jpg"</li>
     *     <li>网络路径："http://" 或 "https://"</li>
     *     <li>base64："base64://base64字符串"</li>
     * </ul>
     *
     * @return {@link String} 图片来源 URL，可能为 null
     */
    @Override
    public @NonNull String getUrl() {
        return url != null ? url : file;
    }
}
