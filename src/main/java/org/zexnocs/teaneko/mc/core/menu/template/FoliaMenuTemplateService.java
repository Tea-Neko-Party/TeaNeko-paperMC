package org.zexnocs.teaneko.mc.core.menu.template;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.CallbackRegistry;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 串行读写插件数据目录下的菜单 JSON，并在完整校验后原子发布内存快照。
 * 文件任务使用 Folia Async，目录监听使用本服务管理的虚拟线程；查询和补全只读内存。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 550, dependsOn = FoliaExecutionService.class)
public final class FoliaMenuTemplateService implements ITeaNekoInitializer {
    private final FoliaExecutionService execution;
    private volatile @Nullable RuntimeState runtime;

    /** @param execution 文件任务所属的异步执行服务 */
    public FoliaMenuTemplateService(FoliaExecutionService execution) {
        this.execution = Objects.requireNonNull(execution, "模板执行服务不能为空。");
    }

    /**
     * 在 Global Region 发布生命周期状态，目录创建和首次读取随后异步执行。
     *
     * @param plugin 当前插件
     */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (runtime != null) {
            throw new IllegalStateException("菜单模板服务已经初始化。");
        }
        var state = new RuntimeState(plugin.getDataFolder().toPath().resolve("menus")
                .toAbsolutePath().normalize(), plugin.getLogger());
        runtime = state;
        reload(state).whenComplete((ignored, failure) -> {
            if (failure != null && runtime == state) {
                state.logger.log(Level.WARNING, "菜单模板首次加载失败，请修正文件后显式重载。",
                        TaskFuture.unwrapException(failure));
            }
        });
    }

    /** @return 首次加载或恢复的完成阶段；已有可用快照时失败重载不会撤销就绪状态 */
    public synchronized CompletionStage<Void> ready() {
        RuntimeState state = requireRunning();
        return state.snapshot == null ? state.ready : ScopedStage.from(CompletableFuture.completedStage(null));
    }

    /**
     * @param id 模板标识
     * @return 已发布快照中的模板
     * @throws IllegalStateException 尚未成功加载目录时抛出
     */
    public Optional<FoliaMenuTemplate> find(String id) {
        FoliaMenuTemplate.validateId(id);
        return Optional.ofNullable(snapshot().templates().get(id));
    }

    /** @return 已发布模板标识的有序不可变副本 */
    public List<String> ids() {
        return snapshot().ids();
    }

    /**
     * 重新读取全部模板，任一文件错误都保留原完整快照。首次失败可通过此入口恢复。
     *
     * @return 文件读取、快照发布和变更通知的完成阶段
     */
    public CompletionStage<Void> reload() {
        return reload(requireRunning());
    }

    /** 目录监听也携带原生命周期，旧监听不能在服务重新启用后提交新一代的重载。 */
    private CompletionStage<Void> reload(RuntimeState state) {
        boolean firstSnapshot = state.snapshot == null;
        CompletionStage<Void> result = submit(state, () -> {
            ensureWatcher(state);
            publish(state, FoliaMenuTemplateFiles.readAll(state.directory));
        });
        if (firstSnapshot) {
            state.ready = result;
        }
        return result;
    }

    /**
     * 按编辑开始时的快照检查磁盘版本，再用同目录原子替换保存。无原模板时仅允许新建。
     * 外部程序同时写文件无法获得跨进程事务；本服务会检测读取时已发生的外部修改。
     *
     * @param template 已校验的完整模板
     * @param expected 编辑开始时读取的原模板；新建时为空
     * @return 持久化及内存发布完成阶段，冲突时异常结束且不覆盖文件
     */
    public CompletionStage<Void> save(FoliaMenuTemplate template, @Nullable FoliaMenuTemplate expected) {
        Objects.requireNonNull(template, "待保存模板不能为空。");
        if (expected != null && !template.id().equals(expected.id())) {
            throw new IllegalArgumentException("不能用其他模板的快照覆盖当前模板。");
        }
        RuntimeState state = requireRunning();
        if (state.notifying.orElse(Set.of()).contains(template.id())) {
            return CompletableFuture.failedStage(
                    new IllegalStateException("模板变更回调不能循环写入上游模板：" + template.id()));
        }
        return submit(state, () -> {
            Snapshot previous = state.snapshot;
            if (previous == null) {
                throw new IllegalStateException("模板目录尚未完成首次加载。");
            }
            FoliaMenuTemplateFiles.save(state.directory, template, expected, () -> requireCurrent(state));
            var next = new HashMap<>(previous.templates());
            next.put(template.id(), template);
            publish(state, next);
        });
    }

    /**
     * 监听已发布模板的新增、修改与删除。回调在文件异步域执行，应只安排响应式刷新。
     *
     * @param listener 接收发生变化的模板 ID，不得阻塞等待玩家任务
     * @return 只注销本次订阅的幂等句柄
     * @throws IllegalStateException 相同监听器实例仍在订阅或服务已经停止
     */
    public AutoCloseable onReload(Consumer<Set<String>> listener) {
        Objects.requireNonNull(listener, "模板变更监听器不能为空。");
        return requireRunning().listeners.register(listener)
                .orElseThrow(() -> new IllegalStateException("模板变更监听器已注册。"));
    }

    /**
     * 停止监听、取消尚未开始的任务并结束对外观察阶段。已经开始的文件任务自行释放流和临时文件。
     */
    @Override
    public void close() {
        RuntimeState state;
        synchronized (this) {
            state = runtime;
            runtime = null;
        }
        if (state == null) {
            return;
        }
        state.queue.close();
        state.listeners.close();
        state.work.close();
        WatchService watcher = state.watcher;
        if (watcher != null) {
            try {
                watcher.close();
            } catch (IOException exception) {
                state.logger.log(Level.WARNING, "关闭菜单模板目录监听失败。", exception);
            }
        }
        Thread thread = state.watchThread;
        if (thread != null) {
            thread.interrupt();
        }
    }

    /** 提交到同一串行队列，调用方取消观察不会提前放行下一次文件写入。 */
    private CompletionStage<Void> submit(RuntimeState state, IFileOperation operation) {
        Runnable action = () -> {
            requireCurrent(state);
            try {
                operation.run();
            } catch (IOException exception) {
                throw new UncheckedIOException("读写菜单模板文件失败。", exception);
            }
        };
        // 队列只提供观察权，服务关闭时由本轮运行状态撤回尚未执行的文件调度。
        return state.queue.submit("files", () -> state.work.track(execution.runAsync(action)));
    }

    /** 在文件异步域按需创建目录和监听器，初始化失败时释放未转移的监听资源。 */
    private void ensureWatcher(RuntimeState state) throws IOException {
        if (state.watcher != null) {
            return;
        }
        Files.createDirectories(state.directory);
        WatchService watcher = state.directory.getFileSystem().newWatchService();
        boolean transferred = false;
        try {
            state.directory.register(watcher, StandardWatchEventKinds.ENTRY_CREATE,
                    StandardWatchEventKinds.ENTRY_MODIFY, StandardWatchEventKinds.ENTRY_DELETE);
            synchronized (this) {
                requireCurrent(state);
                state.watcher = watcher;
                state.watchThread = Thread.ofVirtual().name("teaneko-menu-templates").unstarted(() -> watch(state));
                state.watchThread.start();
                transferred = true;
            }
        } finally {
            if (!transferred) {
                watcher.close();
            }
        }
    }

    /** 目录事件只安排异步重载，实际读取与保存仍在同一队列中仲裁。 */
    private void watch(RuntimeState state) {
        try {
            while (runtime == state) {
                var key = Objects.requireNonNull(state.watcher).take();
                boolean changed = key.pollEvents().stream().anyMatch(event ->
                        event.kind() == StandardWatchEventKinds.OVERFLOW
                                || event.context() instanceof Path path
                                && path.getFileName().toString().endsWith(".json"));
                if (!key.reset()) {
                    if (runtime == state) {
                        state.logger.warning("菜单模板目录监听已经失效，请重启模板服务。");
                    }
                    return;
                }
                if (changed && runtime == state) {
                    reload(state).whenComplete((ignored, failure) -> {
                        if (failure != null && runtime == state) {
                            state.logger.log(Level.WARNING, "菜单模板热重载失败，保留上个完整版本。",
                                    TaskFuture.unwrapException(failure));
                        }
                    });
                }
            }
        } catch (ClosedWatchServiceException exception) {
            if (runtime == state) {
                state.logger.log(Level.WARNING, "菜单模板目录监听意外关闭。", exception);
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            if (runtime == state) {
                state.logger.log(Level.WARNING, "菜单模板目录监听意外中断。", exception);
            }
        } catch (RuntimeException exception) {
            if (runtime == state) {
                state.logger.log(Level.WARNING, "菜单模板目录监听失败。", exception);
            }
        }
    }

    /** 完整构造后发布，订阅者失败不撤销已经持久化并发布的模板版本。 */
    private void publish(RuntimeState state, Map<String, FoliaMenuTemplate> templates) {
        var next = new Snapshot(Map.copyOf(templates), templates.keySet().stream().sorted().toList());
        Set<String> changed = new HashSet<>(next.ids());
        Snapshot previous = state.snapshot;
        if (previous != null) {
            changed.addAll(previous.ids());
            changed.removeIf(id -> Objects.equals(previous.templates().get(id), next.templates().get(id)));
        }
        synchronized (this) {
            requireCurrent(state);
            state.snapshot = next;
        }
        if (!changed.isEmpty()) {
            Set<String> event = Set.copyOf(changed);
            changed.addAll(state.notifying.orElse(Set.of()));
            state.notifying.where(Set.copyOf(changed)).run(() -> state.listeners.dispatch(listener -> {
                if (runtime != state) {
                    return;
                }
                try {
                    listener.accept(event);
                } catch (RuntimeException exception) {
                    state.logger.log(Level.WARNING, "菜单模板变更订阅者处理失败。", exception);
                }
            }));
        }
    }

    /** @return 当前已发布的完整快照 */
    private Snapshot snapshot() {
        Snapshot snapshot = requireRunning().snapshot;
        if (snapshot == null) {
            throw new IllegalStateException("菜单模板目录尚未完成首次加载，请等待或修复后显式重载。");
        }
        return snapshot;
    }

    /** @return 当前可接收任务的生命周期 */
    private RuntimeState requireRunning() {
        RuntimeState state = runtime;
        if (state == null) {
            throw new IllegalStateException("菜单模板服务尚未启动或已经关闭。");
        }
        return state;
    }

    /** 拒绝前一生命周期在重启后继续提交文件或发布缓存。 */
    private void requireCurrent(RuntimeState state) {
        if (runtime != state) {
            throw new CancellationException("菜单模板操作所属生命周期已经结束。");
        }
    }

    /**
     * 文件任务的受检异常边界，由异步提交入口映射为可观察的失败阶段。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @FunctionalInterface
    private interface IFileOperation {
        /** @throws IOException 文件创建、读取、替换或关闭失败时抛出 */
        void run() throws IOException;
    }

    /**
     * 在同一文件任务中冻结模板表和有序标识，补全回调无需重新排序。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Snapshot(Map<String, FoliaMenuTemplate> templates, List<String> ids) {
    }

    /**
     * 一次启用拥有的队列、监听资源、缓存与文件任务。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class RuntimeState {
        private final Path directory;
        private final Logger logger;
        private final KeyedStageQueue<String> queue = new KeyedStageQueue<>();
        private final StageScope work = new StageScope();
        private final CallbackRegistry<Consumer<Set<String>>> listeners = new CallbackRegistry<>();
        private final TaskScope<Set<String>> notifying = new TaskScope<>();
        private volatile @Nullable Snapshot snapshot;
        // initialize 持锁写入首次加载阶段，ready() 读取时不会取得尚未绑定的占位阶段。
        private volatile CompletionStage<Void> ready;
        private volatile @Nullable WatchService watcher;
        private volatile @Nullable Thread watchThread;

        private RuntimeState(Path directory, Logger logger) {
            this.directory = directory;
            this.logger = logger;
        }
    }
}
