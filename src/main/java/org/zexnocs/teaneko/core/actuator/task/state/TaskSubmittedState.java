package org.zexnocs.teaneko.core.actuator.task.state;

import java.util.concurrent.CompletionStage;

/**
 * 标识一次已提交的执行。提前收到的失败回执只等待这次执行退出，不读取其业务结果。
 *
 * @param execution 本次执行退出后发布的状态，便于回执识别对应的尝试
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.5
 * @version MC-1.0.0
 */
public record TaskSubmittedState(CompletionStage<TaskExecutedState> execution) implements ITaskState {
}
