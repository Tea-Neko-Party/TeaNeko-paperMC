package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.menu.api.IFoliaInventoryMenu;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 管理每名玩家的只读菜单与异步按钮动作。玩家和库存仅在实体回调期间借用，
 * 服务分别跟踪最新请求与仍拥有窗口或排队任务的会话，替换不会提前放弃旧窗口的关闭责任。
 * 会话仅保存身份、定义和完成阶段。依赖优先级为 900 的执行域服务。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 500, dependsOn = FoliaExecutionService.class)
public final class FoliaMenuService implements ITeaNekoInitializer, Listener {
    private final FoliaExecutionService execution;
    private final UUID serviceId = UUID.randomUUID();
    private final ConcurrentMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Set<Session> ownedSessions = ConcurrentHashMap.newKeySet();
    private volatile boolean accepting;
    private boolean registered;
    private Logger logger = Logger.getLogger(FoliaMenuService.class.getName());

    /** @param execution 玩家实体域调度服务 */
    public FoliaMenuService(FoliaExecutionService execution) {
        this.execution = Objects.requireNonNull(execution, "菜单执行域服务不能为空。");
    }

    /**
     * 在 Global Region 注册库存和退出监听器。
     *
     * @param plugin 当前插件
     */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (registered) {
            throw new IllegalStateException("菜单服务已经初始化。");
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
     * 打开菜单并返回可供异步业务更新的会话句柄。
     * @param player 玩家安全身份
     * @param menu 不可变库存菜单声明
     * @return 实际打开后的会话；旧请求被替换时异常完成
     */
    public CompletionStage<FoliaMenuSession> openSession(FoliaOnlinePlayerRef player, IFoliaInventoryMenu menu) {
        return openSession(player, menu, null);
    }

    /** 同一入口负责首次打开与按旧会话标识进行的响应式替换。 */
    private CompletionStage<FoliaMenuSession> openSession(FoliaOnlinePlayerRef player, IFoliaInventoryMenu menu,
                                                         @Nullable UUID expected) {
        Objects.requireNonNull(player, "菜单玩家身份不能为空。");
        Objects.requireNonNull(menu, "菜单定义不能为空。");
        Session session = new Session(player, menu);
        Session previous;
        synchronized (this) {
            if (!accepting) {
                return CompletableFuture.failedStage(new IllegalStateException("菜单服务尚未启动或正在关闭。"));
            }
            Session current = sessions.get(player.uuid());
            if (expected != null && (current == null || !current.id.equals(expected) || current.closing.get())) {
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
            execution.runForPlayer(player, borrowed -> {
                if (!accepting || sessions.get(player.uuid()) != session || session.closing.get()) {
                    throw new CancellationException("菜单打开请求已失效。");
                }
                var holder = new MenuHolder(serviceId, session);
                for (var button : session.buttons.entrySet()) {
                    holder.inventory.setItem(button.getKey(), button.getValue().createIcon());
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
            }).whenComplete((ignored, failure) -> {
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
        return session.opened.thenApply(ignored -> new FoliaMenuSession(
                this, player, session.id, session.closed.minimalCompletionStage())).minimalCompletionStage();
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
        return execution.runForPlayer(player, borrowed -> {
            Session session = sessions.get(player.uuid());
            if (session == null || !session.id.equals(sessionId) || !current(session, borrowed)) {
                throw new CancellationException("待更新的菜单会话已失效。");
            }
            ItemStack[] contents = new ItemStack[session.menu.size()];
            for (var entry : snapshot.entrySet()) {
                int slot = entry.getKey();
                if (slot < 0 || slot >= contents.length) {
                    throw new IllegalArgumentException("菜单按钮槽位超出范围：" + slot);
                }
                contents[slot] = entry.getValue().createIcon();
            }
            borrowed.getOpenInventory().getTopInventory().setContents(contents);
            session.buttons = snapshot;
            session.revision++;
        });
    }

    /** 按句柄替换窗口，旧句柄不能替换新的玩家会话。 */
    CompletionStage<FoliaMenuSession> replace(FoliaOnlinePlayerRef player, UUID sessionId, IFoliaInventoryMenu menu) {
        return openSession(player, menu, sessionId);
    }

    /** 只关闭对应标识的会话；已退休的句柄立即完成。 */
    CompletionStage<Void> close(FoliaOnlinePlayerRef player, UUID sessionId) {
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
        CompletableFuture<?>[] closing = snapshot.stream()
                .map(session -> closeSession(session).toCompletableFuture())
                .toArray(CompletableFuture<?>[]::new);
        return CompletableFuture.allOf(closing).minimalCompletionStage();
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
            accepting = false;
            snapshot = List.copyOf(ownedSessions);
        }
        CompletableFuture<?>[] closing = snapshot.stream()
                .map(session -> closeSession(session).toCompletableFuture())
                .toArray(CompletableFuture<?>[]::new);
        return CompletableFuture.allOf(closing).minimalCompletionStage();
    }

    /**
     * 完整停服时的同步资源释放入口。尝试关闭尚存窗口并结束会话，
     * 然后注销监听器；关闭任务是否还能运行由 Folia 停服阶段决定。
     * 运行期间停用组件须先完成 {@link #closeAll()}。
     */
    @Override
    public synchronized void close() {
        accepting = false;
        if (!registered) {
            return;
        }
        for (Session session : List.copyOf(ownedSessions)) {
            closeSession(session).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger.log(Level.FINE, "插件关闭期间菜单窗口结束调度。", failure);
                }
            });
            session.retire();
        }
        sessions.clear();
        ownedSessions.clear();
        HandlerList.unregisterAll(this);
        registered = false;
    }

    /**
     * 取消菜单视图中的全部物品移动，仅把未被其他扩展取消的普通左右键交给按钮。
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
        if (denied || !accepting || !(event.getWhoClicked() instanceof Player player)
                || !holder.owner.equals(player.getUniqueId())) {
            return;
        }
        Session session = sessions.get(holder.owner);
        if (session == null || !session.id.equals(holder.sessionId) || session.closing.get()) {
            return;
        }
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }
        int slot = event.getRawSlot();
        FoliaMenuButton button = session.buttons.get(slot);
        if (button == null || !session.busy.compareAndSet(false, true)) {
            return;
        }
        var result = new CompletableFuture<Void>();
        session.action = result;
        if (session.closing.get()) {
            result.completeExceptionally(new CancellationException("菜单动作所属会话已经关闭。"));
            return;
        }
        var request = new FoliaMenuClick(session.player, session.id, slot, click);
        long revision = session.revision;
        try {
            // 库存事件内直接改变窗口不受服务端支持，下一次 Entity 回调再启动扩展动作。
            execution.supplyForPlayer(session.player, borrowed -> {
                if (!current(session, borrowed) || session.revision != revision) {
                    throw new CancellationException("菜单按钮所属会话已失效。");
                }
                return button.execute(request);
            }).thenCompose(stage -> stage).whenComplete((ignored, failure) -> {
                if (failure == null) {
                    result.complete(null);
                } else {
                    result.completeExceptionally(failure);
                }
            });
        } catch (RuntimeException exception) {
            result.completeExceptionally(exception);
        }
        result.whenComplete((ignored, failure) -> finishAction(session, failure));
    }

    /** @param event 菜单视图中的拖拽 */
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
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        sessions.remove(playerId);
        for (Session session : List.copyOf(ownedSessions)) {
            if (session.player.uuid().equals(playerId)) {
                session.retire();
            }
        }
    }

    /**
     * 按会话标识关闭窗口，完成阶段可供全局停用流程组合。
     */
    private CompletionStage<Void> closeSession(Session session) {
        CompletableFuture<Void> attempt;
        synchronized (session) {
            if (session.closed.isDone()) {
                return session.closed.minimalCompletionStage();
            }
            if (session.closeAttempt != null) {
                return session.closeAttempt.minimalCompletionStage();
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
        return attempt.minimalCompletionStage();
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

    /**
     * 动作完成后再次进入玩家域，只有原会话仍显示时才解除忙碌并反馈错误。
     */
    private void finishAction(Session session, @Nullable Throwable failure) {
        if (session.closing.get()) {
            return;
        }
        try {
            execution.runForPlayer(session.player, borrowed -> {
                if (!current(session, borrowed)) {
                    return;
                }
                session.busy.set(false);
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    logger.log(Level.WARNING, "执行菜单按钮失败。", TaskFuture.unwrapException(failure));
                    borrowed.sendMessage("菜单操作失败，请稍后重试。");
                }
            }).whenComplete((ignored, dispatchFailure) -> {
                if (dispatchFailure != null && sessions.remove(session.player.uuid(), session)) {
                    logger.log(Level.FINE, "菜单动作结束后无法继续访问玩家实体，已停止接收按钮。", dispatchFailure);
                    session.stopAction();
                }
            });
        } catch (RuntimeException exception) {
            sessions.remove(session.player.uuid(), session);
            logger.log(Level.FINE, "菜单动作结束后的实体调度未能提交，已停止接收按钮。", exception);
            session.stopAction();
        }
    }

    /** 当前回调位于玩家实体域，重新确认会话和打开的库存身份。 */
    private boolean current(Session session, Player player) {
        return accepting && !session.closing.get() && sessions.get(session.player.uuid()) == session
                && player.getOpenInventory().getTopInventory().getHolder(false) instanceof MenuHolder holder
                && holder.serviceId.equals(serviceId) && holder.sessionId.equals(session.id);
    }

    /**
     * 菜单视图拥有的身份和库存。服务映射不会持有本对象。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class MenuHolder implements InventoryHolder {
        private final UUID serviceId;
        private final UUID owner;
        private final UUID sessionId;
        private final Session session;
        private final Inventory inventory;

        private MenuHolder(UUID serviceId, Session session) {
            this.serviceId = serviceId;
            this.owner = session.player.uuid();
            this.sessionId = session.id;
            this.session = session;
            this.inventory = session.menu.createInventory(this);
            if (inventory.getSize() != session.menu.size() || inventory.getHolder(false) != this) {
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
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Session {
        private final UUID id = UUID.randomUUID();
        private final FoliaOnlinePlayerRef player;
        private final IFoliaInventoryMenu menu;
        private volatile Map<Integer, FoliaMenuButton> buttons;
        private long revision;
        private final AtomicBoolean busy = new AtomicBoolean();
        private final AtomicBoolean closing = new AtomicBoolean();
        private final CompletableFuture<Void> opened = new CompletableFuture<>();
        private final CompletableFuture<Void> closed = new CompletableFuture<>();
        private @Nullable CompletableFuture<Void> closeAttempt;
        private volatile @Nullable CompletableFuture<Void> action;

        private Session(FoliaOnlinePlayerRef player, IFoliaInventoryMenu menu) {
            this.player = player;
            this.menu = menu;
            this.buttons = Map.copyOf(menu.buttons());
            if (menu.size() < 1) {
                throw new IllegalArgumentException("菜单必须至少声明一个槽位。");
            }
            for (int slot : buttons.keySet()) {
                if (slot < 0 || slot >= menu.size()) {
                    throw new IllegalArgumentException("菜单按钮槽位超出范围：" + slot);
                }
            }
        }

        /** 终止框架持有的动作观察阶段，扩展持有的实际异步资源由扩展收尾。 */
        private void stopAction() {
            opened.completeExceptionally(new CancellationException("菜单会话已经关闭。"));
            CompletableFuture<Void> pending = action;
            if (pending != null) {
                pending.completeExceptionally(new CancellationException("菜单动作所属会话已经关闭。"));
            }
        }

        /** 关闭事件、退出和替换都汇入相同的幂等结束操作。 */
        private void retire() {
            closing.set(true);
            stopAction();
            CompletableFuture<Void> pendingClose;
            synchronized (this) {
                closed.complete(null);
                pendingClose = closeAttempt;
            }
            if (pendingClose != null) {
                pendingClose.complete(null);
            }
        }
    }
}
