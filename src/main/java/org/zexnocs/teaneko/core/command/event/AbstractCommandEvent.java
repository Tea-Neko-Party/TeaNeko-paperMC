package org.zexnocs.teaneko.core.command.event;

import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.event.AbstractEvent;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 每次指令事件独占通知和后续处理。监听器返回前就可能启动反馈或下一层指令，
 * 因此创建阶段时立即交付取消权，不能等到整轮通知结束才登记。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
abstract class AbstractCommandEvent extends AbstractEvent<CommandData<?>> {
    private final StageScope work = new StageScope();
    private volatile CompletionStage<Void> completionStage = CompletableFuture.completedStage(null);

    AbstractCommandEvent(CommandData<?> data) {
        super(data);
    }

    /** @return 监听器或指令方法登记的后续处理阶段 */
    public CompletionStage<Void> getCompletionStage() {
        return completionStage;
    }

    /**
     * 通知成功后等待最终处理，通知失败、调用方取消或超时都撤回尚未结束的工作。
     *
     * @param notification 本次推送的通知任务
     * @return 指令调用方持有的完成阶段
     */
    public CompletionStage<Void> completionAfter(TaskFuture<?> notification) {
        var notified = work.track(notification.finishStage());
        var result = ScopedStage.from(notified).thenCompose(ignored -> completionStage);
        return ScopedStage.from(work.bind(result));
    }

    /** 同步监听期间可能已经被调用方取消，避免继续启动新操作。 */
    @Override
    public void _afterNotify() {
        if (!work.isClosed()) {
            follow(continueCommand());
        }
    }

    /** 已经结束的事件也接收迟到的句柄，登记时立即撤回。 */
    final void follow(CompletionStage<Void> stage) {
        completionStage = work.track(Objects.requireNonNull(stage, "指令处理必须返回完成阶段。"));
    }

    /** @return 监听器放行后实际启动的分发或执行结果 */
    abstract CompletionStage<Void> continueCommand();
}
