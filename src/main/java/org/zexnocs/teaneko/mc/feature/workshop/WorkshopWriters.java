package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;

/**
 * 同一个运行代的写者登记簿。入队之前取票，真实写者和必要的续办全部退出后退票。
 * 停服关闭新根票和改槽认领，已受理的站点写者仍可在退票前原子交接子票。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.12.0
 */
final class WorkshopWriters implements AutoCloseable {
    private final Registry registry = new Registry();
    private final Semaphore admissions = new Semaphore(1024);

    /**
     * 普通提交、同号观察和拆机返还共用名额，为已认领的后像、结案及区块任务保留执行队列空间。
     *
     * @param work 包含验权、入队和真实退票的全过程
     * @return 不可取消写者的观察阶段，未获名额时为空
     */
    <T> @Nullable CompletionStage<T> admit(Supplier<CompletionStage<T>> work) {
        if (!admissions.tryAcquire()) {
            return null;
        }
        try {
            return work.get().whenComplete((ignored, failure) -> admissions.release())
                    .toCompletableFuture().minimalCompletionStage();
        } catch (RuntimeException | Error failure) {
            admissions.release();
            throw failure;
        }
    }

    /** 进入根写者与停服关闭准入在同一临界区内仲裁。 */
    @Nullable Lease enter(String kind, UUID id) {
        synchronized (registry) {
            return registry.accepting ? new Lease(registry, kind, id) : null;
        }
    }

    /** 最后一次验权后与停止认领使用同一把锁。 */
    boolean accepting() {
        synchronized (registry) {
            return registry.accepting;
        }
    }

    /** 已有终态但原生端点未正常释放时，保留真实回执，同时阻止排空签认。 */
    void fault(UUID operation, Throwable failure) {
        synchronized (registry) {
            registry.stop("交付收尾/" + operation, failure);
        }
        registry.completeIfEmpty();
    }

    /** 同步关闭新写入，返回独立观察阶段，取消观察不会提前解锁已受理任务。 */
    CompletionStage<Void> drain() {
        synchronized (registry) {
            registry.accepting = false;
        }
        registry.completeIfEmpty();
        return registry.drained.minimalCompletionStage();
    }

    /** 提前失效时不能把被迫退出当作已排空。正常排空与被迫关闭只能有一个最终结果。 */
    @Override
    public void close() {
        String remaining;
        synchronized (registry) {
            if (registry.resolved) {
                return;
            }
            registry.accepting = false;
            registry.resolved = true;
            remaining = registry.active.values().toString();
            registry.active.clear();
        }
        registry.drained.completeExceptionally(new IllegalStateException(
                "工坊在排空确认前失效，未退出写者：" + remaining));
    }

    /**
     * 仅保留独立票号和诊断信息，不长期持有实际任务或业务回调。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Registry {
        private final Map<Long, String> active = new LinkedHashMap<>();
        private final CompletableFuture<Void> drained = new CompletableFuture<>();
        private long next;
        private boolean accepting = true;
        private boolean resolved;
        private @Nullable Throwable failure;

        /** 持锁记录首个故障。已经取得改槽权的其他写者仍然要按原票退出。 */
        void stop(String label, Throwable cause) {
            accepting = false;
            if (failure == null) {
                failure = new IllegalStateException("工坊写入没有安全结束：" + label, cause);
            }
        }

        /** 锁内选出唯一结论，锁外通知引导，确保续行不会与退票相互等待。 */
        void completeIfEmpty() {
            Throwable cause;
            synchronized (this) {
                if (accepting || !active.isEmpty() || resolved) {
                    return;
                }
                resolved = true;
                cause = failure;
            }
            if (cause == null) {
                drained.complete(null);
            } else {
                drained.completeExceptionally(cause);
            }
        }
    }

    /**
     * 写者的所有权凭据。重复关闭没有副作用，不能从已经退还的票派生任务。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    static final class Lease implements AutoCloseable {
        private final Registry registry;
        private final long ticket;

        private Lease(Registry registry, String kind, UUID id) {
            this.registry = registry;
            this.ticket = ++registry.next;
            registry.active.put(ticket, kind + "/" + id);
        }

        /** 已经开始的业务才可使用子票续办，根票退出与登记子票互斥。 */
        Lease child(String kind, UUID id) {
            synchronized (registry) {
                if (!registry.active.containsKey(ticket)) {
                    throw new IllegalStateException("工坊写者已退出，无法续办：" + kind + "/" + id);
                }
                return new Lease(registry, kind, id);
            }
        }

        /** 保留首个未能确认的写入及其编号。其他在途写者仍需结束。 */
        void fail(Throwable cause) {
            synchronized (registry) {
                var label = registry.active.remove(ticket);
                if (label == null) {
                    return;
                }
                registry.stop(label, cause);
            }
            registry.completeIfEmpty();
        }

        /** 当前写者和回调已退出，已登记子票仍独立计入排空。 */
        @Override
        public void close() {
            synchronized (registry) {
                if (registry.active.remove(ticket) == null) {
                    return;
                }
            }
            registry.completeIfEmpty();
        }
    }
}
