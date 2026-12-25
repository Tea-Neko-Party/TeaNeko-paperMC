package org.zexnocs.folia.storage;

import java.time.Duration;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * 只接管正常停服调用点，异步等待真实业务排空。超时与 Global 续行争夺同一个终态，
 * 原版看门狗和 JVM 退出始终保留原来的双参数 halt 路径。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class FoliaStopGate implements AutoCloseable {
    private static final System.Logger LOGGER = System.getLogger(FoliaStopGate.class.getName());
    private final ScheduledThreadPoolExecutor timer = new ScheduledThreadPoolExecutor(1,
            Thread.ofPlatform().daemon().name("TeaNeko-Storage-Deadline").factory());
    private final AtomicReference<Phase> state = new AtomicReference<>(Phase.STARTING);
    private final AtomicReference<Throwable> fault = new AtomicReference<>();
    private final BooleanSupplier running;
    private final BooleanSupplier settled;
    private final Runnable halt;
    private final long timeout;
    private volatile Hooks hooks;
    private volatile ScheduledFuture<?> deadline;

    /**
     * 只有 DRAINING 允许已经受理的事务继续结案，HALTING 后任何通知都不得再次调用原版停服。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private enum Phase {
        STARTING, OPEN, DRAINING, HALTING, CLOSED
    }

    /**
     * 按本轮绑定的排空动作、唯一成功通知和 Global 续行。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Hooks(Supplier<? extends CompletionStage<Void>> drain, Runnable approved,
                         Function<Runnable, CompletionStage<Void>> global) {
        Hooks {
            Objects.requireNonNull(drain);
            Objects.requireNonNull(approved);
            Objects.requireNonNull(global);
        }
    }

    FoliaStopGate(BooleanSupplier running, BooleanSupplier settled, Runnable halt, Duration limit) {
        this.running = running;
        this.settled = settled;
        this.halt = halt;
        timeout = limit.toMillis();
        timer.setRemoveOnCancelPolicy(true);
        timer.setExecuteExistingDelayedTasksAfterShutdownPolicy(false);
    }

    /** 注册与第一次停服请求互斥。业务回调只在完成状态转换后调用。 */
    synchronized void register(Supplier<? extends CompletionStage<Void>> drain, Runnable approved,
                               Function<Runnable, CompletionStage<Void>> global) {
        if (state.get() != Phase.STARTING) {
            throw new IllegalStateException("停服接管已注册或当前运行代正在结束。");
        }
        hooks = new Hooks(drain, approved, global);
        state.set(Phase.OPEN);
    }

    boolean accepting() {
        return state.get() == Phase.OPEN && fault.get() == null;
    }

    boolean healthy() {
        var phase = state.get();
        return fault.get() == null && (phase == Phase.OPEN || phase == Phase.DRAINING);
    }

    /** 安装端点超时保护。到期只进入故障关机，不能按拒绝或成功自行解锁。 */
    ScheduledFuture<?> watch(Runnable overdue) {
        return timer.schedule(overdue, timeout, TimeUnit.MILLISECONDS);
    }

    /** 在调用线程立即关闭业务准入，排空工作不得阻塞当前执行域。 */
    void request() {
        Hooks active;
        synchronized (this) {
            if (state.compareAndSet(Phase.STARTING, Phase.HALTING)) {
                active = null;
            } else if (state.compareAndSet(Phase.OPEN, Phase.DRAINING)) {
                active = hooks;
                deadline = watch(() -> fail(new TimeoutException("停服排空或 Global 续行超过时限。")));
            } else {
                return;
            }
        }
        if (active == null) {
            halt.run();
            return;
        }
        try {
            active.drain().get().whenComplete((ignored, error) -> {
                if (error != null) {
                    fail(error);
                } else if (state.get() == Phase.DRAINING) {
                    resume(active);
                }
            });
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    /** 计时一直保留到 Global 真正开始续行，防止只完成排队却永远不运行。 */
    private void resume(Hooks active) {
        try {
            active.global().apply(() -> {
                if (state.get() != Phase.DRAINING) {
                    return;
                }
                if (!running.getAsBoolean() || !settled.getAsBoolean()) {
                    fail(new IllegalStateException("原版正在停服或仍有原生端点尚未结案。"));
                    return;
                }
                if (!state.compareAndSet(Phase.DRAINING, Phase.HALTING)) {
                    return;
                }
                deadline.cancel(false);
                try {
                    if (fault.get() == null) {
                        active.approved().run();
                    }
                } catch (Throwable failure) {
                    report(failure);
                } finally {
                    halt.run();
                }
            }).whenComplete((ignored, error) -> {
                if (error != null && state.get() == Phase.DRAINING) {
                    fail(error);
                }
            });
        } catch (Throwable failure) {
            fail(failure);
        }
    }

    /** 与成功回调互斥。失败不依赖已失效的 Global，不等待数据库或原生写者。 */
    void fail(Throwable failure) {
        Phase previous;
        synchronized (this) {
            previous = state.getAndUpdate(phase -> phase == Phase.CLOSED ? phase : Phase.HALTING);
        }
        if (previous == Phase.HALTING || previous == Phase.CLOSED) {
            if (!(failure instanceof TimeoutException)) {
                report(failure);
            }
            return;
        }
        report(failure);
        var pending = deadline;
        if (pending != null) {
            pending.cancel(false);
        }
        if (running.getAsBoolean()) {
            halt.run();
        }
    }

    private void report(Throwable failure) {
        if (fault.compareAndSet(null, failure)) {
            LOGGER.log(System.Logger.Level.ERROR, "Folia 原生存储保护失败，保留未决和物理证据。", failure);
        }
    }

    /** 单独停用插件不能解除引导持有的保护，不能再调用失效的插件。 */
    void disconnect() {
        if (healthy()) {
            fail(new IllegalStateException("插件在正常停服排空前断开了存储接管。"));
        }
        hooks = null;
    }

    /** 只在原版最终刷盘链结束后关闭独立计时器。 */
    @Override
    public synchronized void close() {
        state.set(Phase.CLOSED);
        hooks = null;
        timer.shutdownNow();
    }
}
