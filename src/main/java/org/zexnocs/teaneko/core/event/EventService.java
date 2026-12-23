package org.zexnocs.teaneko.core.event;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.EmptyTaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.event.core.EventHandlerScanner;
import org.zexnocs.teaneko.core.event.core.EventScanner;
import org.zexnocs.teaneko.core.event.interfaces.IEvent;
import org.zexnocs.teaneko.core.event.interfaces.IEventService;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 按分支派发事件。同步处理异常终止当前事件，独立异步监听器的失败由各自任务报告。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
@Service
public class EventService implements IEventService {
    private static final int MAX_DEPTH = 10;
    private final TaskScope<List<WeakReference<IEvent<?>>>> path = new TaskScope<>();
    /// 事件处理服务的基本命名空间
    public static final String EVENT_PROCESS_DEFAULT_NAMESPACE = "event-process-default";
    /// 监听器处理服务的基本命名空间
    public static final String EVENT_LISTENER_DEFAULT_NAMESPACE = "event-listener-default";

    /// 任务服务
    private final ITaskService taskService;
    private final TaskStageScanner taskStages;

    /// 日志记录器
    private final ILogger logger;

    private final EventScanner eventScanner;
    private final EventHandlerScanner eventHandlerScanner;

    @Autowired
    public EventService(ILogger logger,
                        EventScanner eventScanner,
                        EventHandlerScanner eventHandlerScanner,
                        TaskStageScanner taskStages,
                        ITaskService taskService) {
        this.logger = logger;
        this.eventScanner = eventScanner;
        this.eventHandlerScanner = eventHandlerScanner;
        this.taskStages = taskStages;
        this.taskService = taskService;
    }

    /**
     * @param event 要推送的事件
     * @return 同步监听与直接后继的完成阶段，需用 {@code finish} 处理最终异常
     */
    @Override
    public TaskFuture<ITaskResult<Void>> pushEventWithFuture(@NonNull IEvent<?> event) {
        String eventProcessNamespace = Optional.ofNullable(eventScanner.getProcessNamespace(event.getClass()))
                .orElse(EVENT_PROCESS_DEFAULT_NAMESPACE);
        return submit("事件{" + event.getClass().getName() + "}的处理", eventProcessNamespace,
                () -> process(event));
    }

    /** 事件与异步监听器使用已声明的命名空间，直接绑定快照，无需逐次解析回调方法的注解。 */
    private TaskFuture<ITaskResult<Void>> submit(String name, String namespace, VoidCallable action) {
        var config = TaskConfig.<Void>builder()
                .name(name)
                .taskStageNamespace(namespace)
                .taskStages(taskStages.getTaskStages(namespace))
                .callable(() -> {
                    action.call();
                    return EmptyTaskResult.INSTANCE;
                })
                .build();
        return taskService.subscribeWithFuture(config, EmptyTaskResult.getResultType());
    }

    /**
     * 直接后继和监听器发起的托管任务共享同一分支的深度。按对象身份识别回传，
     * 不阻止同类型的新事件。弱引用避免延迟任务延长上游事件载荷的生命周期。
     */
    private void process(IEvent<?> event) {
        var branch = new ArrayList<>(path.orElse(List.of()));
        while (event != null) {
            TaskScope.checkCancelled();
            var current = event;
            if (branch.stream().anyMatch(reference -> reference.refersTo(current))) {
                throw new IllegalStateException("事件分支重复派发同一实例：" + current.getClass().getName());
            }
            if (branch.size() >= MAX_DEPTH) {
                throw new IllegalStateException("事件分支超过 " + MAX_DEPTH + " 层：" + current.getClass().getName());
            }
            branch.add(new WeakReference<>(current));
            event = path.where(List.copyOf(branch)).call(() -> notifyListeners(current));
        }
    }

    /** 保持取消语义，只有未取消的事件才执行后处理并创建后继。 */
    private @Nullable IEvent<?> notifyListeners(IEvent<?> event) {
        String tag = "事件{" + event.getClass().getName() + "}";
        try {
            event._beforeNotify();
        } catch (Exception failure) {
            throw new RuntimeException(tag + " 的通知前预处理异常", failure);
        }
        for (var patch : eventHandlerScanner.getEventHandlerList(event.getClass())) {
            TaskScope.checkCancelled();
            try {
                var annotation = patch.getAnnotation();
                if (event.isCancelled() && !annotation.ignoreCancelled()) {
                    continue;
                }
                if (annotation.async()) {
                    dispatchAsync(tag, event, patch);
                } else {
                    patch.invoke(event);
                }
            } catch (Exception failure) {
                throw new RuntimeException(tag + " 通知异常", failure);
            }
        }
        TaskScope.checkCancelled();
        if (event.isCancelled()) {
            logger.debug(getClass().getSimpleName(), tag + " 在通知结束前被取消。");
            return null;
        }
        try {
            event._afterNotify();
        } catch (Exception failure) {
            throw new RuntimeException(tag + " 通知后处理异常", failure);
        }
        TaskScope.checkCancelled();
        return event.isCancelled() ? null : event._getNextEvent();
    }

    /**
     * 异步处理监听器。
     *
     * @param tag 日志标签
     * @param event 事件
     * @param patch 监听器补丁
     */
    private void dispatchAsync(String tag, IEvent<?> event, EventHandlerScanner.EventHandlerPatch<?> patch) {
        String namespace = patch.getAnnotation().taskChainNamespace();
        String name = "%s_监听器{%s}_{%s}的异步处理".formatted(
                tag, patch.getTarget().getClass().getName(), patch.getMethod().getName());
        submit(name, namespace.isEmpty() ? EVENT_LISTENER_DEFAULT_NAMESPACE : namespace, () -> patch.invoke(event))
                .finish();
    }
}
