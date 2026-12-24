package org.zexnocs.teaneko.mc.feature.workshop;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;

import java.util.List;
import java.util.concurrent.CancellationException;

/**
 * 初始化后一次性绑定观察者。普通变化脱离写队列再投递，观察者按最新快照重新读取；
 * 只有拆机前的同主关系清理在原操作内执行。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Service
final class WorkshopEvents implements AutoCloseable {
    private final FoliaExecutionService execution;
    private final FoliaBlockService blocks;
    private final WorkshopPresence presence;
    private final ILogger logger;
    private volatile List<IWorkshopObserver> observers = List.of();

    WorkshopEvents(FoliaExecutionService execution, FoliaBlockService blocks, WorkshopPresence presence, ILogger logger) {
        this.execution = execution;
        this.blocks = blocks;
        this.presence = presence;
        this.logger = logger;
    }

    void start(List<IWorkshopObserver> bound) {
        observers = List.copyOf(bound);
    }

    /** 启动流程已在异步域，先发布完成标记，再唤醒各自等待的目标。 */
    void scanned() {
        if (!presence.scanned()) {
            return;
        }
        var current = observers;
        if (current.isEmpty()) {
            throw new IllegalStateException("工坊观察者尚未绑定或已停止，不能开放机器。");
        }
        for (var observer : current) {
            observer.ready();
        }
        for (var ref : presence.activate()) {
            changed(ref, Change.LOADED);
        }
    }

    void removing(MachineRef ref, IWorkshopEdit edit) {
        var current = observers;
        if (current.isEmpty()) {
            throw new IllegalStateException("工坊关系观察者尚未绑定或已经停止，保留现场回收标记。");
        }
        for (var observer : current) {
            observer.removing(ref, edit);
        }
    }

    void changed(MachineRef ref, Change change) {
        var current = observers;
        if (!presence.active() || current.isEmpty()) {
            return;
        }
        execution.runAsync(() -> {
            if (current != observers) {
                return;
            }
            for (var observer : current) {
                try {
                    observer.changed(ref, change);
                } catch (RuntimeException failure) {
                    logger.error("猫猫工坊", "机器变化通知失败：" + ref + "，观察者 " + observer.getClass().getName(), failure);
                }
            }
            if (change == Change.LOADED || change == Change.UPDATED) {
                long epoch = presence.epoch(ref);
                if (epoch >= 0) {
                    execution.runAtBlock(ref.position(), block -> {
                        if (presence.epoch(ref) == epoch) {
                            blocks.find(block).filter(found -> found.instanceId().equals(ref.instanceId()))
                                    .ifPresent(found -> blocks.refreshView(block, found));
                        }
                    }).exceptionally(error -> {
                        if (current == observers && !(error instanceof CancellationException)
                                && !(error.getCause() instanceof CancellationException)) {
                            logger.error("猫猫工坊", "机器外观刷新失败：" + ref, error);
                        }
                        return null;
                    });
                }
            }
        }).exceptionally(error -> {
            if (current == observers) {
                logger.error("猫猫工坊", "投递已提交的机器变化失败：" + ref, error);
            }
            return null;
        });
    }

    @Override
    public void close() {
        observers = List.of();
    }
}
