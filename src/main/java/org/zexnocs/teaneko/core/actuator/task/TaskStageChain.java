package org.zexnocs.teaneko.core.actuator.task;

import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.api.ITask;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStage;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskStageChain;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;

import java.util.List;
import java.util.UUID;

/**
 * 每次执行独立持有阶段列表和游标，同步进入下一阶段后按相反顺序返回。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.2
 * @version MC-1.0.0
 */
final class TaskStageChain implements ITaskStageChain {
    private final ITask<?> task;

    @Getter
    private final int currentRetryCount;
    private final List<ITaskStage> stages;
    private int index;

    TaskStageChain(ITask<?> task, List<ITaskStage> stages) {
        this.task = task;
        this.currentRetryCount = task.getCurrentRetryCount();
        this.stages = List.copyOf(stages);
    }

    @Override
    public UUID getTaskKey() {
        return task.getKey();
    }

    @Override
    public String getTaskName() {
        return task.getConfig().getName();
    }

    @Override
    public int getMaxRetries() {
        return task.getConfig().getMaxRetries();
    }

    /** 每次重试都从首个阶段重新开始，外层阶段可以处理后续阶段的异常。 */
    @Override
    public @Nullable ITaskResult<?> next() throws Exception {
        TaskScope.checkCancelled();
        if (index < stages.size()) {
            return stages.get(index++).process(this);
        }
        return task.getConfig().getCallable().call();
    }
}
