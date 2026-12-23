package org.zexnocs.teaneko.mc.core.menu.template;

import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.reload.api.IScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuBuilder;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuTemplateBinding;
import org.zexnocs.teaneko.mc.core.menu.api.IFoliaTemplatedMenu;

import java.util.*;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 初始化时编译模板注解，运行期只读取已发布映射。每次渲染在玩家 Entity 域
 * 合并模板外观和代码行为，文件热更新后刷新仍属于原会话的窗口。
 *
 * @author zExNocs
 * @date 2026/12/21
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
    private volatile Bindings bindings;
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
        this.bindings = new Bindings(scanner);
        this.execution = execution;
        this.menus = menus;
        this.templates = templates;
    }

    /** 构造完整注册表后再发布，失败保留此前版本。 */
    @Override
    public void reload() {
        bindings.reload();
    }

    /** 首次扫描成功后不再隐式扫描。 */
    @Override
    public void init() {
        bindings.init();
    }

    /** @param plugin 当前插件，初始化只扫描声明和订阅，不等待磁盘读取 */
    @Override
    public void initialize(JavaPlugin plugin) {
        var declarations = bindings;
        if (runtime != null) {
            throw new IllegalStateException("模板菜单服务已经初始化。");
        }
        declarations.init();
        var state = new RuntimeState(declarations);
        var pluginLogger = plugin.getLogger();
        var listener = templates.onReload(changed -> onTemplatesChanged(state, changed));
        synchronized (this) {
            if (bindings == declarations && runtime == null) {
                logger = pluginLogger;
                subscription = listener;
                runtime = state;
                return;
            }
        }
        unsubscribe(listener);
        throw new IllegalStateException("模板菜单注册期间生命周期已经改变。");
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
        var state = runtime;
        if (state == null) {
            return CompletableFuture.failedStage(new IllegalStateException("模板菜单服务尚未就绪。"));
        }
        Definition definition = state.bindings.lookup(type);
        if (definition == null) {
            return CompletableFuture.failedStage(new IllegalArgumentException("菜单类型未注册模板声明：" + type.getName()));
        }
        var scope = renderScope(state, player, definition);
        if (scope == null) {
            return CompletableFuture.failedStage(new IllegalStateException("菜单定制器不能循环打开自身。"));
        }
        var result = state.work.track(new CompletableFuture<FoliaMenuSession>());
        if (result.isDone()) {
            return ScopedStage.readOnly(result);
        }
        try {
            var rendering = execution.supplyForPlayer(player, borrowed -> {
                requireCurrent(state);
                FoliaMenuTemplate template = templates.find(definition.template())
                        .orElseThrow(() -> new IllegalArgumentException("菜单模板不存在：" + definition.template()));
                return render(scope, player, definition, template);
            });
            ScopedStage.from(state.work.track(rendering)).thenCompose(rendered -> {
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
        return ScopedStage.readOnly(result);
    }

    /**
     * 业务状态变化后重新调用代码定制入口。同布局仅更新按钮，不重新打开窗口。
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
            bindings = new Bindings(scanner);
        }
        if (state != null) {
            state.work.close();
        }
        if (closingSubscription != null) {
            unsubscribe(closingSubscription);
        }
        for (ActiveMenu menu : closingMenus) {
            menu.handle.close().whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger.log(Level.FINE, "模板菜单关闭未能完成实体调度。", failure);
                }
            });
        }
    }

    /** 注销失败不应阻止其余会话关闭，旧回调还会核对运行周期。 */
    private void unsubscribe(AutoCloseable listener) {
        try {
            listener.close();
        } catch (Exception failure) {
            logger.log(Level.WARNING, "解除菜单模板订阅失败。", failure);
        }
    }

    /** 文件订阅线程只提交刷新请求，不访问玩家或库存。 */
    private void onTemplatesChanged(RuntimeState state, Set<String> changed) {
        if (runtime != state) {
            return;
        }
        for (ActiveMenu menu : List.copyOf(active.values())) {
            if (changed.contains(menu.definition.template())) {
                refreshChanged(menu);
            }
        }
    }

    /** 模板落后时只刷新受影响的会话，已关闭的会话无需报告。 */
    private void refreshChanged(ActiveMenu menu) {
        refresh(menu).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.log(Level.WARNING, "热更新菜单失败，未完成的布局保留原显示。", failure);
            }
        });
    }

    /** 每个会话只保留一个结果和一次待执行刷新。外部请求可以合并，定制器回传不能标记下一轮。 */
    private CompletionStage<Void> refresh(ActiveMenu current) {
        var scope = renderScope(current.runtime, current.handle.player(), current.definition);
        if (scope == null) {
            return CompletableFuture.failedStage(new IllegalStateException("菜单定制器不能循环刷新自身。"));
        }
        CompletableFuture<Void> result;
        synchronized (current) {
            if (runtime != current.runtime || active.get(current.handle.id()) != current) {
                return CompletableFuture.failedStage(new CancellationException("模板菜单会话已失效。"));
            }
            if (current.refreshing != null) {
                current.nextRefresh = scope;
                return ScopedStage.readOnly(current.refreshing);
            }
            result = current.runtime.work.track(new CompletableFuture<>());
            current.refreshing = result;
        }
        if (!result.isDone()) {
            renderRefresh(current, scope, result);
        }
        return ScopedStage.readOnly(result);
    }

    /** 在玩家执行域重建布局。合并的请求沿用同一完成阶段，不嵌套新的刷新结果。 */
    private void renderRefresh(ActiveMenu current, ScopedValue.Carrier scope, CompletableFuture<Void> result) {
        CompletionStage<Void> operation;
        try {
            var rendering = execution.supplyForPlayer(current.handle.player(), borrowed -> {
                if (runtime != current.runtime || active.get(current.handle.id()) != current) {
                    throw new CancellationException("待刷新的模板会话已失效。");
                }
                return templates.find(current.definition.template())
                        .map(template -> render(scope, current.handle.player(), current.definition, template));
            });
            operation = ScopedStage.from(current.runtime.work.track(rendering)).thenCompose(rendered -> {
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
            ScopedValue.Carrier next;
            synchronized (current) {
                next = failure == null && runtime == current.runtime && active.get(current.handle.id()) == current
                        ? current.nextRefresh : null;
                current.nextRefresh = null;
                if (next == null) {
                    current.refreshing = null;
                }
            }
            if (next != null) {
                renderRefresh(current, next, result);
            } else if (failure != null) {
                result.completeExceptionally(failure);
            } else {
                result.complete(null);
            }
        });
    }

    /**
     * 在调度前检查当前分支。不同玩家或复用同一模板的其他扩展仍可独立渲染。
     * @return 交给玩家执行域的定制作用域，回到上游菜单时返回空
     */
    private ScopedValue.@Nullable Carrier renderScope(RuntimeState state, FoliaOnlinePlayerRef player,
                                                     Definition definition) {
        var branch = new HashSet<>(state.rendering.orElse(Set.of()));
        if (!branch.add(new RenderKey(player.uuid(), definition.type()))) {
            return null;
        }
        return state.rendering.where(Set.copyOf(branch));
    }

    /** 构造独立图标后运行代码定制，作用域只覆盖定制回调。 */
    private Rendered render(ScopedValue.Carrier scope, FoliaOnlinePlayerRef player, Definition definition,
                            FoliaMenuTemplate template) {
        var builder = new FoliaMenuBuilder(template.render());
        scope.run(() -> definition.customizer().customize(player, builder));
        return new Rendered(template, builder.build());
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
            refreshChanged(menu);
        }
    }

    /** 异步链的每次提交都复核原生命周期，避免关闭后重新启用复活旧请求。 */
    private void requireCurrent(RuntimeState state) {
        if (runtime != state) {
            throw new CancellationException("模板菜单请求所属生命周期已经结束。");
        }
    }

    /**
     * 每个启用周期单独持有模板声明。旧扫描即使晚于关闭结束，也只能发布到原来的快照。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Bindings extends AbstractScanner<Map<Class<? extends IFoliaTemplatedMenu>, Definition>> {
        private final IBeanScanner scanner;

        private Bindings(IBeanScanner scanner) {
            this.scanner = scanner;
        }

        /** @return 已校验模板标识和类型唯一性的完整声明 */
        @Override
        protected Map<Class<? extends IFoliaTemplatedMenu>, Definition> scan() {
            Map<Class<? extends IFoliaTemplatedMenu>, Definition> collected = new HashMap<>();
            var beans = scanner.getBeansWithAnnotationAndInterface(
                    FoliaMenuTemplateBinding.class, IFoliaTemplatedMenu.class);
            for (var pair : beans.values()) {
                String id = pair.first().template();
                FoliaMenuTemplate.validateId(id);
                var type = scanner.getBeanClass(pair.second(), IFoliaTemplatedMenu.class);
                if (collected.putIfAbsent(type, new Definition(type, id, pair.second())) != null) {
                    throw new IllegalArgumentException("同一菜单扩展类型存在多个 Bean：" + type.getName());
                }
            }
            return Map.copyOf(collected);
        }

        private @Nullable Definition lookup(Class<? extends IFoliaTemplatedMenu> type) {
            return snapshot().get(type);
        }
    }

    /**
     * 一次启用独有的声明、实体渲染和观察结果。已交给窗口服务的打开操作必须保留迟到清理回调。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class RuntimeState {
        private final Bindings bindings;
        private final TaskScope<Set<RenderKey>> rendering = new TaskScope<>();
        private final StageScope work = new StageScope();

        private RuntimeState(Bindings bindings) {
            this.bindings = bindings;
        }
    }

    /**
     * 初始化时解析的业务模板绑定。
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Definition(Class<? extends IFoliaTemplatedMenu> type, String template,
                              IFoliaTemplatedMenu customizer) {
    }

    /**
     * 一条渲染分支内的玩家和扩展类型，不持有玩家活对象。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record RenderKey(UUID player, Class<? extends IFoliaTemplatedMenu> type) {
    }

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
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class ActiveMenu {
        private final RuntimeState runtime;
        private final FoliaMenuSession handle;
        private final Definition definition;
        private ScopedValue.@Nullable Carrier nextRefresh;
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
