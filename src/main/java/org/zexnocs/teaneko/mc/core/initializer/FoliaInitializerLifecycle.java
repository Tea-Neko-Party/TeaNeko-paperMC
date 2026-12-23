package org.zexnocs.teaneko.mc.core.initializer;

import org.bukkit.plugin.java.JavaPlugin;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.initializer.TeaNekoInitializerScanner.InitializerDefinition;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 拥有一次插件启停期间成功初始化的资源栈，并按依赖结果决定消费者是否启动。
 * 调用位于 Global 生命周期；Spring 上下文由外层处理器拥有，本组件仅管理初始化器资源。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
public final class FoliaInitializerLifecycle implements AutoCloseable {
    private final TeaNekoInitializerScanner scanner;
    private final List<InitializerDefinition> initialized = new ArrayList<>();
    private Logger logger = Logger.getLogger(FoliaInitializerLifecycle.class.getName());
    private volatile Phase phase = Phase.NEW;

    /**
     * 启动中收到关闭请求时，由持有资源栈的启动流程完成逆序清理。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private enum Phase {
        NEW, STARTING, STARTED, CLOSE_REQUESTED, CLOSED
    }

    /** @param scanner 发布完整依赖计划的扫描器 */
    public FoliaInitializerLifecycle(TeaNekoInitializerScanner scanner) {
        this.scanner = scanner;
    }

    /**
     * 执行完整依赖计划。可选依赖失败会跳过消费者，必须组件无法就绪则回滚已启动资源。
     * 初始化失败的组件也会立即释放部分资源，未被调用的消费者没有资源所有权。
     *
     * @param plugin 当前插件，供本次初始化调用借用
     * @throws IllegalStateException 重复启动、已关闭或必须组件无法就绪时抛出
     */
    public void start(JavaPlugin plugin) {
        synchronized (this) {
            if (phase != Phase.NEW) {
                throw new IllegalStateException("初始化器生命周期已经启动或结束。");
            }
            phase = Phase.STARTING;
        }
        int enabled;
        try {
            logger = plugin.getLogger();
            scanner.init();
            var definitions = scanner.getInitializerDefinitions();
            Set<Class<? extends ITeaNekoInitializer>> successful = new HashSet<>();
            logger.info("发现 " + definitions.size() + " 个初始化器，正在按依赖初始化。");
            for (var definition : definitions) {
                requireStarting();
                var unavailable = definition.dependencies().stream()
                        .filter(dependency -> !successful.contains(dependency))
                        .map(Class::getName).toList();
                if (!unavailable.isEmpty()) {
                    String message = "初始化器 " + definition.type().getName()
                            + " 的依赖未成功启用：" + unavailable;
                    if (definition.metadata().required()) {
                        throw new IllegalStateException(message);
                    }
                    logger.warning(message + "，已跳过该可选组件。");
                    continue;
                }
                try {
                    definition.initializer().initialize(plugin);
                } catch (Exception | Error failure) {
                    try {
                        definition.initializer().close();
                    } catch (Exception closeFailure) {
                        if (closeFailure != failure) {
                            failure.addSuppressed(closeFailure);
                        }
                    } catch (Error closeFailure) {
                        if (closeFailure != failure) {
                            closeFailure.addSuppressed(failure);
                        }
                        throw closeFailure;
                    }
                    if (failure instanceof Error error) {
                        throw error;
                    }
                    if (definition.metadata().required()) {
                        throw new IllegalStateException("必须初始化器 " + definition.type().getName()
                                + " 初始化失败。", failure);
                    }
                    logger.log(Level.SEVERE, "可选初始化器 " + definition.type().getName() + " 初始化失败。", failure);
                    continue;
                }
                successful.add(definition.type());
                initialized.add(definition);
            }
            synchronized (this) {
                requireStarting();
                enabled = initialized.size();
                phase = Phase.STARTED;
            }
        } catch (RuntimeException | Error failure) {
            synchronized (this) {
                phase = Phase.CLOSED;
            }
            try {
                releaseInitialized();
            } catch (Error closeFailure) {
                if (closeFailure != failure) {
                    failure.addSuppressed(closeFailure);
                }
            }
            throw failure;
        }
        logger.info("初始化完成，共启用 " + enabled + " 个初始化器。");
    }

    private void requireStarting() {
        if (phase == Phase.CLOSE_REQUESTED) {
            throw new IllegalStateException("启动过程中已请求关闭，终止后续初始化。");
        }
    }

    /**
     * 逆序释放实际启动成功的资源，重复关闭不重复调用扩展。
     * 单个关闭异常不会中断其他资源释放；严重错误在完成全部清理后继续传播。
     */
    @Override
    public void close() {
        synchronized (this) {
            if (phase == Phase.CLOSED || phase == Phase.CLOSE_REQUESTED) {
                return;
            }
            if (phase == Phase.STARTING) {
                phase = Phase.CLOSE_REQUESTED;
                return;
            }
            phase = Phase.CLOSED;
        }
        releaseInitialized();
    }

    /** 锁外逐一关闭成功启动的组件，即使单个组件关闭失败也继续清理。 */
    private void releaseInitialized() {
        Error fatal = null;
        while (!initialized.isEmpty()) {
            var definition = initialized.removeLast();
            try {
                definition.initializer().close();
            } catch (Exception failure) {
                logger.log(Level.SEVERE, "关闭初始化器 " + definition.type().getName() + " 失败。", failure);
            } catch (Error failure) {
                if (fatal == null) {
                    fatal = failure;
                } else if (fatal != failure) {
                    fatal.addSuppressed(failure);
                }
            }
        }
        if (fatal != null) {
            throw fatal;
        }
    }
}
