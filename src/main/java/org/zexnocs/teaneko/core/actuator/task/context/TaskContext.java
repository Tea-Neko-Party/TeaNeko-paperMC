package org.zexnocs.teaneko.core.actuator.task.context;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 在登记回调时保存整份分支标记，回调退出时由 ScopedValue 自动恢复执行线程原有的绑定。
 * 保留空快照，防止独立请求继承触发回调的线程上的事件路径。不会切换执行域或接管线程池。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class TaskContext {
    private static final ScopedValue<TaskContext> CURRENT = ScopedValue.newInstance();
    private static final TaskContext EMPTY = new TaskContext(Map.of());

    private final Map<ScopedValue<?>, ScopedValue.Carrier> bindings;

    private TaskContext(Map<ScopedValue<?>, ScopedValue.Carrier> bindings) {
        this.bindings = bindings;
    }

    /** @return 当前分支的完整快照，未绑定时返回独立请求使用的空快照 */
    public static TaskContext capture() {
        return CURRENT.orElse(EMPTY);
    }

    /**
     * 回调登记时有明确绑定就使用该绑定，包括刻意恢复的空快照。
     * 若离开提交范围后才组合后续操作，仍沿用阶段自身的分支。
     *
     * @return 本次登记应使用的快照
     */
    public TaskContext continuation() {
        return CURRENT.orElse(this);
    }

    /** @return 仅在执行 run 或 call 的范围内绑定本快照的载体 */
    public ScopedValue.Carrier carrier() {
        return ScopedValue.where(CURRENT, this);
    }

    /**
     * @param key 标记键
     * @param fallback 未绑定时的返回值
     * @param <T> 标记类型
     * @return 当前分支中指定键的值，未绑定时返回调用方指定的缺省值
     */
    public static <T> T read(ScopedValue<T> key, T fallback) {
        var binding = capture().bindings.get(key);
        return binding == null ? fallback : binding.get(key);
    }

    /**
     * @param key 标记键
     * @param value 仅供当前分支读取的值
     * @param <T> 标记类型
     * @return 在当前快照上新增或替换指定键后的执行范围
     */
    public static <T> ScopedValue.Carrier where(ScopedValue<T> key, T value) {
        var parent = capture().bindings;
        var binding = ScopedValue.where(key, value);
        if (parent.isEmpty() || (parent.size() == 1 && parent.containsKey(key))) {
            return new TaskContext(Map.of(key, binding)).carrier();
        }
        var next = new HashMap<>(parent);
        next.put(key, binding);
        return new TaskContext(Map.copyOf(next)).carrier();
    }

    /**
     * 固定交接点的上下文。即使由计时器或第三方线程稍后提交，任务仍使用本次绑定。
     *
     * @param executor 调用方持有的执行器
     * @return 仅用于当前分支的执行器视图
     */
    public Executor executor(Executor executor) {
        Objects.requireNonNull(executor, "执行器不能为空。");
        var scope = carrier();
        return action -> executor.execute(() -> scope.run(action));
    }

    /**
     * @param action 交给外部执行方的操作
     * @return 运行时恢复登记分支的操作
     */
    public Runnable runnable(Runnable action) {
        Objects.requireNonNull(action, "回调不能为空。");
        var scope = carrier();
        return () -> scope.run(action);
    }

    /**
     * @param action 对结果的转换
     * @param <T> 输入类型
     * @param <R> 转换后的类型
     * @return 运行时恢复登记分支的转换函数
     */
    public <T, R> Function<T, R> function(Function<T, R> action) {
        Objects.requireNonNull(action, "回调不能为空。");
        var scope = carrier();
        return value -> scope.call(() -> action.apply(value));
    }

    /**
     * @param action 结果处理逻辑
     * @param <T> 结果类型
     * @return 运行时恢复登记分支的结果处理器
     */
    public <T> Consumer<T> consumer(Consumer<T> action) {
        Objects.requireNonNull(action, "回调不能为空。");
        var scope = carrier();
        return value -> scope.run(() -> action.accept(value));
    }

    /**
     * @param action 组合两个输入的转换
     * @param <T> 第一个输入类型
     * @param <U> 第二个输入类型
     * @param <R> 转换后的类型
     * @return 运行时恢复登记分支的双参数转换函数
     */
    public <T, U, R> BiFunction<T, U, R> biFunction(BiFunction<T, U, R> action) {
        Objects.requireNonNull(action, "回调不能为空。");
        var scope = carrier();
        return (first, second) -> scope.call(() -> action.apply(first, second));
    }

    /**
     * @param action 处理两个输入的回调
     * @param <T> 第一个输入类型
     * @param <U> 第二个输入类型
     * @return 运行时恢复登记分支的双参数回调
     */
    public <T, U> BiConsumer<T, U> biConsumer(BiConsumer<T, U> action) {
        Objects.requireNonNull(action, "回调不能为空。");
        var scope = carrier();
        return (first, second) -> scope.run(() -> action.accept(first, second));
    }
}
