package org.zexnocs.teaneko.mc.core.execution;

import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 按不可变业务标识派发跨执行域的失效信号。通知不携带活对象，观察者自行切回所属执行域读取当前状态。
 * 每个订阅拥有独立的注销句柄，已取得通知快照的回调仍须复核自己的有效期。
 *
 * @param <K> 玩家或位置等不可变标识
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaChangeListeners<K> implements AutoCloseable {
    private final ConcurrentMap<K, CopyOnWriteArrayList<Runnable>> listeners = new ConcurrentHashMap<>();
    private boolean closed;

    /**
     * @param key 订阅的业务标识
     * @param callback 任意执行域可调用的非阻塞通知
     * @return 仅撤销本次登记的句柄
     * @throws CancellationException 该轮观察已经结束
     */
    public synchronized AutoCloseable watch(K key, Runnable callback) {
        Objects.requireNonNull(callback, "变更通知回调不能为空。");
        if (closed) {
            throw new CancellationException("变更通知已停止接收订阅。");
        }
        Runnable entry = () -> {
            try {
                callback.run();
            } catch (RuntimeException failure) {
                System.getLogger(FoliaChangeListeners.class.getName()).log(System.Logger.Level.WARNING,
                        "派发变更通知失败，继续通知其余观察者。", failure);
            }
        };
        listeners.compute(key, (ignored, previous) -> {
            var list = previous == null ? new CopyOnWriteArrayList<Runnable>() : previous;
            list.add(entry);
            return list;
        });
        return () -> listeners.computeIfPresent(key, (ignored, list) -> {
            list.remove(entry);
            return list.isEmpty() ? null : list;
        });
    }

    /** @param key 已完成变更的业务标识 */
    public void changed(K key) {
        var list = listeners.get(key);
        if (list != null) {
            list.forEach(Runnable::run);
        }
    }

    /** 共用目录整体变化时仅通知已订阅的观察者。 */
    public void changedAll() {
        listeners.values().forEach(list -> list.forEach(Runnable::run));
    }

    /** 先停止接收新订阅，再清空本轮登记。 */
    @Override
    public synchronized void close() {
        closed = true;
        listeners.clear();
    }
}
