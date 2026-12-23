package org.zexnocs.teaneko.core.framework.lifecycle;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * 先认领一次注册，再在锁外构建实例。关闭可以撤回未发布的实例，无需等待扩展回调。
 * 已发布值可并发读取。包含资源的实例由登记方提供释放动作，普通快照只需撤销引用。
 *
 * @param <T> 完整构建后才对外可见的实例
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class RegistrationSlot<T> implements AutoCloseable {
    private final String name;
    private final @Nullable Consumer<T> release;
    private volatile @Nullable T current;
    private @Nullable Object borrowedOwner;
    private boolean changing;
    private boolean cancelled;

    /** @param name 快照所属的组件名称 */
    public RegistrationSlot(String name) {
        this(name, null);
    }

    /**
     * @param name 登记的组件名称
     * @param release 已发布或在构建中被撤回的完整实例的释放动作
     */
    public RegistrationSlot(String name, @Nullable Consumer<T> release) {
        this.name = name;
        this.release = release;
    }

    /**
     * @param factory 首次登记的构建逻辑，构建失败时由它释放尚未交付的资源
     * @throws IllegalStateException 已登记、重复进入或构建期间关闭
     */
    public void register(Supplier<T> factory) {
        publish(factory, null, false);
    }

    /**
     * 创建独占资源后完成外部注册。外部注册失败或被撤回时，一并释放已经创建的实例。
     *
     * @param factory 构建本轮实例
     * @param bind 在发布前注册监听或启动恢复
     * @throws IllegalStateException 已登记、重复进入或构建期间关闭
     */
    public void register(Supplier<T> factory, Consumer<T> bind) {
        publish(factory, bind, false);
    }

    /**
     * 替换无需释放资源的快照。构建失败保留原快照，关闭则撤回整个登记。
     *
     * @param factory 新快照的构建逻辑
     * @throws IllegalStateException 有独占资源、重复进入或构建期间关闭
     */
    public void refresh(Supplier<T> factory) {
        if (release != null) {
            throw new IllegalStateException(name + " 需要先释放原实例才能重新登记。");
        }
        publish(factory, null, true);
    }

    /**
     * 为仍需静态调用的兼容入口替换借用的服务。撤销按本次登记身份判断，
     * 即使两个容器注入同一实例，较早关闭的容器也不能清空新绑定。
     *
     * @param value 由外部容器持有的服务
     * @return 仅撤销本次登记的幂等操作，不负责关闭服务
     * @throws IllegalStateException 当前登记管理自有资源或正在切换
     */
    public synchronized Runnable bindBorrowed(T value) {
        if (release != null || changing) {
            throw new IllegalStateException(name + " 正在切换或管理自有资源，无法替换为借用实例。");
        }
        Objects.requireNonNull(value, name + " 不能绑定空实例。");
        var owner = new Object();
        borrowedOwner = owner;
        current = value;
        return () -> {
            synchronized (this) {
                if (borrowedOwner == owner) {
                    borrowedOwner = null;
                    current = null;
                }
            }
        };
    }

    /** 扩展回调不能在同一登记尚未结束时开始新一轮构建。 */
    private void publish(Supplier<T> factory, @Nullable Consumer<T> bind, boolean replace) {
        synchronized (this) {
            if (changing || (!replace && current != null)) {
                throw new IllegalStateException(name + " 已登记或正在切换生命周期。");
            }
            changing = true;
            cancelled = false;
        }
        T next = null;
        try {
            next = Objects.requireNonNull(factory.get(), name + " 未提供登记实例。");
            if (bind != null) {
                checkPending();
                bind.accept(next);
            }
            synchronized (this) {
                if (!cancelled) {
                    borrowedOwner = null;
                    current = next;
                    changing = false;
                    return;
                }
            }
            throw new IllegalStateException(name + " 在登记期间已关闭。");
        } catch (RuntimeException | Error failure) {
            if (next != null && release != null) {
                try {
                    release.accept(next);
                } catch (RuntimeException | Error cleanup) {
                    if (cleanup != failure) {
                        failure.addSuppressed(cleanup);
                    }
                }
            }
            synchronized (this) {
                changing = false;
            }
            throw failure;
        }
    }

    /** 在多阶段注册中，再次调用外部服务前确认登记没有被撤销。 */
    public synchronized void checkPending() {
        if (!changing || cancelled) {
            throw new IllegalStateException(name + " 已停止登记。");
        }
    }

    /** @return 当前已发布实例，尚未就绪或已关闭时为空 */
    public @Nullable T current() {
        return current;
    }

    /**
     * @return 当前可用的实例
     * @throws IllegalStateException 尚未完成初始化或已经关闭
     */
    public T requireReady() {
        T value = current;
        if (value == null) {
            throw new IllegalStateException(name + " 尚未初始化或已经关闭。");
        }
        return value;
    }

    /** 先撤销读取入口。构建中的实例由原登记流程收尾，释放回调不持有登记锁。 */
    @Override
    public void close() {
        T value;
        synchronized (this) {
            cancelled = true;
            value = current;
            borrowedOwner = null;
            current = null;
            if (value == null || release == null) {
                return;
            }
            changing = true;
        }
        try {
            release.accept(value);
        } finally {
            synchronized (this) {
                changing = false;
            }
        }
    }
}
