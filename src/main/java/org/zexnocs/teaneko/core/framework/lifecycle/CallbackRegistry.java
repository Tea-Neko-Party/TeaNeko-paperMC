package org.zexnocs.teaneko.core.framework.lifecycle;

import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * 按实例登记参与同一批次的回调对象。写入时发布新快照，派发期间不持锁。
 * 新登记从下一轮生效，注销后当前快照也会跳过尚未开始的回调。
 *
 * @param <T> 由调用方持有和释放的回调对象
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class CallbackRegistry<T> implements AutoCloseable {
    private List<Entry<T>> entries = List.of();
    private boolean dispatching;
    private boolean closed;

    /**
     * @param callback 本次要登记的实例
     * @return 仅能注销本次登记的句柄，同一实例已登记时为空
     * @throws IllegalStateException 注册表已经关闭
     */
    public synchronized Optional<AutoCloseable> register(T callback) {
        Objects.requireNonNull(callback, "回调对象不能为空。");
        if (closed) {
            throw new IllegalStateException("回调注册表已经关闭。");
        }
        for (var entry : entries) {
            if (entry.callback == callback) {
                return Optional.empty();
            }
        }
        var entry = new Entry<>(callback);
        var next = new ArrayList<>(entries);
        next.add(entry);
        entries = List.copyOf(next);
        return Optional.of(() -> retire(entry));
    }

    /** @param callback 已经结束生命周期的回调对象 */
    public synchronized void remove(T callback) {
        for (var entry : entries) {
            if (entry.callback == callback) {
                retire(entry);
                return;
            }
        }
    }

    private synchronized void retire(Entry<T> entry) {
        if (entry.callback != null) {
            entry.callback = null;
            var next = new ArrayList<>(entries);
            next.remove(entry);
            entries = List.copyOf(next);
        }
    }

    /**
     * @param action 本轮对每个有效登记执行的操作
     * @throws IllegalStateException 前一轮尚未退出，不能重入或并行派发
     */
    public void dispatch(Consumer<? super T> action) {
        List<Entry<T>> snapshot;
        synchronized (this) {
            if (closed) {
                return;
            }
            if (dispatching) {
                throw new IllegalStateException("上一轮回调尚未结束，不能重复派发。");
            }
            dispatching = true;
            snapshot = entries;
        }
        try {
            for (var entry : snapshot) {
                var callback = entry.callback;
                if (callback != null) {
                    action.accept(callback);
                }
            }
        } finally {
            synchronized (this) {
                dispatching = false;
            }
        }
    }

    /** 停止接收和派发，不关闭借用的回调对象。 */
    @Override
    public synchronized void close() {
        closed = true;
        for (var entry : entries) {
            entry.callback = null;
        }
        entries = List.of();
    }

    /**
     * 注销后释放对回调的引用，旧句柄不能影响新一轮登记。
     *
     * @param <T> 回调对象类型
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Entry<T> {
        private volatile @Nullable T callback;

        private Entry(T callback) {
            this.callback = callback;
        }
    }
}
