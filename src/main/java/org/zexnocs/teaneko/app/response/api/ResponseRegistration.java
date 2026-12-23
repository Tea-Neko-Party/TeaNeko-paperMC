package org.zexnocs.teaneko.app.response.api;

import org.jspecify.annotations.Nullable;
import tools.jackson.databind.ObjectMapper;

import java.util.Objects;
import java.util.UUID;

/**
 * 一次请求在重试期间共用的关联信息。本地标识可以在完成后复用，外部投递标识由响应服务逐次分配。
 *
 * @param echo 本地请求的去重标识，不参与回执匹配
 * @param key 本次任务的独立标识
 * @param responseType 响应元素类型，空值或 {@link Void} 表示只关心成功状态
 * @param mapper 平台映射器，空值表示使用默认映射器
 * @param <R> 响应元素类型
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record ResponseRegistration<R>(String echo, UUID key, @Nullable Class<R> responseType,
                                      @Nullable ObjectMapper mapper) {
    public ResponseRegistration {
        Objects.requireNonNull(echo, "请求缺少响应关联标识。");
        Objects.requireNonNull(key, "请求缺少任务标识。");
    }
}
