package org.zexnocs.teaneko.mc.core.menu;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.view.ILargeMenuPacket;
import org.zexnocs.teaneko.view.MenuHighlights;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 管理每名玩家的只读菜单与异步按钮动作。玩家和库存仅在实体回调期间借用，
 * 服务分别跟踪最新请求与仍拥有窗口或排队任务的会话，替换不会提前放弃旧窗口的关闭责任。
 * 同一窗口只保留当前页面的订阅，数据通知合并后在所属实体域更新展示和动作。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(priority = 500, dependsOn = {FoliaExecutionService.class, IFoliaItemRegistry.class})
public final class FoliaMenuService extends FoliaMenuListener {
    private static final NamespacedKey ACTION_KEY =
            Objects.requireNonNull(NamespacedKey.fromString(MenuHighlights.ACTION_KEY));
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final IFoliaItemRegistry items;
    private final FoliaRenderService renderer;
    private final FoliaMessages messages;
    private final UUID serviceId = UUID.randomUUID();
    private final ConcurrentMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Set<Session> ownedSessions = ConcurrentHashMap.newKeySet();
    private final Set<FoliaOnlinePlayerRef> loaded = ConcurrentHashMap.newKeySet();
    private final ScopedValue<Session> drawing = ScopedValue.newInstance();
    private @Nullable UUID packId;
    private volatile @Nullable FoliaLargeMenuChannel channel;

    /**
     * @param execution 玩家实体域调度服务
     * @param players 绑定资源包回执的本次连接目录
     * @param items 按物品身份查询未加载资源包时的原版图标
     * @param renderer 查询独立引导核对过的本次连接内置资源
     * @param dataDirectory 读取服主菜单文案覆盖的插件数据目录
     */
    public FoliaMenuService(FoliaExecutionService execution, FoliaPlayerDirectory players, IFoliaItemRegistry items,
                            FoliaRenderService renderer,
                            @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.execution = Objects.requireNonNull(execution, "菜单执行域服务不能为空。");
        this.players = Objects.requireNonNull(players, "菜单玩家目录不能为空。");
        this.items = Objects.requireNonNull(items, "菜单物品注册表不能为空。");
        this.renderer = Objects.requireNonNull(renderer, "菜单资源查询服务不能为空。");
        this.messages = FoliaMessages.load(Path.of(dataDirectory), "menu");
    }

    /** 仅接受本服唯一配置且摘要与插件一致的包。重载时沿用已有连接，在其实体域核对加载结果。 */
    @Override
    protected void prepareSessions(JavaPlugin plugin) {
        channel = new FoliaLargeMenuChannel(plugin, players, execution, this::receiveLarge);
        var pack = Bukkit.getServerResourcePack();
        if (pack == null) {
            return;
        }
        if (pack.getId() == null || !FoliaItemModelUtils.readPackDigest().equalsIgnoreCase(pack.getHash())) {
            logger().warning("服务端资源包与当前插件不匹配，菜单将使用普通标题和原版图标。请核对包 ID 和 SHA-1。");
            return;
        }
        packId = pack.getId();
        if (renderer.resources() == null) {
            loaded.addAll(players.onlinePlayers());
        }
    }

    /**
     * 在每次打开窗口的玩家实体域读取当前连接的加载结果，不把玩家或上次连接的状态保存在菜单中。
     *
     * @param viewer 本次布局工厂借用的玩家
     * @return 本服同版资源已由本次连接真实加载或通过内置资源协商
     */
    public boolean hasMenuResources(Player viewer) {
        return loadedConnection(viewer, drawing.isBound() ? drawing.get() : null) != null;
    }

    /** 只有实际用到资源的窗口才订阅失效。不会把内置资源写入原版回执集合。 */
    private @Nullable FoliaOnlinePlayerRef loadedConnection(Player viewer, @Nullable Session session) {
        if (!accepting() || packId == null) {
            return null;
        }
        var reference = connection(viewer);
        if (reference == null) {
            return null;
        }
        var resources = renderer.resources();
        boolean available = resources != null ? resources.available(viewer)
                : loaded.contains(reference) && viewer.hasResourcePack();
        if (!available) {
            return null;
        }
        if (session != null && session.packConnection == null) {
            session.packConnection = reference;
            if (resources != null) {
                var watch = resources.watch(reference, () -> closePackWindow(reference, session));
                session.closed.whenComplete((ignored, error) -> {
                    try {
                        watch.close();
                    } catch (Exception failure) {
                        logger().log(Level.WARNING, "无法解除菜单资源失效订阅。", failure);
                    }
                });
            }
        }
        return reference;
    }

    /** 只在完成物品识别后的展示副本上同步选择框。静态图标也可能来自带旧标记的物品实样。 */
    private ItemStack displayedIcon(FoliaMenuButton button, Player viewer, Session session) {
        var icon = button.createIcon();
        applyModelFallback(icon, viewer, session);
        if (button.hasAction() || icon.getPersistentDataContainer().has(ACTION_KEY)) {
            boolean updated = icon.editPersistentDataContainer(data -> {
                if (button.hasAction()) {
                    data.set(ACTION_KEY, PersistentDataType.BYTE, MenuHighlights.ACTION);
                } else {
                    data.remove(ACTION_KEY);
                }
            });
            if (!updated) {
                throw new IllegalStateException("无法更新菜单图标的动作标记。");
            }
        }
        return icon;
    }

    /** 物品实样也可携带包内模型。仅在只读图标的独立副本上回退，保留物品身份、名称、数量和说明。 */
    private void applyModelFallback(ItemStack icon, Player viewer, Session session) {
        if (session.packConnection != null || !icon.hasItemMeta()) {
            return;
        }
        var meta = icon.getItemMeta();
        var model = meta.hasItemModel() ? meta.getItemModel() : null;
        if (model == null || !"teaneko".equals(model.getNamespace())) {
            return;
        }
        if (loadedConnection(viewer, session) == null) {
            // 分类封面和种子可能共用一个模型，只有带有效物品身份的图标才使用声明的替代图。
            var fallback = items.menuFallback(icon).orElse(null);
            if (!icon.editMeta(copy -> copy.setItemModel(fallback))) {
                throw new IllegalStateException("无法还原菜单图标的原版模型：" + model);
            }
        }
    }

    /** #31 配置阶段不派发带 ID 的游戏期事件，只有本服单包配置可按入服时的成功状态确认。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        var viewer = event.getPlayer();
        if (accepting() && packId != null && renderer.resources() == null && viewer.hasResourcePack()) {
            var reference = connection(viewer);
            if (reference != null) {
                loaded.add(reference);
            }
        }
    }

    /** 游戏期以精确包 ID 和本次连接为准。换包或失败时只关闭已实际使用该包的窗口。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onPackStatus(PlayerResourcePackStatusEvent event) {
        var expected = packId;
        if (!accepting() || expected == null || renderer.resources() != null) {
            return;
        }
        var reference = connection(event.getPlayer());
        if (reference == null) {
            return;
        }
        if (expected.equals(event.getID())
                && event.getStatus() == PlayerResourcePackStatusEvent.Status.SUCCESSFULLY_LOADED) {
            loaded.add(reference);
            return;
        }
        loaded.remove(reference);
        var session = sessions.get(reference.uuid());
        if (session != null) {
            closePackWindow(reference, session);
        }
    }

    /** 只关闭原先使用资源的会话，旧通知不得影响重连后的同名窗口。 */
    private void closePackWindow(FoliaOnlinePlayerRef reference, Session session) {
        if (reference.equals(session.packConnection) && sessions.get(reference.uuid()) == session) {
            closeSession(session).whenComplete((ignored, failure) -> {
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    logger().log(Level.WARNING, "资源包失效后关闭菜单失败。", TaskFuture.unwrapException(failure));
                }
            });
        }
    }

    /** 丢弃已退休连接的迟到事件，尤其不能用旧玩家的退出或拒绝回执撤销新连接。 */
    private @Nullable FoliaOnlinePlayerRef connection(Player viewer) {
        try {
            return players.referenceOf(viewer);
        } catch (CancellationException retired) {
            return null;
        }
    }

    /**
     * 在玩家实体域打开独立菜单，覆盖该玩家先前的会话。
     *
     * @param player 玩家身份
     * @param menu 菜单定义
     * @return 窗口实际打开后的完成阶段，离线、替换或停止接收时异常完成
     */
    public CompletionStage<Void> open(FoliaOnlinePlayerRef player, IFoliaInventoryMenu menu) {
        return openSession(player, menu).thenApply(ignored -> null);
    }

    /**
     * 在实际打开窗口的玩家实体域复核权限，再创建首屏。后续点击、更新和替换沿用同一权限。
     *
     * @param player 玩家安全身份
     * @param permission Bukkit 权限节点，空字符串表示公开菜单
     * @param factory 当前玩家独享的布局工厂，仅在本次打开仍有效时调用
     * @return 实际打开后的完成阶段，权限不足时以安全异常结束
     */
    public CompletionStage<Void> open(FoliaOnlinePlayerRef player, String permission,
                                      Supplier<? extends IFoliaInventoryMenu> factory) {
        Objects.requireNonNull(factory, "菜单布局工厂不能为空。");
        return openForViewer(player, permission, ignored -> factory.get());
    }

    /**
     * 在玩家实体域复核窗口权限后，按当前玩家状态生成独享布局。
     * 工厂只在调用期间借用玩家，返回的按钮和闭包不能保留玩家对象。
     *
     * @param player 本次连接的身份快照
     * @param permission 窗口权限，空字符串表示公开菜单
     * @param factory 可读取玩家权限等实时信息的布局工厂
     * @return 窗口实际打开的完成阶段
     */
    public CompletionStage<Void> openForViewer(FoliaOnlinePlayerRef player, String permission,
                                               Function<Player, ? extends IFoliaInventoryMenu> factory) {
        return openSession(player, permission, factory).thenApply(ignored -> null);
    }

    /**
     * 在实体域复核权限并创建布局，打开成功后可通过句柄为原窗口绑定动态页面。
     *
     * @param player 玩家本次连接身份
     * @param permission 整个窗口的权限，空字符串表示公开
     * @param factory 仅在本次调用中借用玩家的首屏工厂
     * @return 实际打开的窗口句柄，替换或离线时异常完成
     */
    public CompletionStage<FoliaMenuSession> openSession(FoliaOnlinePlayerRef player, String permission,
                                                         Function<Player, ? extends IFoliaInventoryMenu> factory) {
        return openSession(player, factory, null, permission);
    }

    /**
     * 从当前按钮进入不同标题或行数的新布局。仅在原窗口仍属于本次连接时替换，
     * 由新会话独立接管打开和后续订阅。相同布局的翻页仍使用原窗更新。
     *
     * @param source 触发导航的当前按钮点击
     * @param permission 目标窗口的权限，空字符串表示公开
     * @param factory 在玩家实体域复核原窗口与目标权限后借用玩家构造布局
     * @return 新窗口实际打开后的句柄，原窗口已失效时取消
     */
    public CompletionStage<FoliaMenuSession> replaceForViewer(FoliaMenuClick source, String permission,
                                                              Function<Player, ? extends IFoliaInventoryMenu> factory) {
        Objects.requireNonNull(source, "菜单导航来源不能为空。");
        return openSession(source.player(), factory, Objects.requireNonNull(source.sessionId(), "来源会话不能为空。"),
                permission);
    }

    /**
     * 打开菜单并返回可供异步业务更新的会话句柄。
     * @param player 玩家安全身份
     * @param menu 不可变库存菜单声明
     * @return 实际打开后的会话；旧请求被替换时异常完成
     */
    public CompletionStage<FoliaMenuSession> openSession(FoliaOnlinePlayerRef player, IFoliaInventoryMenu menu) {
        Objects.requireNonNull(menu, "菜单定义不能为空。");
        return openSession(player, ignored -> menu, null, "");
    }

    /** 同一入口负责首次打开与按旧会话标识进行的响应式替换。 */
    private CompletionStage<FoliaMenuSession> openSession(FoliaOnlinePlayerRef player,
                                                         Function<Player, ? extends IFoliaInventoryMenu> factory,
                                                         @Nullable UUID expected, String permission) {
        Objects.requireNonNull(player, "菜单玩家身份不能为空。");
        Objects.requireNonNull(factory, "菜单布局工厂不能为空。");
        Session session = new Session(player, Objects.requireNonNull(permission, "菜单权限不能为空。"));
        Session previous;
        synchronized (this) {
            if (!accepting()) {
                return CompletableFuture.failedStage(new IllegalStateException("菜单服务尚未启动或正在关闭。"));
            }
            Session current = sessions.get(player.uuid());
            if (expected != null && (current == null || !current.id.equals(expected)
                    || !current.player.equals(player) || current.closing.get())) {
                return CompletableFuture.failedStage(new CancellationException("待替换的菜单会话已失效。"));
            }
            ownedSessions.add(session);
            session.closed.whenComplete((ignored, failure) -> ownedSessions.remove(session));
            previous = sessions.put(player.uuid(), session);
        }
        if (previous != null) {
            // 替换请求尚未打开时，旧窗口仍归本服务所有，关闭阶段须等实际关闭事件结束。
            previous.stopAction();
        }
        try {
            var opening = execution.runForPlayer(player, borrowed -> {
                if (!accepting() || sessions.get(player.uuid()) != session || session.closing.get()) {
                    throw new CancellationException("菜单打开请求已失效。");
                }
                if (expected != null && previous != null) {
                    if (previous.closing.get()
                            || !(borrowed.getOpenInventory().getTopInventory().getHolder(false) instanceof MenuHolder old)
                            || old.session != previous) {
                        throw new CancellationException("来源窗口已关闭或已被替换。");
                    }
                    requirePermission(previous.permission, borrowed, true);
                    requirePermission(previous.pagePermission, borrowed, true);
                }
                requirePermission(session.permission, borrowed, expected != null);
                var menu = Objects.requireNonNull(ScopedValue.where(drawing, session).call(() -> factory.apply(borrowed)),
                        "菜单布局工厂不能返回空值。");
                session.buttons = IFoliaInventoryMenu.snapshotSlots(menu.size(), menu.buttons());
                var holder = new MenuHolder(serviceId, session, menu);
                for (var button : session.buttons.entrySet()) {
                    holder.inventory.setItem(button.getKey(), displayedIcon(button.getValue(), borrowed, session));
                }
                if (session.work.isClosed() || sessions.get(player.uuid()) != session) {
                    throw new CancellationException("菜单渲染期间会话已失效。");
                }
                boolean opened = borrowed.openInventory(holder.inventory) != null;
                if (!opened || !current(session, borrowed)) {
                    // 打开事件可以同步触发替换或关闭，仅清理本次实际显示的窗口。
                    if (borrowed.getOpenInventory().getTopInventory().getHolder(false) == holder) {
                        borrowed.closeInventory();
                    }
                    throw new CancellationException("菜单打开被服务端或其他扩展取消。");
                }
                session.opened.complete(null);
            });
            session.work.track(opening).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    sessions.remove(player.uuid(), session);
                    session.opened.completeExceptionally(failure);
                    session.retire();
                }
            });
        } catch (RuntimeException exception) {
            sessions.remove(player.uuid(), session);
            session.opened.completeExceptionally(exception);
            session.retire();
        }
        // 句柄操作仅绑定玩家快照与会话标识，避免闭包长期持有窗口、按钮和动作。
        UUID id = session.id;
        var closed = ScopedStage.readOnly(session.closed);
        return ScopedStage.readOnly(session.opened).thenApply(ignored -> new FoliaMenuSession(
                player, id, closed,
                buttons -> update(player, id, buttons),
                replacement -> openSession(player, viewer -> replacement, id, permission),
                () -> close(player, id)));
    }

    /**
     * 在原会话的实体域一次替换按钮并使尚未执行的旧布局点击失效。
     * @param player 玩家身份
     * @param sessionId 更新目标会话
     * @param buttons 完整新按钮映射
     * @return 更新完成阶段
     */
    public CompletionStage<Void> update(FoliaOnlinePlayerRef player, UUID sessionId,
                                        Map<Integer, FoliaMenuButton> buttons) {
        Map<Integer, FoliaMenuButton> snapshot = Map.copyOf(buttons);
        return updateForViewer(player, sessionId, null, ignored -> snapshot);
    }

    /**
     * 在原窗口内进入具有独立权限的子页面。先复核会话与权限，再在玩家实体域创建图标，
     * 使异步查询迟到时无法重新打开窗口。普通更新和翻页沿用当前页面权限。
     *
     * @param player 当前连接的身份快照
     * @param sessionId 目标窗口
     * @param permission 子页面权限，空字符串表示只需窗口权限，空值表示沿用当前页面权限
     * @param factory 借用当前玩家生成完整布局，不能将玩家存入按钮
     * @return 当前窗口实际完成更新的阶段
     */
    public CompletionStage<Void> updateForViewer(FoliaOnlinePlayerRef player, UUID sessionId,
                                                 @Nullable String permission,
                                                 Function<Player, Map<Integer, FoliaMenuButton>> factory) {
        Objects.requireNonNull(factory, "菜单页面工厂不能为空。");
        return showPage(player, sessionId, permission, null,
                (session, page) -> render(session, page, factory, false));
    }

    /**
     * 在原窗口订阅当前页面，先登记再读取首屏。数据源在任意域调用刷新信号，工厂只在玩家实体域执行。
     * 切页、替换或关闭窗口时撤销订阅。业务动作仍须自行复核所选目标。
     *
     * @param player 玩家本次连接身份
     * @param sessionId 当前窗口的会话标识
     * @param permission 页面权限，空值沿用当前权限
     * @param subscribe 接收刷新信号并返回对应的退订句柄，不可阻塞
     * @param factory 从已发布数据生成当前按钮，不得持有玩家
     * @return 首次刷新完成阶段
     */
    public CompletionStage<Void> watchForViewer(FoliaOnlinePlayerRef player, UUID sessionId,
                                                @Nullable String permission, Function<Runnable, AutoCloseable> subscribe,
                                                Function<Player, Map<Integer, FoliaMenuButton>> factory) {
        return showPage(player, sessionId, permission, subscribe,
                (session, page) -> render(session, page, factory, false));
    }

    /**
     * 在已有只读箱子按页启用投料。首屏完成前拒绝两栏动作，换页后不沿用选料或订阅。
     *
     * @param player 本次连接
     * @param sessionId 当前窗口会话
     * @param permission 页面权限，空值沿用已有权限
     * @param subscribe 同时订阅业务和原料变更并返回退订句柄
     * @param menu 只读上栏和原槽选择声明
     * @param <T> 由业务生成的预览报价
     * @return 已完成首屏绘制的阶段
     */
    public <T> CompletionStage<Void> watchDepositForViewer(FoliaOnlinePlayerRef player, UUID sessionId,
            @Nullable String permission, Function<Runnable, AutoCloseable> subscribe, FoliaDepositMenu<T> menu) {
        var deposit = new DepositPage<>(Objects.requireNonNull(menu, "投料菜单不能为空。"));
        return showPage(player, sessionId, permission, Objects.requireNonNull(subscribe, "投料订阅不能为空。"),
                (session, page) -> render(session, page, viewer -> {
                    page.deposit = deposit;
                    return deposit.draw(viewer, viewer.getOpenInventory().getTopInventory().getSize());
                }, false));
    }

    /**
     * 订阅需要异步读取快照的页面。通知到达时最多合并一次后续读取，换页时只撤销对查询的观察。
     *
     * @param player 玩家本次连接身份
     * @param sessionId 当前窗口的会话标识
     * @param permission 页面权限，空值沿用当前权限
     * @param subscribe 接收刷新信号并返回对应的退订句柄
     * @param query 非阻塞查询，不得捕获玩家
     * @param factory 在实体域把最新快照渲染为完整按钮
     * @param <T> 业务快照类型
     * @return 首次显示的完成阶段。首笔查询已过期时先显示不可提交的加载提示，再合并补读
     */
    public <T> CompletionStage<Void> watchForViewer(FoliaOnlinePlayerRef player, UUID sessionId,
            @Nullable String permission, Function<Runnable, AutoCloseable> subscribe,
            Supplier<CompletionStage<T>> query, BiFunction<Player, T, Map<Integer, FoliaMenuButton>> factory) {
        return showPage(player, sessionId, permission, subscribe, (session, page) ->
                page.work.track(ScopedStage.observe(query.get())).thenCompose(data ->
                        page.work.track(render(session, page, viewer -> factory.apply(viewer, data), true))));
    }

    /** 只在进入页面时选择一次渲染路径。迟到的握手不升级已经打开的普通页。 */
    CompletionStage<Void> showLarge(FoliaOnlinePlayerRef player, UUID sessionId, LargeMenuGrid grid) {
        var active = channel;
        UUID capability = active == null ? null : active.capability(player);
        if (capability == null) {
            return updateForViewer(player, sessionId, null, ignored -> grid.fallback.get());
        }
        return showPage(player, sessionId, null, null, (session, page) ->
                render(session, page, viewer -> {
                    if (active != channel || !capability.equals(active.capability(player))
                            || !player.equals(connection(viewer))
                            || viewer.getOpenInventory().getTopInventory().getSize() != grid.pageSize + 9) {
                        return grid.fallback.get();
                    }
                    var large = new LargeMenuWindow(grid, capability, sessionId, session.revision + 1);
                    var waiting = large.placeholder(messages.text("menu.teaneko.loading"));
                    page.large = large;
                    return waiting;
                }, false));
    }

    /** 每次主动切页都建立独立代次，旧页的查询、订阅和已排队回调不再有权提交。 */
    private CompletionStage<Void> showPage(FoliaOnlinePlayerRef player, UUID sessionId, @Nullable String permission,
            @Nullable Function<Runnable, AutoCloseable> subscribe,
            BiFunction<Session, Page, CompletionStage<Void>> refresh) {
        Session session = sessions.get(player.uuid());
        if (session == null || !session.id.equals(sessionId) || !session.player.equals(player)
                || session.work.isClosed()) {
            return CompletableFuture.failedFuture(new CancellationException("待更新的菜单会话已失效。"));
        }
        var page = new Page(session.busy, permission, subscribe != null, logger(),
                current -> refresh.apply(session, current),
                failed -> closeSession(session, failed).whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        logger().log(Level.WARNING, "关闭失效菜单页面失败。", failure);
                    }
                }));
        session.changePage(page);
        page.start(subscribe);
        return ScopedStage.readOnly(page.first);
    }

    /** 主动翻页替换全部槽位。数据驱动的刷新只写变化的图标，但始终发布最新动作。 */
    private CompletionStage<Void> render(Session session, Page page,
            Function<Player, Map<Integer, FoliaMenuButton>> factory, boolean queried) {
        return execution.runForPlayer(session.player, borrowed -> {
            if (!current(session, borrowed) || session.page != page) {
                throw new CancellationException("待更新的菜单会话已失效。");
            }
            requirePermission(session.permission, borrowed, true);
            requirePermission(session.pagePermission, borrowed, true);
            String next = page.permission == null ? session.pagePermission : page.permission;
            if (!next.equals(session.pagePermission)) {
                requirePermission(next, borrowed, true);
            }
            var frame = page.frame(queried);
            if (frame == Frame.SKIP) {
                return;
            }
            Inventory inventory = borrowed.getOpenInventory().getTopInventory();
            Map<Integer, FoliaMenuButton> snapshot = frame == Frame.LOADING ? Map.of()
                    : IFoliaInventoryMenu.snapshotSlots(inventory.getSize(),
                            ScopedValue.where(drawing, session).call(() -> factory.apply(borrowed)));
            ItemStack[] contents = new ItemStack[inventory.getSize()];
            for (var entry : snapshot.entrySet()) {
                int slot = entry.getKey();
                if (!page.watched || !entry.getValue().sameIcon(session.buttons.get(slot))) {
                    contents[slot] = displayedIcon(entry.getValue(), borrowed, session);
                }
            }
            // 查询完成至图标准备完毕之间仍可能收到跨区域通知，不能发布已过期的动作。
            if (queried && frame == Frame.DATA) {
                frame = page.frame(true);
                if (frame == Frame.SKIP) {
                    return;
                }
            }
            if (frame == Frame.LOADING) {
                int slot = inventory.getSize() / 2;
                var clock = FoliaMenuButton.named(Material.CLOCK, Component.text(messages.text("menu.teaneko.loading")));
                snapshot = Map.of(slot, clock);
                Arrays.fill(contents, null);
                contents[slot] = clock.createIcon();
            }
            if (!current(session, borrowed) || session.page != page) {
                throw new CancellationException("菜单页面渲染期间会话已失效。");
            }
            page.writing = true;
            if (page.watched) {
                for (int slot = 0; slot < contents.length; slot++) {
                    if (contents[slot] != null || session.buttons.containsKey(slot) && !snapshot.containsKey(slot)) {
                        inventory.setItem(slot, contents[slot]);
                    }
                }
            } else {
                inventory.setContents(contents);
            }
            session.pagePermission = next;
            session.buttons = snapshot;
            session.revision++;
            var previous = session.enhanced;
            session.enhanced = page.large;
            var active = channel;
            if (previous != null && previous != page.large && active != null) {
                active.send(borrowed, previous.end());
            }
            if (page.large != null) {
                publish(session, page, page.large, borrowed, null);
            }
            page.loading = frame == Frame.LOADING;
            page.writing = false;
            page.first.complete(null);
        });
    }

    /** 消息由本次连接的实体任务送达，只有恒等的窗口、页面和可见修订才能继续。 */
    private void receiveLarge(Player viewer, ILargeMenuPacket request) {
        var session = sessions.get(viewer.getUniqueId());
        if (session == null || !current(session, viewer)) {
            return;
        }
        var page = session.page;
        var active = channel;
        if (active == null || page == null || !page.first.isDone() || page.work.isClosed()) {
            return;
        }
        var window = page.large;
        if (window == null || session.enhanced != window
                || !window.offer.capability().equals(active.capability(session.player))
                || !window.matches(request, viewer.getOpenInventory().getTopInventory())) {
            return;
        }
        requirePermission(session.permission, viewer, true);
        requirePermission(session.pagePermission, viewer, true);
        if (request instanceof ILargeMenuPacket.Release) {
            fallback(session, page, window);
        } else if (request instanceof ILargeMenuPacket.Seen) {
            window.confirm();
        } else if (request instanceof ILargeMenuPacket.Click click) {
            var button = window.grid.button(click.index());
            if (button == null || !button.hasAction() || session.busy.get()) {
                return;
            }
            int slot = window.grid.slot(click.index());
            var action = new FoliaMenuClick(session.player, session.id, slot,
                    click.right() ? ClickType.RIGHT : ClickType.LEFT);
            window.executing = true;
            dispatch(session, page, player -> {
                if (page.large != window || !window.offer.capability().equals(active.capability(session.player))) {
                    throw new CancellationException("增强菜单操作已经失效。");
                }
                return button.execute(action, player, session.work);
            });
        } else if (!session.busy.get()) {
            publish(session, page, window, viewer, request);
        }
    }

    /** 发出开窗标记或完整的一帧。所有图标走普通菜单的模型回退，仅提取允许显示的字段。 */
    private void publish(Session session, Page page, LargeMenuWindow window, Player viewer,
                         @Nullable ILargeMenuPacket request) {
        var active = channel;
        if (active == null || !window.offer.capability().equals(active.capability(session.player))) {
            fallback(session, page, window);
            return;
        }
        boolean offering = request == null && !window.executing;
        try {
            if (offering) {
                active.send(viewer, window.offer);
            } else {
                if (!(request instanceof ILargeMenuPacket.Attach)) {
                    session.revision++;
                }
                window.prepare(request, session.revision);
                var frames = window.frames(button -> {
                    var item = button.createIcon();
                    applyModelFallback(item, viewer, session);
                    return item;
                });
                if (!current(session, viewer) || session.page != page || page.work.isClosed()) {
                    return;
                }
                for (var frame : frames) {
                    active.send(viewer, frame);
                }
            }
            long revision = session.revision;
            window.waiting(page.work.track(execution.runForPlayerLater(session.player, 60, player -> {
                if (current(session, player) && session.page == page && page.large == window
                        && session.revision == revision && window.pending(offering)) {
                    fallback(session, page, window);
                }
            })));
        } catch (IllegalArgumentException | IllegalStateException failure) {
            logger().log(Level.WARNING, "增强菜单无法完整显示，退回普通分页。", failure);
            fallback(session, page, window);
        }
    }

    /** 保留原有窗口、权限和普通页码，撤销增强资格后再回实体域绘制，关窗或换页不再重开。 */
    private void fallback(Session session, Page page, LargeMenuWindow window) {
        if (session.page != page || page.large != window || page.work.isClosed()) {
            return;
        }
        page.large = null;
        page.work.track(render(session, page, ignored -> window.grid.fallback.get(), false))
                .whenComplete((ignored, error) -> {
                    if (error != null && !page.work.isClosed()) {
                        if (!(TaskFuture.unwrapException(error) instanceof CancellationException)) {
                            logger().log(Level.WARNING, "恢复普通分页失败，正在关闭菜单。", TaskFuture.unwrapException(error));
                        }
                        page.closeOnFailure.accept(page);
                    }
                });
    }

    /** 只关闭对应标识的会话；已退休的句柄立即完成。 */
    private CompletionStage<Void> close(FoliaOnlinePlayerRef player, UUID sessionId) {
        return ownedSessions.stream()
                .filter(session -> session.player.uuid().equals(player.uuid()) && session.id.equals(sessionId))
                .findFirst().map(this::closeSession).orElseGet(() -> CompletableFuture.completedFuture(null));
    }

    /**
     * 关闭该玩家尚未结束的本服务会话，包括被替换但仍显示的旧窗口。
     * 已打开的新会话不会被旧关闭请求影响。
     *
     * @param player 玩家身份
     * @return 对应窗口关闭完成阶段；没有会话时立即完成
     */
    public CompletionStage<Void> close(FoliaOnlinePlayerRef player) {
        Objects.requireNonNull(player, "菜单玩家身份不能为空。");
        List<Session> snapshot;
        synchronized (this) {
            snapshot = ownedSessions.stream()
                    .filter(session -> session.player.uuid().equals(player.uuid())).toList();
        }
        var closing = snapshot.stream()
                .map(this::closeSession)
                .toArray(CompletionStage<?>[]::new);
        return ScopedStage.allOf(closing);
    }

    /**
     * 停止接收新菜单并在各玩家实体域关闭窗口。运行期间停用本组件时，
     * 应组合此阶段成功完成后再调用 {@link #close()}，以完成跨区域窗口清理。
     * 调度失败的窗口继续受本服务保护，调用方可在恢复执行条件后显式再次关闭。
     *
     * @return 全部关闭阶段，任一实体调度或关闭失败时异常完成
     */
    public CompletionStage<Void> closeAll() {
        List<Session> snapshot;
        synchronized (this) {
            stopAccepting();
            snapshot = List.copyOf(ownedSessions);
        }
        var closing = snapshot.stream()
                .map(this::closeSession)
                .toArray(CompletionStage<?>[]::new);
        return ScopedStage.allOf(closing);
    }

    /**
     * 完整停服时的同步资源释放入口。尝试关闭尚存窗口并结束会话，
     * 然后注销监听器；关闭任务是否还能运行由 Folia 停服阶段决定。
     * 运行期间停用组件须先完成 {@link #closeAll()}。
     */
    @Override
    protected void closeSessions() {
        for (Session session : List.copyOf(ownedSessions)) {
            closeSession(session).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger().log(Level.FINE, "插件关闭期间菜单窗口结束调度。", failure);
                }
            });
            session.retire();
        }
        sessions.clear();
        ownedSessions.clear();
        loaded.clear();
        packId = null;
        var active = channel;
        channel = null;
        if (active != null) {
            active.close();
        }
    }

    /**
     * 取消全部物品移动并尊重已有拒绝。Shift 左右键只交给显式开启的只读上栏按钮。
     *
     * @param event 玩家库存点击
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof MenuHolder holder)
                || !holder.serviceId.equals(serviceId)) {
            return;
        }
        boolean denied = event.isCancelled();
        event.setCancelled(true);
        if (denied || !accepting() || !(event.getWhoClicked() instanceof Player player)
                || !holder.owner.equals(player.getUniqueId())) {
            return;
        }
        Session session = sessions.get(holder.owner);
        if (session == null || !session.id.equals(holder.sessionId) || session.closing.get()) {
            return;
        }
        ClickType click = event.getClick();
        boolean shift = click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT;
        if (!shift && click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }
        int slot = event.getRawSlot();
        var page = session.page;
        if (session.busy.get() || session.enhanced != null || page != null && !page.first.isDone()) {
            return;
        }
        var deposit = page == null ? null : page.deposit;
        if (shift) {
            var top = event.getView().getTopInventory();
            if (deposit != null || slot < 0 || slot >= top.getSize() || event.getClickedInventory() != top
                    || event.getAction() != InventoryAction.MOVE_TO_OTHER_INVENTORY
                    || !player.getItemOnCursor().isEmpty()) {
                return;
            }
        } else if (deposit != null) {
            var view = event.getView();
            var expected = click == ClickType.LEFT ? InventoryAction.PICKUP_ALL : InventoryAction.PICKUP_HALF;
            if (event.getAction() != expected || !player.getItemOnCursor().isEmpty() || slot < 0) {
                return;
            }
            int size = view.getTopInventory().getSize();
            if (slot >= size) {
                var inventory = player.getInventory();
                if (slot >= size + 36 || view.getBottomInventory() != inventory
                        || event.getClickedInventory() != inventory || view.convertSlot(slot) != event.getSlot()) {
                    return;
                }
                var selection = deposit.capture(player, slot, event.getSlot(), click);
                if (selection != null) {
                    dispatch(session, page, borrowed -> {
                        deposit.select(borrowed, selection);
                        page.invalidate();
                        return CompletableFuture.completedFuture(null);
                    });
                }
                return;
            }
            if (event.getClickedInventory() != view.getTopInventory()) {
                return;
            }
        }
        var button = session.buttons.get(slot);
        if (button == null || shift && !button.acceptsShiftClicks() || deposit != null && !button.hasAction()) {
            return;
        }
        var request = new FoliaMenuClick(session.player, session.id, slot, click);
        dispatch(session, page, borrowed -> {
            if (deposit != null) {
                page.invalidate();
                if (!deposit.consume(borrowed, slot, click)) {
                    return CompletableFuture.completedFuture(null);
                }
            }
            return button.execute(request, borrowed, session.work);
        });
    }

    /** 所有入口共用同一个动作锁和权限边界，排队过程中换窗、换页和修订变化都会淘汰旧动作。 */
    private void dispatch(Session session, @Nullable Page page, Function<Player, CompletionStage<Void>> action) {
        if (!session.busy.compareAndSet(false, true)) {
            return;
        }
        long revision = session.revision;
        try {
            var launch = execution.supplyForPlayer(session.player, borrowed -> {
                if (!current(session, borrowed) || session.page != page || session.revision != revision) {
                    throw new CancellationException("菜单按钮所属会话已失效。");
                }
                requirePermission(session.permission, borrowed, true);
                requirePermission(session.pagePermission, borrowed, true);
                return action.apply(borrowed);
            });
            ScopedStage.from(session.work.track(launch)).thenCompose(stage -> stage)
                    .whenComplete((ignored, failure) -> finishAction(session, failure));
        } catch (RuntimeException exception) {
            finishAction(session, exception);
        }
    }

    /** 只读窗口连同背包一起拒绝整次拖动，不接管原版光标。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof MenuHolder holder
                && holder.serviceId.equals(serviceId)) {
            event.setCancelled(true);
        }
    }

    /** @param event 已经关闭的玩家库存视图 */
    @EventHandler
    public void onClosed(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof MenuHolder holder
                && holder.serviceId.equals(serviceId)
                && holder.owner.equals(event.getPlayer().getUniqueId())) {
            sessions.remove(holder.owner, holder.session);
            holder.session.retire();
        }
    }

    /** @param event 已退出的玩家 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        var leaving = connection(event.getPlayer());
        if (leaving == null) {
            return;
        }
        loaded.remove(leaving);
        var active = channel;
        if (active != null) {
            active.disconnect(leaving);
        }
        UUID playerId = leaving.uuid();
        for (Session session : List.copyOf(ownedSessions)) {
            if (session.player.uuid().equals(playerId)
                    && (session.player.connectionId() == null || session.player.equals(leaving))) {
                sessions.remove(playerId, session);
                session.retire();
            }
        }
    }

    /**
     * 按会话标识关闭窗口，完成阶段可供全局停用流程组合。
     */
    /** 当前连接撤回菜单通道时只释放该连接的增强视图，原版分页仍然可用。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onMenuChannelRemoved(PlayerUnregisterChannelEvent event) {
        var active = channel;
        if (active == null || !ILargeMenuPacket.CHANNEL.equals(event.getChannel())) {
            return;
        }
        var player = connection(event.getPlayer());
        if (player == null) {
            return;
        }
        active.disconnect(player);
        var session = sessions.get(player.uuid());
        if (session != null && player.equals(session.player)) {
            var page = session.page;
            if (page != null && page.large != null) {
                fallback(session, page, page.large);
            }
        }
    }

    private CompletionStage<Void> closeSession(Session session) {
        return closeSession(session, null);
    }

    /** 失效页的关闭申请与切页共用同一把锁，不关闭其后成功接管窗口的新页。 */
    private CompletionStage<Void> closeSession(Session session, @Nullable Page failed) {
        CompletableFuture<Void> attempt;
        synchronized (session) {
            if (failed != null && session.page != failed) {
                return CompletableFuture.completedFuture(null);
            }
            if (session.closed.isDone()) {
                return ScopedStage.readOnly(session.closed);
            }
            if (session.closeAttempt != null) {
                return ScopedStage.readOnly(session.closeAttempt);
            }
            session.closing.set(true);
            attempt = new CompletableFuture<>();
            session.closeAttempt = attempt;
        }
        session.stopAction();
        try {
            execution.runForPlayer(session.player, borrowed -> {
                if (borrowed.getOpenInventory().getTopInventory().getHolder(false) instanceof MenuHolder holder
                        && holder.serviceId.equals(serviceId) && holder.sessionId.equals(session.id)) {
                    borrowed.closeInventory();
                }
            }).whenComplete((ignored, failure) -> finishClose(session, attempt, failure));
        } catch (RuntimeException exception) {
            finishClose(session, attempt, exception);
        }
        return ScopedStage.readOnly(attempt);
    }

    /** 只在确认窗口已关闭或不再显示时释放所有权，失败仅结束本次关闭尝试。 */
    private void finishClose(Session session, CompletableFuture<Void> attempt, @Nullable Throwable failure) {
        if (failure == null) {
            sessions.remove(session.player.uuid(), session);
            session.retire();
        } else {
            synchronized (session) {
                if (session.closeAttempt == attempt) {
                    session.closeAttempt = null;
                }
            }
            attempt.completeExceptionally(failure);
        }
    }

    /** 成功后立即允许新页接收点击。失败反馈需要在玩家域确认原窗口仍然显示。 */
    private void finishAction(Session session, @Nullable Throwable failure) {
        if (session.work.isClosed()) {
            return;
        }
        var enhanced = session.enhanced;
        if (failure == null && (enhanced == null || !enhanced.executing)) {
            session.releaseAction();
            return;
        }
        try {
            var feedback = execution.runForPlayer(session.player, borrowed -> {
                if (!current(session, borrowed)) {
                    return;
                }
                session.releaseAction();
                var page = session.page;
                if (enhanced != null && enhanced.executing && page != null && page.large == enhanced) {
                    requirePermission(session.permission, borrowed, true);
                    requirePermission(session.pagePermission, borrowed, true);
                    publish(session, page, enhanced, borrowed, null);
                }
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    logger().log(Level.WARNING, "执行菜单按钮失败。", TaskFuture.unwrapException(failure));
                    borrowed.sendMessage(messages.text("menu.teaneko.action_failed"));
                }
            });
            ScopedStage.from(session.work.track(feedback)).whenComplete((ignored, dispatchFailure) -> {
                if (dispatchFailure != null && sessions.remove(session.player.uuid(), session)) {
                    logger().log(Level.FINE, "菜单动作结束后无法继续访问玩家实体，已停止接收按钮。", dispatchFailure);
                    session.stopAction();
                }
            });
        } catch (RuntimeException exception) {
            sessions.remove(session.player.uuid(), session);
            logger().log(Level.FINE, "菜单动作结束后的实体调度未能提交，已停止接收按钮。", exception);
            session.stopAction();
        }
    }

    /** 只在实体域调用。撤权时只关闭已确认属于本会话的窗口，不影响首屏打开前的其他库存。 */
    private void requirePermission(String permission, Player player, boolean displayed) {
        if (permission.isEmpty() || player.hasPermission(permission)) {
            return;
        }
        if (displayed) {
            player.sendMessage(messages.text("menu.teaneko.revoked"));
            player.closeInventory();
            throw new CancellationException("菜单权限已撤销。");
        }
        throw new SecurityException(messages.text("menu.teaneko.denied"));
    }

    /** @return 当前菜单服务启动时读取的语言快照，供同包分页布局复用 */
    FoliaMessages messages() {
        return messages;
    }

    /** 当前回调位于玩家实体域，重新确认会话和打开的库存身份。 */
    private boolean current(Session session, Player player) {
        return accepting() && !session.closing.get() && sessions.get(session.player.uuid()) == session
                && player.getOpenInventory().getTopInventory().getHolder(false) instanceof MenuHolder holder
                && holder.serviceId.equals(serviceId) && holder.sessionId.equals(session.id);
    }

    /**
     * 在同一次加锁中决定显示当前数据、仅显示加载提示或保留上一帧。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private enum Frame {
        DATA, LOADING, SKIP
    }

    /**
     * 单页最多保留一次在途读取和一个待刷新标记。业务订阅、查询与实体调度均在锁外执行。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.8.0
     * @version MC-1.9.0
     */
    private static final class Page implements AutoCloseable {
        private final AtomicBoolean busy;
        private final @Nullable String permission;
        private final Function<Page, CompletionStage<Void>> refresh;
        private final Consumer<Page> closeOnFailure;
        private final Logger logger;
        private final boolean watched;
        private final boolean openedByAction;
        private final CompletableFuture<Void> first = new CompletableFuture<>();
        private final StageScope work = new StageScope();
        private @Nullable AutoCloseable registration;
        private @Nullable DepositPage<?> deposit;
        private @Nullable LargeMenuWindow large;
        private boolean running = true;
        private boolean dirty;
        private boolean replacedWatch;
        private boolean writing;
        private boolean loading;

        private Page(AtomicBoolean busy, @Nullable String permission, boolean watched, Logger logger,
                     Function<Page, CompletionStage<Void>> refresh, Consumer<Page> closeOnFailure) {
            this.busy = busy;
            this.permission = permission;
            this.refresh = refresh;
            this.closeOnFailure = closeOnFailure;
            this.logger = logger;
            this.watched = watched;
            this.openedByAction = busy.get();
        }

        /** 登记期间可能同步通知或关窗。先接管句柄，再合并为一次首屏读取。 */
        private void start(@Nullable Function<Runnable, AutoCloseable> subscribe) {
            if (work.isClosed()) {
                return;
            }
            try {
                var handle = subscribe == null ? null : Objects.requireNonNull(subscribe.apply(this::invalidate),
                        "动态菜单订阅必须返回退订句柄。");
                synchronized (this) {
                    registration = handle;
                    running = false;
                }
                if (work.isClosed()) {
                    close();
                } else {
                    invalidate();
                }
            } catch (RuntimeException failure) {
                finish(failure);
            }
        }

        /** 任意域都可触发，不访问玩家或库存。 */
        private void invalidate() {
            synchronized (this) {
                dirty = true;
            }
            drain();
        }

        /** 首次切页可能就是当前点击的动作，其后只在动作结束时应用积压的刷新。 */
        private void drain() {
            synchronized (this) {
                if (running || !dirty || work.isClosed() || waitingForClick()) {
                    return;
                }
                running = true;
                dirty = false;
            }
            try {
                work.track(refresh.apply(this)).whenComplete((ignored, failure) -> finish(failure));
            } catch (RuntimeException failure) {
                finish(failure);
            }
        }

        /** 主动翻页可使旧按钮失效，后台通知则等已受理的点击结束后再提交。 */
        private boolean waitingForClick() {
            return watched && busy.get() && (first.isDone() || !openedByAction);
        }

        /** 首次异步读取被连续通知赶上时先撤掉旧操作并结束导航，保留补读标记。现场取数已含此前变更。 */
        private synchronized Frame frame(boolean queried) {
            if (work.isClosed()) {
                return Frame.SKIP;
            }
            if (waitingForClick()) {
                dirty = true;
                return Frame.SKIP;
            }
            if (queried && dirty) {
                return first.isDone() ? Frame.SKIP : Frame.LOADING;
            }
            dirty = false;
            return Frame.DATA;
        }

        /** 动态首屏未建立或库存只写入一部分时不能留下旧动作。普通查询失败仍保留完整的上一帧。 */
        private void finish(@Nullable Throwable failure) {
            if (failure != null && !work.isClosed()) {
                boolean initial = first.completeExceptionally(failure);
                if (!initial && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    logger.log(Level.WARNING, "刷新菜单页面失败。", TaskFuture.unwrapException(failure));
                }
                if (writing || loading || initial && (watched || replacedWatch)) {
                    closeOnFailure.accept(this);
                } else if (initial) {
                    close();
                }
            }
            synchronized (this) {
                running = false;
            }
            drain();
        }

        /** 取消独占工作并只撤回本页的订阅。 */
        @Override
        public void close() {
            work.close();
            first.cancel(false);
            AutoCloseable handle;
            synchronized (this) {
                handle = registration;
                registration = null;
            }
            if (handle != null) {
                try {
                    handle.close();
                } catch (Exception failure) {
                    logger.log(Level.WARNING, "注销菜单页面订阅失败。", failure);
                }
            }
        }
    }

    /**
     * 菜单视图拥有的身份和库存。服务映射不会持有本对象。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.0.0
     * @version MC-1.1.0
     */
    private static final class MenuHolder implements InventoryHolder {
        private final UUID serviceId;
        private final UUID owner;
        private final UUID sessionId;
        private final Session session;
        private final Inventory inventory;

        private MenuHolder(UUID serviceId, Session session, IFoliaInventoryMenu menu) {
            this.serviceId = serviceId;
            this.owner = session.player.uuid();
            this.sessionId = session.id;
            this.session = session;
            this.inventory = menu.createInventory(this);
            if (inventory.getSize() != menu.size() || inventory.getHolder(false) != this) {
                throw new IllegalArgumentException("菜单布局必须使用指定的会话所有者和槽位大小。");
            }
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /**
     * 跨执行域可见的单次打开状态，所有玩家状态读取均在外部实体回调执行。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.0.0
     * @version MC-1.9.0
     */
    private static final class Session {
        private final UUID id = UUID.randomUUID();
        private final FoliaOnlinePlayerRef player;
        private final String permission;
        // 仅在所属玩家实体域随布局切换，普通翻页仍受子页面权限保护。
        private String pagePermission = "";
        private volatile @Nullable FoliaOnlinePlayerRef packConnection;
        private volatile Map<Integer, FoliaMenuButton> buttons = Map.of();
        private volatile @Nullable Page page;
        private volatile @Nullable LargeMenuWindow enhanced;
        private long revision;
        private final AtomicBoolean busy = new AtomicBoolean();
        private final AtomicBoolean closing = new AtomicBoolean();
        private final CompletableFuture<Void> opened = new CompletableFuture<>();
        private final CompletableFuture<Void> closed = new CompletableFuture<>();
        private @Nullable CompletableFuture<Void> closeAttempt;
        private final StageScope work = new StageScope();

        private Session(FoliaOnlinePlayerRef player, String permission) {
            this.player = player;
            this.permission = permission;
        }

        /** 动作可在任意域完成。这里只解除串行占用并通知当前页面，不借用玩家或库存。 */
        private void releaseAction() {
            busy.set(false);
            var current = page;
            if (current != null) {
                current.drain();
            }
        }

        /** 与关闭并发时，后到的订阅也必须注销。退订可能触发业务回调，不持会话锁执行。 */
        private void changePage(@Nullable Page next) {
            Page previous;
            synchronized (this) {
                if (next != null && (closing.get() || work.isClosed())) {
                    previous = next;
                } else {
                    previous = page;
                    if (next != null && previous != null) {
                        next.replacedWatch = previous.watched || enhanced != null;
                    }
                    page = next;
                }
            }
            if (previous != null) {
                previous.close();
            }
        }

        /** 只撤回窗口工作与按钮观察，实际关闭库存的调度独立于此范围。 */
        private void stopAction() {
            opened.completeExceptionally(new CancellationException("菜单会话已经关闭。"));
            work.close();
            changePage(null);
        }

        /** 关闭事件、退出和替换都汇入相同的幂等结束操作。 */
        private void retire() {
            closing.set(true);
            stopAction();
            CompletableFuture<Void> pendingClose;
            closed.complete(null);
            synchronized (this) {
                pendingClose = closeAttempt;
            }
            if (pendingClose != null) {
                pendingClose.complete(null);
            }
        }
    }
}
