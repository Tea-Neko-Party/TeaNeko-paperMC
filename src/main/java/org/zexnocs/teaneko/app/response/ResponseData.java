package org.zexnocs.teaneko.app.response;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import lombok.experimental.SuperBuilder;

import java.util.List;
import java.util.Map;

/**
 * 平台适配器解析出的响应状态、关联标识和原始数据，由响应事件交给解码器。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
@Getter
@Setter
@SuperBuilder
@NoArgsConstructor
@AllArgsConstructor
public class ResponseData {
    private boolean success;
    private String echo;
    private List<Map<String, Object>> rawData;
}
