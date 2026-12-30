package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseDeadlockException;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 只给实际可能建盆的区块预写开放标记。异常退出后，相邻区块必须等该区块的实物核对完成。
 * 每个区块至多有一笔标记写入，关闭和再预热按最新意向衔接。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class WorkshopPermits implements AutoCloseable {
    private final WorkshopStore store;
    private final WorkshopPlots plots;
    private final ILogger logger;
    private final Consumer<WorkshopArea> recovered;
    private final String run = UUID.randomUUID().toString();
    private final Map<WorkshopArea, Window> windows = new ConcurrentHashMap<>();
    private volatile boolean closed;

    WorkshopPermits(WorkshopStore store, WorkshopPlots plots, ILogger logger, Consumer<WorkshopArea> recovered) {
        this.store = store;
        this.plots = plots;
        this.logger = logger;
        this.recovered = recovered;
    }

    /** 目录初始化结束前调用，此时不能放置。 */
    void restore(Map<String, String> grants) {
        grants.forEach((key, value) -> {
            var area = WorkshopArea.parse(key);
            var window = new Window();
            window.marker = value;
            window.recovery = Recovery.WAITING;
            plots.hold(area);
            windows.put(area, window);
        });
    }

    /** 区块预热或卸载先取得准入。排空后保持原标记，留给下次加载核对。 */
    void demand(WorkshopArea area, boolean wanted) {
        if (closed || !wanted && !windows.containsKey(area)) {
            return;
        }
        var writer = store.writers().enter(wanted ? "许可预热" : "许可卸载", area.world());
        if (writer == null) {
            return;
        }
        try (writer) {
            while (!closed) {
                var window = wanted ? windows.computeIfAbsent(area, ignored -> new Window()) : windows.get(area);
                if (window == null) {
                    return;
                }
                synchronized (window) {
                    if (closed) {
                        windows.remove(area, window);
                        return;
                    }
                    if (windows.get(area) != window) {
                        // 上一次卸载的回执刚收走旧窗口。本次预热只登记到仍在目录中的窗口。
                        continue;
                    }
                    window.wanted = wanted;
                }
                reconcile(area, window, writer);
                return;
            }
        }
    }

    boolean ready(WorkshopArea area) {
        var window = windows.get(area);
        if (window == null || closed) {
            return false;
        }
        synchronized (window) {
            return window.wanted && !window.writing && !window.failed && window.recovery == Recovery.NONE
                    && run.equals(window.marker);
        }
    }

    /** 放置确认和卸载同属本区块。许可随登记结果保留，异常中止不释放名额。 */
    WorkshopPlots.Admission reserve(FoliaBlockPosition position, WorkshopPlots.Claim claim,
                                    WorkshopWriters.Lease writer) {
        var area = WorkshopArea.at(position);
        if (!PlanterTier.isPlanter(claim.type())) {
            return plots.reserve(position, claim);
        }
        var window = windows.get(area);
        if (window == null) {
            return WorkshopPlots.Admission.RETRY;
        }
        WorkshopPlots.Admission result;
        synchronized (window) {
            if (window.failed || window.recovery == Recovery.UNCOUNTED) {
                return WorkshopPlots.Admission.PAUSED;
            }
            if (windows.get(area) != window || !ready(area)) {
                return WorkshopPlots.Admission.RETRY;
            }
            result = plots.reserve(position, claim);
            if (result == WorkshopPlots.Admission.ACCEPTED) {
                window.pending.add(claim.ticket());
            }
        }
        if (result == WorkshopPlots.Admission.RETRY) {
            // 释放本区块锁后再查看相邻旧许可。只续办已核对的恢复，不给邻区块新开许可。
            for (var key : area.neighborhood()) {
                var neighbor = windows.get(key);
                if (neighbor == null) {
                    continue;
                }
                synchronized (neighbor) {
                    if (neighbor.recovery == Recovery.NONE || neighbor.recovery == Recovery.WAITING) {
                        continue;
                    }
                    if (neighbor.failed || neighbor.recovery == Recovery.UNCOUNTED) {
                        return WorkshopPlots.Admission.PAUSED;
                    }
                }
                reconcile(key, neighbor, writer);
            }
        }
        return result;
    }

    /** 锚点可证明的首次登记在异步写库结束前也算在途。 */
    void restoring(WorkshopArea area, UUID ticket) {
        var window = windows.get(area);
        if (window != null) {
            synchronized (window) {
                window.pending.add(ticket);
            }
        }
    }

    void settled(WorkshopArea area, UUID ticket, WorkshopWriters.Lease writer) {
        var window = windows.get(area);
        if (window != null) {
            synchronized (window) {
                window.pending.remove(ticket);
            }
            reconcile(area, window, writer);
        }
    }

    /**
     * 重扫开始时先撤回上次的核对结论，避免异步回执在读取区块字段期间提前解除保护。
     *
     * @param area 现场所在区块
     * @return 本次核对标识，无旧许可时无需反查
     */
    @Nullable UUID beginScan(WorkshopArea area) {
        var window = windows.get(area);
        if (window == null) {
            return null;
        }
        synchronized (window) {
            if (closed || windows.get(area) != window || window.recovery == Recovery.NONE) {
                return null;
            }
            window.recovery = Recovery.WAITING;
            window.scan = UUID.randomUUID();
            return window.scan;
        }
    }

    /** 只采纳本窗最后一次完整核对。预热、卸载和邻区点击均不能替未计入的盆补签。 */
    void scanned(WorkshopArea area, UUID scan, boolean accounted, WorkshopWriters.Lease writer) {
        var window = windows.get(area);
        if (window == null) {
            return;
        }
        synchronized (window) {
            if (!scan.equals(window.scan)) {
                return;
            }
            window.scan = null;
            window.recovery = accounted ? Recovery.VERIFIED : Recovery.UNCOUNTED;
        }
        reconcile(area, window, writer);
    }

    /** 快照与目标只在内存锁内决定。任何持久化或后续调度都在锁外执行。 */
    private void reconcile(WorkshopArea area, Window window, WorkshopWriters.Lease parent) {
        String old;
        String next;
        boolean released;
        synchronized (window) {
            if (closed || windows.get(area) != window || window.failed || window.writing || !window.pending.isEmpty()
                    || window.recovery == Recovery.WAITING || window.recovery == Recovery.UNCOUNTED) {
                return;
            }
            old = window.marker;
            // 旧许可先换成本轮标记。即使核对期间没有建盆需求，也不能让在途删除先抹掉重启证据。
            released = window.recovery == Recovery.VERIFIED && run.equals(old);
            if (released) {
                window.recovery = Recovery.NONE;
                plots.reconciled(area);
            }
            next = window.wanted || window.recovery == Recovery.VERIFIED ? run : null;
            window.writing = !Objects.equals(old, next);
            if (!window.writing && next == null) {
                // 玩家手持盆经过的区块不应在卸载后一直占用许可目录。
                windows.remove(area, window);
            }
        }
        if (released) {
            // 旧许可换代可能晚于启动补扫，在锁外通知附近仍待核限的旧壳。
            recovered.accept(area);
        }
        if (Objects.equals(old, next)) {
            return;
        }
        var writer = parent.child("区块许可 " + area.key(), area.world());
        CompletionStage<Void> write;
        try {
            write = store.grant(area.key(), old, next);
        } catch (RuntimeException failure) {
            write = CompletableFuture.failedStage(failure);
        }
        write.handle((ignored, error) -> {
            boolean rolledBack = error instanceof DatabaseDeadlockException
                    || error instanceof CompletionException && error.getCause() instanceof DatabaseDeadlockException;
            synchronized (window) {
                if (closed || windows.get(area) != window) {
                    throw new IllegalStateException("放置许可写入期间窗口已关闭：" + area, error);
                }
                window.writing = false;
                if (error != null) {
                    // 已知整笔回滚时旧标记仍有效。等待下一次真实需求，避免在失败回调中循环发起写入。
                    window.failed = !rolledBack;
                    if (rolledBack && !window.wanted && old == null) {
                        windows.remove(area, window);
                    }
                } else {
                    // 这里只确认实际写入。是否可解除保护由锁内重新检查最新核对和在途票据后决定。
                    window.marker = next;
                }
            }
            if (rolledBack) {
                logger.warn("猫猫工坊", "区块放置许可因死锁回滚，下次核对时重新申请：" + area);
            } else if (error != null) {
                logger.error("猫猫工坊", "区块放置许可未确认，暂停在该处建盆：" + area, error);
                throw new CompletionException(error);
            } else {
                reconcile(area, window, writer);
            }
            return null;
        }).whenComplete((ignored, failure) -> {
            if (failure == null) {
                writer.close();
            } else {
                writer.fail(failure);
            }
        });
    }

    @Override
    public void close() {
        closed = true;
        windows.clear();
    }

    /**
     * 旧许可的现场核对进度。已扫描但有漏计的实物时，等待实际修复后再扫描。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private enum Recovery {
        NONE, WAITING, UNCOUNTED, VERIFIED
    }

    /**
     * 本区块在途登记和开放标记的串行状态。旧标记必须先核对，再切换到本次启动代号。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class Window {
        private final Set<UUID> pending = new HashSet<>();
        private @Nullable String marker;
        private @Nullable UUID scan;
        private boolean wanted;
        private Recovery recovery = Recovery.NONE;
        private boolean writing;
        private boolean failed;
    }
}
