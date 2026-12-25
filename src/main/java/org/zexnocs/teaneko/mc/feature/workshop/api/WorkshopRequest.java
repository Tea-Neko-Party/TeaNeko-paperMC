package org.zexnocs.teaneko.mc.feature.workshop.api;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * 首次确认时固定的操作号与原始参数。登录代次、实际余量和试装结果不参与重试身份。
 *
 * @param opId 全局操作号
 * @param action 入口内稳定的动作名
 * @param arguments 按动作定义顺序排列的原始选择
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record WorkshopRequest(UUID opId, String action, List<String> arguments) {
    public WorkshopRequest {
        Objects.requireNonNull(opId);
        if (action.isBlank()) {
            throw new IllegalArgumentException("工坊请求必须指明动作。");
        }
        arguments = List.copyOf(arguments);
    }

    /**
     * @param opId 该次尝试使用的操作号
     * @param action 稳定的业务动作
     * @param arguments 各项独立编码，避免拼接后混淆参数边界
     * @return 可在重提时原样复用的请求
     */
    public static WorkshopRequest of(UUID opId, String action, String... arguments) {
        return new WorkshopRequest(opId, action, List.of(arguments));
    }
}
