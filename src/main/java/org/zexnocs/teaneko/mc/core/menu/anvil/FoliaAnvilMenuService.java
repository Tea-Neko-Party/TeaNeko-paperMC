package org.zexnocs.teaneko.mc.core.menu.anvil;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.view.AnvilView;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 通过原生 AnvilView 提供只读图标与文本确认，禁止视图中的全部物品移动。
 * 原生视图没有自定义 Holder，输入图标中的随机会话标识用于重查归属；服务不保存库存或玩家。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 500, dependsOn = FoliaExecutionService.class)
public final class FoliaAnvilMenuService implements ITeaNekoInitializer, Listener {
    private static final NamespacedKey SESSION_KEY = new NamespacedKey("teanekomc", "anvil_menu_session");
    private final FoliaExecutionService execution;
    private final ConcurrentMap<UUID, Session> requests = new ConcurrentHashMap<>();
    private final ConcurrentMap<String, Session> owned = new ConcurrentHashMap<>();
    private volatile boolean accepting;
    private boolean registered;
    private Logger logger = Logger.getLogger(FoliaAnvilMenuService.class.getName());

    /** @param execution 玩家实体域服务 */
    public FoliaAnvilMenuService(FoliaExecutionService execution) {
        this.execution = Objects.requireNonNull(execution, "铁砧菜单执行域服务不能为空。");
    }

    /**
     * 在 Global Region 注册原生库存监听器。
     *
     * @param plugin 当前插件
     */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (registered) {
            throw new IllegalStateException("铁砧菜单服务已经初始化。");
        }
        logger = plugin.getLogger();
        try {
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
            registered = true;
            accepting = true;
        } catch (RuntimeException exception) {
            HandlerList.unregisterAll(this);
            throw exception;
        }
    }

    /**
     * 在玩家实体域打开独立铁砧视图。返回阶段在确认后完成，业务可继续组合异步操作。
     *
     * @param player 玩家身份
     * @param menu 输入定义
     * @return 一次确认结果；关闭、替换、离线或打开失败时异常结束
     */
    public CompletionStage<FoliaAnvilSubmit> open(FoliaOnlinePlayerRef player, FoliaAnvilMenu menu) {
        Objects.requireNonNull(player, "铁砧菜单玩家不能为空。");
        Objects.requireNonNull(menu, "铁砧菜单定义不能为空。");
        var session = new Session(player, menu);
        Session previous;
        synchronized (this) {
            if (!accepting) {
                return CompletableFuture.failedStage(new IllegalStateException("铁砧菜单服务尚未启动或正在关闭。"));
            }
            owned.put(session.id.toString(), session);
            previous = requests.put(player.uuid(), session);
        }
        if (previous != null) {
            previous.result.completeExceptionally(new CancellationException("铁砧输入已被新请求替换。"));
        }
        try {
            execution.runForPlayer(player, borrowed -> {
                if (!accepting || requests.get(player.uuid()) != session || session.closing.get()) {
                    throw new CancellationException("铁砧打开请求已经失效。");
                }
                AnvilView view = MenuType.ANVIL.builder().title(menu.title()).checkReachable(false).build(borrowed);
                try {
                    ItemStack input = menu.createInput();
                    input.editPersistentDataContainer(data -> data.set(
                            SESSION_KEY, PersistentDataType.STRING, session.id.toString()));
                    view.getTopInventory().setItem(0, input);
                    view.getTopInventory().setItem(2, menu.createConfirmation());
                    view.setRepairCost(0);
                    view.setRepairItemCountCost(0);
                    borrowed.openInventory(view);
                    if (!current(session, borrowed)) {
                        throw new CancellationException("铁砧打开被服务端或其他扩展取消。");
                    }
                } catch (RuntimeException exception) {
                    // 原生铁砧关闭会退回输入，任何失败路径都先删除本次创建的虚拟物品。
                    view.getTopInventory().clear();
                    if (borrowed.getOpenInventory() == view) {
                        borrowed.closeInventory();
                    }
                    throw exception;
                }
            }).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    retire(session, failure);
                }
            });
        } catch (RuntimeException exception) {
            retire(session, exception);
        }
        return session.result.minimalCompletionStage();
    }

    /**
     * 取消并关闭该玩家所有仍归服务持有的铁砧窗口，包括替换打开失败后遗留的旧窗口。
     *
     * @param player 玩家身份
     * @return 实体域窗口清理完成阶段，调度失败的窗口仍由服务保护，可再次显式取消
     */
    public CompletionStage<Void> cancel(FoliaOnlinePlayerRef player) {
        Objects.requireNonNull(player, "铁砧菜单玩家不能为空。");
        List<Session> snapshot = owned.values().stream()
                .filter(session -> session.player.uuid().equals(player.uuid())).toList();
        return CompletableFuture.allOf(snapshot.stream()
                .map(session -> cancelSession(session).toCompletableFuture())
                .toArray(CompletableFuture<?>[]::new)).minimalCompletionStage();
    }

    /**
     * 停止接收请求并清理全部虚拟物品。运行期间停用服务前必须组合本阶段成功完成。
     *
     * @return 全部窗口清理阶段
     */
    public CompletionStage<Void> cancelAll() {
        List<Session> snapshot;
        synchronized (this) {
            accepting = false;
            snapshot = List.copyOf(owned.values());
        }
        return CompletableFuture.allOf(snapshot.stream()
                .map(session -> cancelSession(session).toCompletableFuture())
                .toArray(CompletableFuture<?>[]::new)).minimalCompletionStage();
    }

    /**
     * 完整停服时尽力关闭窗口并结束结果。Folia 停服阶段不保证新实体任务可运行；
     * 运行中停用须先完成 {@link #cancelAll()}，避免原生铁砧退回虚拟物品。
     */
    @Override
    public synchronized void close() {
        accepting = false;
        if (!registered) {
            return;
        }
        List<Session> closing = List.copyOf(owned.values());
        cancelAll().whenComplete((ignored, failure) -> {
            if (failure != null) {
                logger.log(Level.FINE, "插件关闭期间铁砧窗口清理调度结束。", failure);
            }
            for (Session session : closing) {
                retire(session, new CancellationException("铁砧菜单服务已经关闭。"));
            }
        });
        for (Session session : closing) {
            session.result.completeExceptionally(new CancellationException("铁砧菜单服务已经关闭。"));
        }
        HandlerList.unregisterAll(this);
        registered = false;
    }

    /**
     * 每次输入变化后恢复只读确认图标，并将原生经验和材料成本归零。
     *
     * @param event 原生铁砧结果准备事件
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPrepare(PrepareAnvilEvent event) {
        Session session = identify(event.getInventory(), event.getView().getPlayer().getUniqueId());
        if (session != null) {
            event.setResult(session.menu.createConfirmation());
            event.getView().setRepairCost(0);
            event.getView().setRepairItemCountCost(0);
        }
    }

    /**
     * 取消整个视图的物品移动，只接受结果槽的普通左右键，文本在事件执行域捕获。
     *
     * @param event 库存点击
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView() instanceof AnvilView view) || !(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        Session session = identify(view.getTopInventory(), player.getUniqueId());
        if (session == null) {
            return;
        }
        boolean denied = event.isCancelled();
        event.setCancelled(true);
        String text = view.getRenameText();
        if (denied || !accepting || event.getRawSlot() != 2 || text == null || session.closing.get()
                || requests.get(player.getUniqueId()) != session
                || (event.getClick() != ClickType.LEFT && event.getClick() != ClickType.RIGHT)
                || !session.submitted.compareAndSet(false, true)) {
            return;
        }
        try {
            execution.runForPlayer(session.player, borrowed -> {
                if (!current(session, borrowed)) {
                    throw new CancellationException("铁砧确认所属窗口已经失效。");
                }
                borrowed.getOpenInventory().getTopInventory().clear();
                borrowed.closeInventory();
                requests.remove(session.player.uuid(), session);
                owned.remove(session.id.toString(), session);
                session.result.complete(new FoliaAnvilSubmit(session.player, session.id, text));
            }).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    session.result.completeExceptionally(failure);
                    session.closing.set(true);
                }
            });
        } catch (RuntimeException exception) {
            session.result.completeExceptionally(exception);
            session.closing.set(true);
        }
    }

    /** @param event 库存拖拽 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView() instanceof AnvilView
                && identify(event.getInventory(), event.getWhoClicked().getUniqueId()) != null) {
            event.setCancelled(true);
        }
    }

    /** 在原生窗口执行物品归还前删除虚拟槽，关闭和确认都不会获得图标物品。 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClosed(InventoryCloseEvent event) {
        Session session = identify(event.getInventory(), event.getPlayer().getUniqueId());
        if (session != null) {
            event.getInventory().clear();
            retire(session, new CancellationException("铁砧输入窗口已经关闭。"));
        }
    }

    /** @param event 玩家退出事件 */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        Session displayed = identify(player.getOpenInventory().getTopInventory(), player.getUniqueId());
        if (displayed != null) {
            player.getOpenInventory().getTopInventory().clear();
        }
        for (Session session : List.copyOf(owned.values())) {
            if (session.player.uuid().equals(player.getUniqueId())) {
                retire(session, new CancellationException("铁砧输入玩家已经离线。"));
            }
        }
    }

    /** 根据虚拟输入中的随机身份识别服务自己拥有的窗口，不解析未知标识。 */
    private @Nullable Session identify(Inventory inventory, UUID player) {
        ItemStack input = inventory.getItem(0);
        if (input == null || input.isEmpty()) {
            return null;
        }
        String token = input.getPersistentDataContainer().get(SESSION_KEY, PersistentDataType.STRING);
        Session session = token == null ? null : owned.get(token);
        return session != null && session.player.uuid().equals(player) ? session : null;
    }

    /** 在玩家实体域同时复核最新请求、服务状态和实际窗口身份。 */
    private boolean current(Session session, Player player) {
        return accepting && !session.closing.get() && requests.get(session.player.uuid()) == session
                && player.getOpenInventory() instanceof AnvilView
                && identify(player.getOpenInventory().getTopInventory(), player.getUniqueId()) == session;
    }

    /** 取消结果后按窗口身份清理；调度失败保留所有权和移动保护。 */
    private CompletionStage<Void> cancelSession(Session session) {
        session.closing.set(true);
        session.result.completeExceptionally(new CancellationException("铁砧输入已经取消。"));
        try {
            return execution.runForPlayer(session.player, borrowed -> {
                if (identify(borrowed.getOpenInventory().getTopInventory(), borrowed.getUniqueId()) == session) {
                    borrowed.getOpenInventory().getTopInventory().clear();
                    borrowed.closeInventory();
                }
                retire(session, new CancellationException("铁砧输入已经取消。"));
            });
        } catch (RuntimeException exception) {
            return CompletableFuture.failedStage(exception);
        }
    }

    /** 释放已确定不再拥有窗口的会话，并结束同一个结果阶段。 */
    private void retire(Session session, Throwable reason) {
        session.closing.set(true);
        requests.remove(session.player.uuid(), session);
        owned.remove(session.id.toString(), session);
        session.result.completeExceptionally(reason);
    }

    /**
     * 铁砧请求及其可观察结果，不保存 Bukkit 活对象。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Session {
        private final UUID id = UUID.randomUUID();
        private final FoliaOnlinePlayerRef player;
        private final FoliaAnvilMenu menu;
        private final AtomicBoolean submitted = new AtomicBoolean();
        private final AtomicBoolean closing = new AtomicBoolean();
        private final CompletableFuture<FoliaAnvilSubmit> result = new CompletableFuture<>();

        private Session(FoliaOnlinePlayerRef player, FoliaAnvilMenu menu) {
            this.player = player;
            this.menu = menu;
        }
    }
}
