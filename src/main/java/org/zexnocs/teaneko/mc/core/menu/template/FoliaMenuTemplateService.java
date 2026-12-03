package org.zexnocs.teaneko.mc.core.menu.template;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.core.actuator.task.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 串行读写插件数据目录下的菜单 JSON，并在完整校验后原子发布内存快照。
 * 文件任务使用 Folia Async，目录监听使用本服务管理的虚拟线程；查询和补全只读内存。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 550, dependsOn = FoliaExecutionService.class)
public final class FoliaMenuTemplateService implements ITeaNekoInitializer {
    private final FoliaExecutionService execution;
    private final JsonMapper mapper = JsonMapper.builder()
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
            .build();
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
        state.ready = reload();
        state.ready.whenComplete((ignored, failure) -> {
            if (failure != null && runtime == state) {
                state.logger.log(Level.WARNING, "菜单模板首次加载失败，请修正文件后显式重载。",
                        TaskFuture.unwrapException(failure));
            }
        });
    }

    /** @return 首次加载或恢复的完成阶段；已有可用快照时失败重载不会撤销就绪状态 */
    public CompletionStage<Void> ready() {
        RuntimeState state = requireRunning();
        return state.templates == null ? state.ready : CompletableFuture.completedStage(null);
    }

    /**
     * @param id 模板标识
     * @return 已发布快照中的模板
     * @throws IllegalStateException 尚未成功加载目录时抛出
     */
    public Optional<FoliaMenuTemplate> find(String id) {
        FoliaMenuTemplate.validateId(id);
        return Optional.ofNullable(snapshot().get(id));
    }

    /** @return 已发布模板标识的有序不可变副本 */
    public List<String> ids() {
        return snapshot().keySet().stream().sorted().toList();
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
        boolean firstSnapshot = state.templates == null;
        CompletionStage<Void> result = submit(state, () -> {
            ensureWatcher(state);
            var templates = new HashMap<String, FoliaMenuTemplate>();
            try (var paths = Files.newDirectoryStream(state.directory, "*.json")) {
                for (Path path : paths) {
                    FoliaMenuTemplate template = read(path);
                    String expected = template.id() + ".json";
                    if (!path.getFileName().toString().equals(expected)) {
                        throw new IllegalArgumentException("模板 ID 与文件名不一致：" + path.getFileName());
                    }
                    if (templates.putIfAbsent(template.id(), template) != null) {
                        throw new IllegalArgumentException("重复的菜单模板 ID：" + template.id());
                    }
                }
            }
            publish(state, templates);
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
        return submit(state, () -> {
            Map<String, FoliaMenuTemplate> previous = state.templates;
            if (previous == null) {
                throw new IllegalStateException("模板目录尚未完成首次加载。");
            }
            Path target = state.directory.resolve(template.id() + ".json");
            FoliaMenuTemplate actual = Files.exists(target) ? read(target) : null;
            if (!Objects.equals(actual, expected)) {
                throw new IllegalStateException("菜单模板已被其他编辑者或外部文件修改，请重新打开后编辑："
                        + template.id());
            }
            Path temporary = Files.createTempFile(state.directory, ".menu-", ".tmp");
            try {
                byte[] json = mapper.writerWithDefaultPrettyPrinter().writeValueAsBytes(template);
                Files.write(temporary, json);
                requireCurrent(state);
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
            var next = new HashMap<>(previous);
            next.put(template.id(), template);
            publish(state, next);
        });
    }

    /**
     * 监听已发布模板的新增、修改与删除。回调在文件异步域执行，应只安排响应式刷新。
     *
     * @param listener 接收发生变化的模板 ID，不得阻塞等待玩家任务
     * @return 由订阅者关闭的注销句柄
     */
    public AutoCloseable onReload(Consumer<Set<String>> listener) {
        Objects.requireNonNull(listener, "模板变更监听器不能为空。");
        RuntimeState state;
        synchronized (this) {
            state = requireRunning();
            state.listeners.add(listener);
        }
        return () -> state.listeners.remove(listener);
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
        state.listeners.clear();
        for (var pending : state.pending) {
            pending.completeExceptionally(new CancellationException("菜单模板服务已经关闭。"));
        }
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
        var result = new CompletableFuture<Void>();
        state.pending.add(result);
        result.whenComplete((ignored, failure) -> state.pending.remove(result));
        if (runtime != state) {
            result.completeExceptionally(new CancellationException("菜单模板操作所属生命周期已经结束。"));
            return result.minimalCompletionStage();
        }
        state.queue.submit("files", () -> execution.runAsync(() -> {
            requireCurrent(state);
            try {
                operation.run();
            } catch (IOException exception) {
                throw new UncheckedIOException("读写菜单模板文件失败。", exception);
            }
        })).whenComplete((ignored, failure) -> {
            if (failure == null) {
                result.complete(null);
            } else {
                result.completeExceptionally(failure);
            }
        });
        return result.minimalCompletionStage();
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

    /** 仅接收直接位于模板目录的普通文件，空行数使用默认六行。 */
    private FoliaMenuTemplate read(Path path) throws IOException {
        if (Files.isSymbolicLink(path) || !Files.isRegularFile(path)) {
            throw new IllegalArgumentException("菜单模板必须是普通文件：" + path.getFileName());
        }
        try (var stream = Files.newInputStream(path)) {
            JsonNode node = mapper.readTree(stream);
            if (!(node instanceof ObjectNode object)) {
                throw new IllegalArgumentException("菜单模板文件必须包含一个 JSON 对象：" + path.getFileName());
            }
            if (!object.has("rows")) {
                object.put("rows", 6);
            }
            return mapper.treeToValue(object, FoliaMenuTemplate.class);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("菜单模板文件无效：" + path.getFileName(), exception);
        }
    }

    /** 完整构造后发布，订阅者失败不撤销已经持久化并发布的模板版本。 */
    private void publish(RuntimeState state, Map<String, FoliaMenuTemplate> templates) {
        Map<String, FoliaMenuTemplate> next = Map.copyOf(templates);
        Set<String> changed = new HashSet<>(next.keySet());
        synchronized (this) {
            requireCurrent(state);
            Map<String, FoliaMenuTemplate> previous = state.templates;
            if (previous != null) {
                changed.addAll(previous.keySet());
                changed.removeIf(id -> Objects.equals(previous.get(id), next.get(id)));
            }
            state.templates = next;
        }
        if (!changed.isEmpty()) {
            Set<String> event = Set.copyOf(changed);
            for (Consumer<Set<String>> listener : state.listeners) {
                try {
                    listener.accept(event);
                } catch (RuntimeException exception) {
                    state.logger.log(Level.WARNING, "菜单模板变更订阅者处理失败。", exception);
                }
            }
        }
    }

    /** @return 当前已发布的完整快照 */
    private Map<String, FoliaMenuTemplate> snapshot() {
        Map<String, FoliaMenuTemplate> snapshot = requireRunning().templates;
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
     * 一次启用拥有的队列、监听资源、缓存与未完成观察阶段。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class RuntimeState {
        private final Path directory;
        private final Logger logger;
        private final KeyedStageQueue<String> queue = new KeyedStageQueue<>();
        private final Set<CompletableFuture<Void>> pending = ConcurrentHashMap.newKeySet();
        private final Set<Consumer<Set<String>>> listeners = new CopyOnWriteArraySet<>();
        private volatile @Nullable Map<String, FoliaMenuTemplate> templates;
        private volatile CompletionStage<Void> ready = new CompletableFuture<>();
        private volatile @Nullable WatchService watcher;
        private volatile @Nullable Thread watchThread;

        private RuntimeState(Path directory, Logger logger) {
            this.directory = directory;
            this.logger = logger;
        }
    }
}
