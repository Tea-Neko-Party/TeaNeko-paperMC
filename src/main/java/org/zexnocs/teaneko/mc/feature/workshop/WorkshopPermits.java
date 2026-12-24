package org.zexnocs.teaneko.mc.feature.workshop;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 只给实际可能建盆的区块预写开放标记。异常退出后，相邻区块必须等该区块的实物核对完成。
 * 每个区块至多有一笔标记写入，关闭和再预热按最新意向衔接。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopPermits implements AutoCloseable {
    private final WorkshopStore store;
    private final WorkshopPlots plots;
    private final ILogger logger;
    private final String run = UUID.randomUUID().toString();
    private final Map<WorkshopArea, Window> windows = new ConcurrentHashMap<>();
    private volatile boolean closed;

    WorkshopPermits(WorkshopStore store, WorkshopPlots plots, ILogger logger) {
        this.store = store;
        this.plots = plots;
        this.logger = logger;
    }

    /** 目录初始化结束前调用，此时不能放置。 */
    void restore(Map<String, String> grants) {
        grants.forEach((key, value) -> {
            var area = WorkshopArea.parse(key);
            var window = new Window();
            window.marker = value;
            window.recovery = true;
            plots.hold(area);
            windows.put(area, window);
        });
    }

    /** 在已加载的目标区域发起预热。读取邻区块占位不用给邻区块写开放标记。 */
    void warm(WorkshopArea area) {
        while (!closed) {
            var window = windows.computeIfAbsent(area, ignored -> new Window());
            synchronized (window) {
                if (closed) {
                    windows.remove(area, window);
                    return;
                }
                if (windows.get(area) != window) {
                    // 上一次卸载的回执刚收走旧窗口。本次预热只登记到仍在目录中的窗口。
                    continue;
                }
                window.wanted = true;
            }
            reconcile(area, window);
            return;
        }
    }

    boolean ready(WorkshopArea area) {
        var window = windows.get(area);
        if (window == null || closed) {
            return false;
        }
        synchronized (window) {
            return window.wanted && !window.writing && !window.failed && run.equals(window.marker);
        }
    }

    /** 放置确认和卸载同属本区块。许可随登记结果保留，异常中止不释放名额。 */
    WorkshopPlots.Admission reserve(FoliaBlockPosition position, WorkshopPlots.Claim claim) {
        var area = WorkshopArea.at(position);
        if (!claim.type().equals(WorkshopPlots.PLANTER)) {
            return plots.reserve(position, claim);
        }
        var window = windows.get(area);
        if (window == null) {
            return WorkshopPlots.Admission.RETRY;
        }
        synchronized (window) {
            if (windows.get(area) != window || !ready(area)) {
                return WorkshopPlots.Admission.RETRY;
            }
            var result = plots.reserve(position, claim);
            if (result == WorkshopPlots.Admission.ACCEPTED) {
                window.pending.add(claim.ticket());
            }
            return result;
        }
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

    void settled(WorkshopArea area, UUID ticket) {
        var window = windows.get(area);
        if (window != null) {
            synchronized (window) {
                window.pending.remove(ticket);
            }
            reconcile(area, window);
        }
    }

    void scanned(WorkshopArea area) {
        var window = windows.get(area);
        if (window != null) {
            synchronized (window) {
                window.scanned = true;
            }
            reconcile(area, window);
        }
    }

    void unload(WorkshopArea area) {
        var window = windows.get(area);
        if (window != null) {
            synchronized (window) {
                window.wanted = false;
            }
            reconcile(area, window);
        }
    }

    /** 快照与目标只在内存锁内决定。任何持久化或后续调度都在锁外执行。 */
    private void reconcile(WorkshopArea area, Window window) {
        String old;
        String next;
        synchronized (window) {
            if (closed || window.failed || window.writing || !window.pending.isEmpty()
                    || window.recovery && !window.scanned) {
                return;
            }
            old = window.marker;
            next = window.wanted ? run : null;
            if (Objects.equals(old, next)) {
                if (next == null) {
                    // 玩家手持盆经过的区块不应在卸载后一直占用许可目录。
                    windows.remove(area, window);
                }
                return;
            }
            window.writing = true;
        }
        store.grant(area.key(), old, next).whenComplete((ignored, error) -> {
            synchronized (window) {
                window.writing = false;
                if (error != null) {
                    window.failed = true;
                } else {
                    window.marker = next;
                    if (window.recovery) {
                        window.recovery = false;
                        plots.reconciled(area);
                    }
                }
            }
            if (error != null) {
                logger.error("猫猫工坊", "区块放置许可未确认，暂停在该处建盆：" + area, error);
            } else {
                reconcile(area, window);
            }
        });
    }

    @Override
    public void close() {
        closed = true;
        windows.clear();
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
        private boolean wanted;
        private boolean recovery;
        private boolean scanned;
        private boolean writing;
        private boolean failed;
    }
}
