package org.zexnocs.teaneko.core.reload;

import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.reload.api.IReloadable;
import org.zexnocs.teaneko.core.reload.interfaces.IReloadService;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.*;

/**
 * 按优先级初始化和重载各模块，单个模块失败时仍允许后续显式恢复。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.2
 * @version MC-1.0.0
 */
@Service
public class ReloadService implements IReloadService, AutoCloseable {
    private static final Comparator<Registration> PRIORITY =
            Comparator.comparingInt(Registration::priority).reversed();

    private final IBeanScanner beanScanner;
    private final ILogger logger;
    private final Set<IReloadable> members = Collections.newSetFromMap(new IdentityHashMap<>());
    private List<Registration> published = List.of();
    private boolean initialized;
    private boolean inBatch;
    private volatile boolean closed;

    public ReloadService(IBeanScanner beanScanner, ILogger logger) {
        this.beanScanner = beanScanner;
        this.logger = logger;
    }

    /**
     * 等待容器完成单例创建后再发现组件，允许扩展构造器直接注入重载服务。
     * 首次初始化失败的容器组件仍参加显式重载。子上下文刷新不会重复初始化。
     */
    @EventListener(ContextRefreshedEvent.class)
    public void init() {
        synchronized (this) {
            if (initialized) {
                return;
            }
            beginBatch();
        }
        var claimed = new ArrayList<IReloadable>();
        var discovered = new ArrayList<Registration>();
        try {
            for (var component : beanScanner.getBeansOfType(IReloadable.class).values()) {
                synchronized (this) {
                    ensureOpen();
                    if (!members.add(component)) {
                        continue;
                    }
                }
                claimed.add(component);
                discovered.add(new Registration(component, component.getPriority()));
            }
            discovered.sort(PRIORITY);
            runBatch(discovered, true);
            synchronized (this) {
                if (closed) {
                    return;
                }
                publish(discovered);
                initialized = true;
            }
        } finally {
            synchronized (this) {
                if (!initialized) {
                    // 只撤销本轮发现的占位，保留回调中已独立完成的注册。
                    claimed.forEach(members::remove);
                }
                inBatch = false;
            }
        }
    }

    /** 先按实例认领，再在锁外初始化。失败的动态注册可以重试。 */
    @Override
    public void addReloadable(IReloadable reloadable) {
        Objects.requireNonNull(reloadable, "重载组件不能为空。");
        synchronized (this) {
            ensureOpen();
            if (!members.add(reloadable)) {
                throw new IllegalStateException("组件已注册或正在初始化：" + reloadable.getClass().getName());
            }
        }
        try {
            var registration = new Registration(reloadable, reloadable.getPriority());
            reloadable.init();
            synchronized (this) {
                publish(List.of(registration));
            }
        } catch (RuntimeException | Error failure) {
            synchronized (this) {
                members.remove(reloadable);
            }
            throw failure;
        }
    }

    /** 合并初始化期间加入的组件。优先级在锁外读取，同优先级保持登记顺序。 */
    private void publish(List<Registration> additions) {
        ensureOpen();
        var next = new ArrayList<>(published);
        next.addAll(additions);
        next.sort(PRIORITY);
        published = List.copyOf(next);
    }

    /** 本轮只处理开始时已经发布的组件，组件回调不能开启嵌套批次。 */
    @Override
    public void reloadAll() {
        List<Registration> batch;
        synchronized (this) {
            beginBatch();
            batch = published;
        }
        try {
            runBatch(batch, false);
        } finally {
            synchronized (this) {
                inBatch = false;
            }
        }
    }

    /** 回调在锁外运行。单个组件失败仍保留登记，以便显式重载时恢复。 */
    private void runBatch(List<Registration> batch, boolean initial) {
        for (var registration : batch) {
            if (closed) {
                return;
            }
            var component = registration.component();
            try {
                if (initial) {
                    component.init();
                } else {
                    component.reload();
                }
            } catch (RuntimeException failure) {
                String message = initial
                        ? "组件初始化失败：" + beanScanner.getBeanClass(component).getName()
                        : "组件重载失败：" + component.getClass().getName();
                logger.errorWithReport(getClass().getSimpleName(), message, failure);
            }
        }
    }

    private void beginBatch() {
        ensureOpen();
        if (inBatch) {
            throw new IllegalStateException("组件初始化或重载正在进行，不能重复进入。");
        }
        inBatch = true;
    }

    private void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("重载服务已经关闭。");
        }
    }

    /** 停止派发并释放登记，组件本身由创建它的容器或调用方关闭。 */
    @Override
    public synchronized void close() {
        closed = true;
        published = List.of();
        members.clear();
    }

    /**
     * 登记时固定组件优先级，发布快照时不再回调组件。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Registration(IReloadable component, int priority) {
    }
}
