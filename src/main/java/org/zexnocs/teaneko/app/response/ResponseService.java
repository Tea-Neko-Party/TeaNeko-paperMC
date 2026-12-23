package org.zexnocs.teaneko.app.response;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.app.response.api.ResponseRegistration;
import org.zexnocs.teaneko.app.response.exception.ResponseEchoDuplicateException;
import org.zexnocs.teaneko.app.response.interfaces.IResponseService;
import org.zexnocs.teaneko.core.actuator.task.api.ITaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskConfig;
import org.zexnocs.teaneko.core.actuator.task.api.TaskRegistration;
import org.zexnocs.teaneko.core.actuator.task.context.TaskContext;
import org.zexnocs.teaneko.core.actuator.task.exception.TaskNoRetryRuntimeException;
import org.zexnocs.teaneko.core.actuator.task.interfaces.ITaskService;
import org.zexnocs.teaneko.core.actuator.task.result.ITaskResult;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.actuator.task.result.TaskResult;
import org.zexnocs.teaneko.core.event.core.EventHandler;
import org.zexnocs.teaneko.core.event.core.EventListener;
import org.zexnocs.teaneko.core.logger.ILogger;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * 本地请求按登记实例去重，平台回执只按本轮投递的独立标识匹配。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.0.8
 * @version MC-1.0.0
 */
@EventListener
public class ResponseService implements IResponseService, AutoCloseable {
    private static final Duration ATTEMPT_TIMEOUT = Duration.ofMinutes(5);

    private final Map<String, Pending> pending = new ConcurrentHashMap<>();
    private final Map<String, Pending> deliveries = new ConcurrentHashMap<>();
    private final ObjectMapper defaultMapper = JsonMapper.builder()
            .enable(DeserializationFeature.ACCEPT_SINGLE_VALUE_AS_ARRAY)
            .build();
    private final ILogger logger;
    private final ITaskService tasks;
    private boolean closed;

    public ResponseService(ILogger logger, ITaskService tasks) {
        this.logger = logger;
        this.tasks = tasks;
    }

    /** 投递任务只负责启动本轮，平台回执与投递完成均到达后才能触发下一轮。 */
    @Override
    public <R> TaskFuture<ITaskResult<List<R>>> dispatch(ResponseRegistration<R> registration,
            Function<String, ? extends TaskFuture<?>> delivery, Duration delay,
            int maxRetries, Duration retryInterval) {
        var entry = new Pending(registration, true);
        var task = TaskConfig.<List<R>>builder()
                .name("等待平台响应 " + registration.key())
                .callable(() -> {
                    startDelivery(entry, delivery);
                    return null;
                })
                .delayDuration(delay)
                .expirationDuration(ATTEMPT_TIMEOUT)
                .maxRetries(maxRetries)
                .retryInterval(retryInterval)
                .build();
        return subscribe(entry, task);
    }

    /** 每轮独占一个外部标识。同步回执先暂存，投递任务成功退出后才结算。 */
    private void startDelivery(Pending entry, Function<String, ? extends TaskFuture<?>> delivery) {
        var attempt = begin(entry);
        try {
            var sent = delivery.apply(attempt.echo).thenAcceptOwned(ignored -> {
                ITaskResult<?> buffered;
                synchronized (entry) {
                    if (entry.attempt != attempt) {
                        return;
                    }
                    attempt.sent = true;
                    buffered = attempt.buffered;
                    attempt.buffered = null;
                }
                if (buffered != null) {
                    complete(entry, attempt, buffered);
                }
            });
            var write = sent.finish(failure -> tasks.forceCompleteExceptionally(attempt.credential, failure));
            entry.work.track(write).orTimeout(ATTEMPT_TIMEOUT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (RuntimeException failure) {
            tasks.forceCompleteExceptionally(attempt.credential, failure);
        }
    }

    @Override
    public <R> TaskFuture<ITaskResult<List<R>>> register(
            ResponseRegistration<R> registration, ITaskConfig<List<R>> task) {
        return subscribe(new Pending(registration, false), task);
    }

    @Override
    public String beginAttempt(ResponseRegistration<?> registration) {
        var entry = pending.get(registration.echo());
        if (entry == null || entry.registration != registration || entry.managed) {
            throw new IllegalStateException("只有当前自行投递的请求可以领取本轮关联标识。");
        }
        return begin(entry).echo;
    }

    /** 等到实际发送才建立外部映射。旧轮次一旦失效，原标识不能再参与新一轮匹配。 */
    private Attempt begin(Pending entry) {
        var subscription = entry.subscription;
        var credential = subscription == null ? null : tasks.currentAttempt(subscription);
        synchronized (entry) {
            if (credential == null || pending.get(entry.registration.echo()) != entry) {
                throw new TaskNoRetryRuntimeException("响应请求已结束，不能继续投递。");
            }
            var previous = entry.attempt;
            if (previous != null) {
                if (previous.credential == credential) {
                    throw new TaskNoRetryRuntimeException("本轮投递已经领取了关联标识。");
                }
                if (!previous.sent) {
                    throw new TaskNoRetryRuntimeException("前一次平台投递超时，已停止重试以避免重复发送。");
                }
                deliveries.remove(previous.echo, entry);
            }
            var attempt = new Attempt(credential, !entry.managed);
            if (deliveries.putIfAbsent(attempt.echo, entry) != null) {
                throw new TaskNoRetryRuntimeException("平台投递标识冲突。");
            }
            entry.attempt = attempt;
            return attempt;
        }
    }

    /** 锁内只占用本地请求标识。任务配置、登记和取消回调均可安全访问响应服务。 */
    private <R> TaskFuture<ITaskResult<List<R>>> subscribe(Pending entry, ITaskConfig<List<R>> task) {
        var registration = entry.registration;
        var echo = registration.echo();
        while (true) {
            Pending previous;
            synchronized (this) {
                if (closed) {
                    throw new IllegalStateException("响应服务已关闭。");
                }
                previous = pending.putIfAbsent(echo, entry);
            }
            if (previous == null) {
                break;
            }
            var observer = previous.observer;
            if (observer == null || !observer.isDone()) {
                throw new ResponseEchoDuplicateException("响应关联标识已经被占用。");
            }
            // 调用方可以在取消回调内立即发起下一次请求。
            abort(previous, new CancellationException("响应请求已取消。"));
        }
        try {
            // 元素类型由所选平台映射器校验，任务服务只负责列表容器。
            @SuppressWarnings("unchecked")
            var type = (Class<List<R>>) (Class<?>) List.class;
            var future = tasks.subscribeWithFuture(registration.key(), task, type, token -> {
                var withdrawal = entry.bind(token);
                if (withdrawal != null) {
                    tasks.forceCompleteExceptionally(token, withdrawal);
                }
            });
            var result = future.whenComplete((ignored, failure) -> remove(entry)).bind(entry.work);
            entry.observer = result;
            result.whenComplete((ignored, failure) -> {
                if (failure != null) {
                    abort(entry, failure);
                }
            });
            return result;
        } catch (RuntimeException | Error failure) {
            remove(entry);
            entry.work.close();
            throw failure;
        }
    }

    /**
     * 失败响应仍由原任务决定是否重试，类型转换错误直接结束任务。
     *
     * @param event 平台返回的响应事件
     */
    @EventHandler(priority = Integer.MIN_VALUE)
    public void onResponseEvent(ResponseEvent event) {
        var response = event.getData();
        var echo = response == null ? null : response.getEcho();
        if (echo == null) {
            logger.warn(getClass().getSimpleName(), "收到缺少关联标识的响应。");
            return;
        }
        var entry = deliveries.remove(echo);
        if (entry == null) {
            logger.debug(getClass().getSimpleName(), "忽略未知、重复或已结束的响应。");
            return;
        }
        Attempt attempt;
        synchronized (entry) {
            attempt = entry.attempt;
            if (attempt == null || !attempt.echo.equals(echo)) {
                return;
            }
        }
        var subscription = entry.subscription;
        if (subscription != null && tasks.currentAttempt(subscription) == attempt.credential) {
            entry.context.carrier().run(() -> decode(entry, attempt, response));
        }
    }

    /** 只在本次请求的上下文中转换数据，转换期间可能超时，提交时还会复核单次凭据。 */
    private void decode(Pending entry, Attempt attempt, ResponseData response) {
        var registration = entry.registration;
        ITaskResult<?> result;
        try {
            var type = registration.responseType();
            var raw = response.getRawData();
            List<?> decoded = List.of();
            if (type != null && type != Void.class && raw != null && !raw.isEmpty()) {
                var mapper = registration.mapper() == null ? defaultMapper : registration.mapper();
                var listType = mapper.getTypeFactory().constructCollectionType(List.class, type);
                decoded = mapper.convertValue(raw, listType);
            }
            result = new TaskResult<>(response.isSuccess(), decoded);
        } catch (RuntimeException failure) {
            tasks.forceCompleteExceptionally(attempt.credential, failure);
            return;
        }
        complete(entry, attempt, result);
    }

    /** 解码或异步投递结束时重新核对所属登记和尝试，锁外结束任务并运行其回调。 */
    private void complete(Pending entry, Attempt attempt, ITaskResult<?> result) {
        synchronized (entry) {
            if (entry.attempt != attempt || pending.get(entry.registration.echo()) != entry) {
                return;
            }
            if (!attempt.sent) {
                attempt.buffered = result;
                return;
            }
        }
        tasks.complete(attempt.credential, result);
    }

    /** 正常结算、登记失败和主动撤回都释放本地占位及最后一次投递的外部索引。 */
    private boolean remove(Pending entry) {
        synchronized (entry) {
            if (!pending.remove(entry.registration.echo(), entry)) {
                return false;
            }
            if (entry.attempt != null) {
                deliveries.remove(entry.attempt.echo, entry);
                entry.attempt = null;
            }
            return true;
        }
    }

    /** 原登记实例才有权撤销请求，即使新请求恰好复用了全部协议字段。 */
    @Override
    public void abort(ResponseRegistration<?> registration, Throwable failure) {
        var entry = pending.get(registration.echo());
        if (entry != null && entry.registration == registration) {
            abort(entry, failure);
        }
    }

    /** 先释放登记，随后执行任务的失败回调，使调用方可在回调中重新提交。 */
    private void abort(Pending entry, Throwable failure) {
        TaskRegistration subscription;
        synchronized (entry) {
            if (!remove(entry)) {
                return;
            }
            subscription = entry.subscription;
            if (subscription == null) {
                entry.withdrawal = failure;
                return;
            }
        }
        tasks.forceCompleteExceptionally(subscription, failure);
    }

    /**
     * 停止登记并取消所有未完成的响应。在锁外完成任务，允许回调安全地访问服务。
     */
    @Override
    public void close() {
        List<Pending> remaining;
        synchronized (this) {
            if (closed) {
                return;
            }
            closed = true;
            remaining = List.copyOf(pending.values());
        }
        for (var entry : remaining) {
            abort(entry, new CancellationException("响应服务已关闭。"));
        }
    }

    /**
     * 本次登记的唯一身份。自管任务没有异步投递阶段。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Pending {
        private final ResponseRegistration<?> registration;
        private final TaskContext context = TaskContext.capture();
        private final StageScope work = new StageScope();
        private final boolean managed;
        private @Nullable Attempt attempt;
        private volatile @Nullable TaskRegistration subscription;
        private @Nullable Throwable withdrawal;
        private volatile @Nullable TaskFuture<?> observer;

        private Pending(ResponseRegistration<?> registration, boolean managed) {
            this.registration = registration;
            this.managed = managed;
        }

        /** 标识认领成功后才可接收回执。更早到达的关闭请求只撤回这次订阅。 */
        private synchronized @Nullable Throwable bind(TaskRegistration token) {
            if (withdrawal == null) {
                subscription = token;
            }
            return withdrawal;
        }
    }

    /**
     * 由登记对象保护一次投递的状态。解码和完成阶段均在锁外执行。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Attempt {
        private final String echo = UUID.randomUUID().toString();
        private final TaskRegistration credential;
        private @Nullable ITaskResult<?> buffered;
        private boolean sent;

        private Attempt(TaskRegistration credential, boolean sent) {
            this.credential = credential;
            this.sent = sent;
        }
    }
}
