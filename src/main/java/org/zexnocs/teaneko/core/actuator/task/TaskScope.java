package org.zexnocs.teaneko.core.actuator.task;

import org.zexnocs.teaneko.core.actuator.task.context.TaskContext;

import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;

/**
 * 只传递调用方显式绑定的短小标记。每次切换都替换整份快照，包括没有标记的独立请求，
 * 防止同线程回调读取到上一条分支。快照不应包含玩家、连接或其他生命周期资源。
 *
 * @param <T> 当前标记的只读值类型
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class TaskScope<T> {
    // 仅绑定当前任务体，不能随标记快照传给独立任务或保留在外部回调中。
    static final ScopedValue<BooleanSupplier> CANCELLED = ScopedValue.newInstance();
    private final ScopedValue<T> key = ScopedValue.newInstance();

    /**
     * 在开始下一段工作前核对执行权。即使外部库已经处理并清除了线程中断，撤销仍然有效。
     * 长循环可以在批次之间调用，资源清理仍由调用方在 finally 中完成。
     *
     * @throws CancellationException 本次托管执行已经结束或撤销
     */
    public static void checkCancelled() {
        if (CANCELLED.isBound() && CANCELLED.get().getAsBoolean()) {
            throw new CancellationException("本次任务已结束，不能继续执行后续操作。");
        }
    }

    /**
     * @param fallback 当前分支中没有绑定该标记时使用的值
     * @return 本次提交保存的标记或缺省值
     */
    public T orElse(T fallback) {
        return TaskContext.read(key, fallback);
    }

    /**
     * 扩展当前分支。每个键仅保留最近的绑定，由同一类型的键取值。
     *
     * @param value 可跨任务读取的标记
     * @return 供调用方执行 run 或 call 的作用域
     */
    public ScopedValue.Carrier where(T value) {
        return TaskContext.where(key, value);
    }

    /**
     * 将当前绑定交给由其他执行域调度的回调。
     *
     * @param action 已选定执行域的工作
     * @return 运行期间恢复原分支标记的回调
     */
    public static Runnable capture(Runnable action) {
        return TaskContext.capture().runnable(action);
    }

    /** @return 提交时的完整标记快照，供延迟到达的结果和失败回调恢复 */
    public static ScopedValue.Carrier current() {
        return TaskContext.capture().carrier();
    }
}
