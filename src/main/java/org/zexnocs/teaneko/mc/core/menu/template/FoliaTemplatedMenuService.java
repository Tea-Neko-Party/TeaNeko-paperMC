package org.zexnocs.teaneko.mc.core.menu.template;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.TaskFuture;
import org.zexnocs.teaneko.core.reload.api.IScanner;
import org.zexnocs.teaneko.core.utils.scanner.inerfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.menu.*;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuTemplateBinding;
import org.zexnocs.teaneko.mc.core.menu.api.IFoliaTemplatedMenu;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 初始化时编译模板注解，运行期只读取已发布映射。每次渲染在玩家 Entity 域
 * 合并模板外观和代码行为，文件热更新后刷新仍属于原会话的窗口。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 460, dependsOn = {FoliaMenuService.class, FoliaMenuTemplateService.class})
public final class FoliaTemplatedMenuService implements ITeaNekoInitializer, IScanner {
    private final IBeanScanner scanner;
    private final FoliaExecutionService execution;
    private final FoliaMenuService menus;
    private final FoliaMenuTemplateService templates;
    private final Map<UUID, ActiveMenu> active = new ConcurrentHashMap<>();
    private volatile @Nullable Map<Class<? extends IFoliaTemplatedMenu>, Definition> definitions;
    private volatile @Nullable RuntimeState runtime;
    private @Nullable AutoCloseable subscription;
    private Logger logger = Logger.getLogger(FoliaTemplatedMenuService.class.getName());

    /**
     * @param scanner 仅在显式初始化和重扫时使用的 Bean 扫描器
     * @param execution 玩家执行域
     * @param menus 库存会话服务
     * @param templates 文件模板快照服务
     */
    public FoliaTemplatedMenuService(IBeanScanner scanner, FoliaExecutionService execution,
                                    FoliaMenuService menus, FoliaMenuTemplateService templates) {
        this.scanner = scanner;
        this.execution = execution;
        this.menus = menus;
        this.templates = templates;
    }

    /** 构造完整注册表后再发布，失败保留此前版本。 */
    @Override
    public synchronized void reload() {
        Map<Class<? extends IFoliaTemplatedMenu>, Definition> collected = new HashMap<>();
        var beans = scanner.getBeansWithAnnotationAndInterface(FoliaMenuTemplateBinding.class, IFoliaTemplatedMenu.class);
        for (var pair : beans.values()) {
            String id = pair.first().template();
            FoliaMenuTemplate.validateId(id);
            var type = scanner.getBeanClass(pair.second(), IFoliaTemplatedMenu.class);
            if (collected.putIfAbsent(type, new Definition(id, pair.second())) != null) {
                throw new IllegalArgumentException("同一菜单扩展类型存在多个 Bean：" + type.getName());
            }
        }
        definitions = Map.copyOf(collected);
    }

    /** 首次扫描成功后不再隐式扫描。 */
    @Override
    public synchronized void init() {
        if (definitions == null) {
            reload();
        }
    }

    /** @param plugin 当前插件，初始化只扫描声明和订阅，不等待磁盘读取 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (runtime != null) {
            throw new IllegalStateException("模板菜单服务已经初始化。");
        }
        init();
        logger = plugin.getLogger();
        var state = new RuntimeState();
        subscription = templates.onReload(changed -> onTemplatesChanged(state, changed));
        runtime = state;
    }

    /**
     * 通过扩展类型选择模板和行为，无运行期 Bean 扫描。不等待文件首次加载，
     * 尚未就绪时在玩家域明确失败，避免离线请求滞留在共享文件阶段。
     * @param player 玩家身份
     * @param type 带模板注解的扩展类型
     * @return 实际打开后的会话，可用于响应式更新和精确关闭
     */
    public CompletionStage<FoliaMenuSession> open(FoliaOnlinePlayerRef player,
                                                 Class<? extends IFoliaTemplatedMenu> type) {
        RuntimeState state;
        Map<Class<? extends IFoliaTemplatedMenu>, Definition> snapshot;
        synchronized (this) {
            state = runtime;
            snapshot = definitions;
        }
        if (state == null || snapshot == null) {
            return CompletableFuture.failedStage(new IllegalStateException("模板菜单服务尚未就绪。"));
        }
        Definition definition = snapshot.get(type);
        if (definition == null) {
            return CompletableFuture.failedStage(new IllegalArgumentException("菜单类型未注册模板声明：" + type.getName()));
        }
        CompletableFuture<FoliaMenuSession> result = pending(state);
        if (result.isDone()) {
            return result.minimalCompletionStage();
        }
        try {
            execution.supplyForPlayer(player, borrowed -> {
                requireCurrent(state);
                FoliaMenuTemplate template = templates.find(definition.template())
                        .orElseThrow(() -> new IllegalArgumentException("菜单模板不存在：" + definition.template()));
                return new Rendered(template, render(player, definition, template));
            }).thenCompose(rendered -> {
                requireCurrent(state);
                return menus.openSession(player, rendered.menu()).thenApply(handle -> {
                    track(new ActiveMenu(state, handle, definition, rendered));
                    return handle;
                });
            }).whenComplete((handle, failure) -> {
                if (failure == null) {
                    result.complete(handle);
                } else {
                    result.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException exception) {
            result.completeExceptionally(exception);
        }
        return result.minimalCompletionStage();
    }

    /**
     * 业务状态变化后重新调用代码定制入口；同布局仅更新按钮，不重新打开窗口。
     * @param handle 当前模板会话
     * @return 更新完成阶段，过期会话不会覆盖其他窗口
     */
    public CompletionStage<Void> refresh(FoliaMenuSession handle) {
        ActiveMenu current = active.get(handle.id());
        if (current == null) {
            return CompletableFuture.failedStage(new CancellationException("模板菜单会话已失效。"));
        }
        return refresh(current);
    }

    /** 解除热更新订阅，关闭本服务仍跟踪的会话，不阻塞 Global 域。 */
    @Override
    public void close() {
        RuntimeState state;
        AutoCloseable closingSubscription;
        List<ActiveMenu> closingMenus;
        synchronized (this) {
            state = runtime;
            runtime = null;
            closingSubscription = subscription;
            subscription = null;
            closingMenus = List.copyOf(active.values());
            active.clear();
            definitions = null;
        }
        if (state != null) {
            for (var pending : state.pending) {
                pending.completeExceptionally(new CancellationException("模板菜单服务已经关闭。"));
            }
        }
        if (closingSubscription != null) {
            try {
                closingSubscription.close();
            } catch (Exception exception) {
                logger.log(Level.WARNING, "解除菜单模板订阅失败。", exception);
            }
        }
        for (ActiveMenu menu : closingMenus) {
            menu.handle.close().whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger.log(Level.FINE, "模板菜单关闭未能完成实体调度。", failure);
                }
            });
        }
    }

    /** 文件订阅线程只提交刷新请求，不访问玩家或库存。 */
    private void onTemplatesChanged(RuntimeState state, Set<String> changed) {
        if (runtime != state) {
            return;
        }
        for (ActiveMenu menu : List.copyOf(active.values())) {
            if (changed.contains(menu.definition.template())) {
                refresh(menu).whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.log(Level.WARNING, "热更新菜单失败，未完成的布局保留原显示。", failure);
                    }
                });
            }
        }
    }

    /** 每个菜单的刷新串行合并，避免旧文件读取结果覆盖新一轮外观。 */
    private CompletionStage<Void> refresh(ActiveMenu current) {
        synchronized (current) {
            if (runtime != current.runtime || active.get(current.handle.id()) != current) {
                return CompletableFuture.failedStage(new CancellationException("模板菜单会话已失效。"));
            }
            if (current.refreshing != null) {
                current.dirty.set(true);
                return current.refreshing.minimalCompletionStage();
            }
            current.refreshing = pending(current.runtime);
        }
        CompletableFuture<Void> result = current.refreshing;
        if (result.isDone()) {
            return result.minimalCompletionStage();
        }
        CompletionStage<Void> operation;
        try {
            operation = execution.supplyForPlayer(current.handle.player(), borrowed -> {
                if (runtime != current.runtime || active.get(current.handle.id()) != current) {
                    throw new CancellationException("待刷新的模板会话已失效。");
                }
                return templates.find(current.definition.template())
                        .map(template -> new Rendered(template, render(current.handle.player(), current.definition, template)));
            }).thenCompose(rendered -> {
                requireCurrent(current.runtime);
                if (rendered.isEmpty()) {
                    return current.handle.close();
                }
                Rendered next = rendered.get();
                FoliaMenu oldMenu = current.rendered.menu();
                if (oldMenu.rows() == next.menu().rows() && oldMenu.title().equals(next.menu().title())) {
                    return current.handle.update(next.menu().buttons()).thenRun(() -> current.rendered = next);
                }
                return current.handle.replace(next.menu()).thenAccept(handle ->
                        track(new ActiveMenu(current.runtime, handle, current.definition, next)));
            });
        } catch (RuntimeException exception) {
            operation = CompletableFuture.failedStage(exception);
        }
        operation.whenComplete((ignored, failure) -> {
            boolean repeat;
            synchronized (current) {
                current.refreshing = null;
                repeat = current.dirty.getAndSet(false) && failure == null;
            }
            if (repeat && runtime == current.runtime && active.get(current.handle.id()) == current) {
                refresh(current).whenComplete((unused, repeatedFailure) -> complete(result, repeatedFailure));
            } else {
                complete(result, failure);
            }
        });
        return result.minimalCompletionStage();
    }

    /** 结束当前一轮及其合并请求共同观察的阶段。 */
    private void complete(CompletableFuture<Void> result, @Nullable Throwable failure) {
        if (failure == null) {
            result.complete(null);
        } else {
            result.completeExceptionally(failure);
        }
    }

    /** 构造全部独立图标后运行代码定制，失败不会改动当前显示窗口。 */
    private FoliaMenu render(FoliaOnlinePlayerRef player, Definition definition, FoliaMenuTemplate template) {
        Map<Integer, FoliaMenuButton> buttons = new HashMap<>();
        template.slots().forEach((slot, item) -> buttons.put(slot, new FoliaMenuButton(item.createItem())));
        var builder = new FoliaMenuBuilder(new FoliaMenu(FoliaMenuTemplateText.render(template.title()),
                template.rows(), buttons));
        definition.customizer().customize(player, builder);
        return builder.build();
    }

    /** 关闭回调按精确会话移除；同步关闭和替换均不会移除新会话。 */
    private void track(ActiveMenu menu) {
        synchronized (this) {
            if (runtime == menu.runtime) {
                active.put(menu.handle.id(), menu);
                menu.handle.closed().whenComplete((ignored, failure) -> active.remove(menu.handle.id(), menu));
            }
        }
        if (runtime != menu.runtime) {
            menu.handle.close().whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger.log(Level.FINE, "过期模板打开请求的窗口清理未完成。", failure);
                }
            });
            throw new CancellationException("模板菜单打开请求所属生命周期已经结束。");
        }
        if (!templates.find(menu.definition.template()).equals(java.util.Optional.of(menu.rendered.template()))) {
            onTemplatesChanged(menu.runtime, Set.of(menu.definition.template()));
        }
    }

    /** 统一登记打开和刷新的观察阶段，关闭与登记使用同一个生命周期锁。 */
    private <T> CompletableFuture<T> pending(RuntimeState state) {
        var result = new CompletableFuture<T>();
        synchronized (this) {
            if (runtime != state) {
                result.completeExceptionally(new CancellationException("模板菜单服务已经关闭。"));
                return result;
            }
            state.pending.add(result);
        }
        result.whenComplete((ignored, failure) -> state.pending.remove(result));
        return result;
    }

    /** 异步链的每次提交都复核原生命周期，避免关闭后重新启用复活旧请求。 */
    private void requireCurrent(RuntimeState state) {
        if (runtime != state) {
            throw new CancellationException("模板菜单请求所属生命周期已经结束。");
        }
    }

    /**
     * 一次启用独有的待完成观察阶段集合，同时用作异步链的代际标识。
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class RuntimeState {
        private final Set<CompletableFuture<?>> pending = ConcurrentHashMap.newKeySet();
    }

    /**
     * 初始化时解析的业务模板绑定。
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Definition(String template, IFoliaTemplatedMenu customizer) { }

    /**
     * 同一模板快照生成的完整显示定义。
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Rendered(FoliaMenuTemplate template, FoliaMenu menu) { }

    /**
     * 热更新观察的会话及其最后成功布局，不持有玩家或库存。
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class ActiveMenu {
        private final RuntimeState runtime;
        private final FoliaMenuSession handle;
        private final Definition definition;
        private final AtomicBoolean dirty = new AtomicBoolean();
        private volatile Rendered rendered;
        private @Nullable CompletableFuture<Void> refreshing;

        private ActiveMenu(RuntimeState runtime, FoliaMenuSession handle, Definition definition, Rendered rendered) {
            this.runtime = runtime;
            this.handle = handle;
            this.definition = definition;
            this.rendered = rendered;
        }
    }
}
