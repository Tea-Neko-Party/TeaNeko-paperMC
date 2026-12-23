package org.zexnocs.teaneko.core.command;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.command.interfaces.ICommandExecutor;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 调用返回 {@link CompletionStage} 的指令方法，并将其完成状态传递给调用方。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("commandExecutor")
public class CommandExecutor implements ICommandExecutor {
    public static final String DEFAULT_TASK_NAMESPACE = "command-executor-task-namespace";

    /**
     * 在当前受控异步线程调用指令方法。指令交付本次操作的取消权，共享输入应返回只读视图。
     *
     * @param object 指令执行对象
     * @param method 指令方法
     * @param args 指令参数
     * @param taskNamespace 保留的指令命名空间
     * @return 指令执行完成阶段
     */
    @Override
    public CompletionStage<Void> execute(Object object, Method method, Object[] args,
                                         String taskNamespace) {
        try {
            Object result = method.invoke(object, args);
            if (!(result instanceof CompletionStage<?> stage)) {
                return CompletableFuture.failedFuture(new IllegalStateException(
                        "指令方法必须返回 CompletionStage：" + method.toGenericString()
                ));
            }
            var work = new StageScope();
            var operation = work.track(stage);
            return ScopedStage.from(work.bind(operation.<Void>thenApply(ignored -> null)));
        } catch (InvocationTargetException exception) {
            Throwable cause = exception.getCause() == null ? exception : exception.getCause();
            return CompletableFuture.failedFuture(cause);
        } catch (ReflectiveOperationException | RuntimeException exception) {
            return CompletableFuture.failedFuture(exception);
        }
    }
}
