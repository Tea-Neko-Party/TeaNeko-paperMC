package org.zexnocs.teaneko.mc.core.menu.editor;

import org.bukkit.Bukkit;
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
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplate;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateItem;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateText;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 在管理员实体域编辑菜单图标副本，始终取消原版物品移动。草稿只持有不可变模板数据，
 * 关闭窗口后可继续通过指令修改和保存；退出、替换草稿或停服时丢弃未保存内容。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@TeaNekoInitializer(priority = 450,
        dependsOn = {FoliaExecutionService.class, FoliaMenuTemplateService.class})
public final class FoliaMenuEditorService implements ITeaNekoInitializer, Listener {
    public static final String PERMISSION = "teaneko.menu.admin";

    private final FoliaExecutionService execution;
    private final FoliaMenuTemplateService templates;
    private final UUID serviceId = UUID.randomUUID();
    private final ConcurrentMap<UUID, Draft> drafts = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Window> windows = new ConcurrentHashMap<>();
    private final Set<Window> ownedWindows = ConcurrentHashMap.newKeySet();
    private final Set<Pending> pending = ConcurrentHashMap.newKeySet();
    private volatile boolean accepting;
    private boolean registered;
    private Logger logger = Logger.getLogger(FoliaMenuEditorService.class.getName());

    /**
     * @param execution 实体域执行入口
     * @param templates 模板快照与文件服务
     */
    public FoliaMenuEditorService(FoliaExecutionService execution, FoliaMenuTemplateService templates) {
        this.execution = Objects.requireNonNull(execution, "编辑器执行域服务不能为空。");
        this.templates = Objects.requireNonNull(templates, "编辑器模板服务不能为空。");
    }

    /** @param plugin 在 Global Region 注册编辑器监听器的插件 */
    @Override
    public synchronized void initialize(JavaPlugin plugin) {
        if (registered) {
            throw new IllegalStateException("菜单编辑器已经初始化。");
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
     * 新建尚未保存的空模板并打开编辑器，已有同名文件不会被覆盖。
     *
     * @param player 管理员身份
     * @param id 模板标识
     * @param rows 箱子行数
     * @return 实际打开并反馈完成的阶段
     */
    public CompletionStage<Void> create(FoliaOnlinePlayerRef player, String id, int rows) {
        return perform(player, borrowed -> {
            var template = new FoliaMenuTemplate(id, id, rows, Map.of());
            if (templates.find(id).isPresent()) {
                throw new IllegalArgumentException("模板已存在，请使用 /menutemplate edit " + id + "。");
            }
            replaceDraft(player, borrowed, new Draft(template, null));
            return CompletableFuture.completedFuture(null);
        });
    }

    /**
     * 从已发布模板开始新草稿，明确替换此前未保存的草稿。
     *
     * @param player 管理员身份
     * @param id 模板标识
     * @return 实际打开并反馈完成的阶段
     */
    public CompletionStage<Void> edit(FoliaOnlinePlayerRef player, String id) {
        return perform(player, borrowed -> {
            var template = templates.find(id)
                    .orElseThrow(() -> new IllegalArgumentException("找不到菜单模板：" + id));
            replaceDraft(player, borrowed, new Draft(template, template));
            return CompletableFuture.completedFuture(null);
        });
    }

    /**
     * @param player 管理员身份
     * @return 重新打开未保存草稿的阶段，没有草稿时异常结束
     */
    public CompletionStage<Void> reopen(FoliaOnlinePlayerRef player) {
        return perform(player, borrowed -> {
            show(player, borrowed, requireDraft(player.uuid()));
            return CompletableFuture.completedFuture(null);
        });
    }

    /**
     * 在实体域重新授权并捕获草稿，异步保存后回到实体域更新原版本。
     * 保存期间不接受草稿修改，冲突或文件失败会保留草稿供管理员处理。
     *
     * @param player 管理员身份
     * @return 文件保存、草稿更新与成功反馈均完成的阶段
     */
    public CompletionStage<Void> save(FoliaOnlinePlayerRef player) {
        return perform(player, borrowed -> {
            Draft draft = requireDraft(player.uuid());
            requireEditable(draft);
            FoliaMenuTemplate snapshot = draft.current;
            var attempt = new SaveAttempt(snapshot);
            draft.saving = attempt;
            CompletionStage<Void> saved;
            try {
                saved = templates.save(snapshot, draft.expected);
            } catch (RuntimeException exception) {
                draft.saving = null;
                throw exception;
            }
            return saved.handle((ignored, failure) -> {
                attempt.succeeded = failure == null;
                attempt.finished = true;
                return failure;
            }).thenCompose(failure ->
                    execution.runForPlayer(player, currentPlayer -> {
                        if (!accepting || drafts.get(player.uuid()) != draft) {
                            throw new CancellationException("菜单草稿已经结束，保存结果不再回写草稿。");
                        }
                        if (draft.saving == attempt) {
                            requireEditable(draft);
                        }
                        if (failure != null) {
                            throw new CompletionException(failure);
                        }
                        currentPlayer.sendMessage("菜单模板已保存：" + snapshot.id() + "。");
                    }));
        });
    }

    /**
     * @param player 管理员身份
     * @param name 名称覆盖，空值恢复捕获时的名称
     * @return 草稿更新及反馈完成阶段
     */
    public CompletionStage<Void> setName(FoliaOnlinePlayerRef player, @Nullable String name) {
        return change(player, (borrowed, draft) -> {
            FoliaMenuTemplateItem item = selectedItem(draft);
            put(draft, draft.selected, new FoliaMenuTemplateItem(item.data(), name, item.lore()));
            borrowed.sendMessage(name == null ? "已恢复选中图标的原名称。" : "已更新选中图标的名称。");
        });
    }

    /**
     * @param player 管理员身份
     * @param lore 描述行，空列表清除描述
     * @return 草稿更新及反馈完成阶段
     */
    public CompletionStage<Void> setLore(FoliaOnlinePlayerRef player, List<String> lore) {
        List<String> snapshot = List.copyOf(lore);
        return change(player, (borrowed, draft) -> {
            FoliaMenuTemplateItem item = selectedItem(draft);
            put(draft, draft.selected, new FoliaMenuTemplateItem(item.data(), item.name(), snapshot));
            borrowed.sendMessage("已更新选中图标的描述，共 " + snapshot.size() + " 行。");
        });
    }

    /**
     * @param player 管理员身份
     * @param title 新标题
     * @return 草稿及已打开窗口的标题更新阶段
     */
    public CompletionStage<Void> setTitle(FoliaOnlinePlayerRef player, String title) {
        return change(player, (borrowed, draft) -> {
            if (title.isBlank()) {
                throw new IllegalArgumentException("菜单标题不能为空白。");
            }
            FoliaMenuTemplateText.render(title);
            draft.current = new FoliaMenuTemplate(draft.current.id(), title,
                    draft.current.rows(), draft.current.slots());
            Window window = windows.get(player.uuid());
            if (window != null && current(window, borrowed)) {
                show(player, borrowed, draft);
            }
            borrowed.sendMessage("已更新菜单标题，使用 /menutemplate save 保存。");
        });
    }

    /**
     * @param player 管理员身份
     * @return 清除选中槽位并反馈的阶段
     */
    public CompletionStage<Void> clear(FoliaOnlinePlayerRef player) {
        return change(player, (borrowed, draft) -> {
            put(draft, draft.selected, null);
            borrowed.sendMessage("已清除槽位 " + (draft.selected + 1) + " 的图标。");
        });
    }

    /** 变更必须在玩家实体域重新授权，并且只刷新属于当前草稿的窗口。 */
    private CompletionStage<Void> change(FoliaOnlinePlayerRef player, BiConsumer<Player, Draft> action) {
        return perform(player, borrowed -> {
            Draft draft = requireDraft(player.uuid());
            requireEditable(draft);
            action.accept(borrowed, draft);
            Window window = windows.get(player.uuid());
            if (window != null && window.draft == draft && current(window, borrowed)) {
                render(borrowed.getOpenInventory().getTopInventory(), draft.current);
            }
            return CompletableFuture.completedFuture(null);
        });
    }

    /** 为指令和事件共享实体域边界，并在退出或关闭时结束所有公开的观察阶段。 */
    private CompletionStage<Void> perform(FoliaOnlinePlayerRef player,
                                         Function<Player, CompletionStage<Void>> action) {
        var result = new CompletableFuture<Void>();
        var operation = new Pending(player.uuid(), result);
        synchronized (this) {
            if (!accepting) {
                return CompletableFuture.failedStage(new IllegalStateException("菜单编辑器尚未就绪或已经关闭。"));
            }
            pending.add(operation);
        }
        result.whenComplete((ignored, failure) -> pending.remove(operation));
        try {
            execution.supplyForPlayer(player, borrowed -> {
                if (!accepting || result.isDone()) {
                    throw new CancellationException("菜单编辑操作已经结束。");
                }
                if (!borrowed.hasPermission(PERMISSION)) {
                    throw new SecurityException("你已没有菜单模板管理权限。");
                }
                return action.apply(borrowed);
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
        return result.minimalCompletionStage();
    }

    /** 保存中的草稿仍拥有异步写入，不能在写入结束前丢弃。 */
    private void replaceDraft(FoliaOnlinePlayerRef reference, Player player, Draft replacement) {
        Draft previous = drafts.get(reference.uuid());
        if (previous != null) {
            requireEditable(previous);
        }
        drafts.put(reference.uuid(), replacement);
        show(reference, player, replacement);
    }

    /** 在实体域创建独立窗口；窗口身份与草稿分离，正常关闭不会丢弃草稿。 */
    private void show(FoliaOnlinePlayerRef reference, Player player, Draft draft) {
        var window = new Window(reference, draft);
        var holder = new EditorHolder(serviceId, window);
        render(holder.inventory, draft.current);
        ownedWindows.add(window);
        window.closed.whenComplete((ignored, failure) -> ownedWindows.remove(window));
        windows.put(reference.uuid(), window);
        try {
            if (player.openInventory(holder.inventory) == null || !current(window, player)) {
                if (player.getOpenInventory().getTopInventory().getHolder(false) == holder) {
                    player.closeInventory();
                }
                throw new CancellationException("菜单编辑窗口未能打开。");
            }
            player.sendMessage("编辑 " + draft.current.id() + "：空手左键选槽，左键背包物品或持光标物品点上格复制，右键清除。");
            player.sendMessage("关闭窗口保留草稿；/menutemplate edit 重开，save 保存。退出或 create/edit <ID> 会丢弃未保存内容。");
        } catch (RuntimeException exception) {
            windows.remove(reference.uuid(), window);
            window.retire();
            throw exception;
        }
    }

    /** 图标反序列化和库存写入仅在该玩家实体域执行，渲染不触碰玩家库存与光标。 */
    private static void render(Inventory inventory, FoliaMenuTemplate template) {
        ItemStack[] icons = new ItemStack[template.rows() * 9];
        for (var entry : template.slots().entrySet()) {
            icons[entry.getKey()] = entry.getValue().createItem();
        }
        inventory.setContents(icons);
    }

    /** @throws IllegalStateException 玩家还没有草稿时抛出 */
    private Draft requireDraft(UUID playerId) {
        Draft draft = drafts.get(playerId);
        if (draft == null) {
            throw new IllegalStateException("没有菜单草稿，请先使用 /menutemplate create <ID> 或 edit <ID>。");
        }
        return draft;
    }

    /**
     * 在实体域结算已完成的文件结果。即使上次反馈调度失败，下次编辑也可恢复草稿状态。
     *
     * @throws IllegalStateException 文件保存尚未结束时抛出
     */
    private static void requireEditable(Draft draft) {
        SaveAttempt saving = draft.saving;
        if (saving != null) {
            if (!saving.finished) {
                throw new IllegalStateException("菜单模板正在保存，请等待本次保存结束。");
            }
            if (saving.succeeded) {
                draft.expected = saving.snapshot;
            }
            draft.saving = null;
        }
    }

    /** @throws IllegalStateException 选中槽位为空时抛出 */
    private static FoliaMenuTemplateItem selectedItem(Draft draft) {
        FoliaMenuTemplateItem item = draft.current.slots().get(draft.selected);
        if (item == null) {
            throw new IllegalStateException("选中槽位没有图标，请先复制一个物品到该槽位。");
        }
        return item;
    }

    /** 先验证独立图标，再发布新的草稿快照，失败不改变原草稿。 */
    private static void put(Draft draft, int slot, @Nullable FoliaMenuTemplateItem item) {
        if (item != null) {
            item.createItem();
        }
        Map<Integer, FoliaMenuTemplateItem> slots = new HashMap<>(draft.current.slots());
        if (item == null) {
            slots.remove(slot);
        } else {
            slots.put(slot, item);
        }
        draft.current = new FoliaMenuTemplate(draft.current.id(), draft.current.title(), draft.current.rows(), slots);
    }

    /**
     * 所有原版移动均被取消，只把当前玩家拥有的物品序列化为图标副本。
     * 不把事件、玩家或真实 ItemStack 带入后续调度。
     *
     * @param event 库存点击
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof EditorHolder holder)
                || !holder.serviceId.equals(serviceId)) {
            return;
        }
        boolean denied = event.isCancelled();
        event.setCancelled(true);
        if (denied || !(event.getWhoClicked() instanceof Player player)
                || !holder.window.player.uuid().equals(player.getUniqueId()) || !current(holder.window, player)) {
            return;
        }
        if (!player.hasPermission(PERMISSION)) {
            player.sendMessage("你已没有菜单模板管理权限。");
            return;
        }
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }
        int rawSlot = event.getRawSlot();
        int size = holder.window.draft.current.rows() * 9;
        if (rawSlot < 0 || rawSlot >= event.getView().countSlots()) {
            return;
        }
        boolean top = rawSlot < size;
        if (!top && click != ClickType.LEFT) {
            return;
        }
        try {
            ItemStack source = top ? event.getCursor() : event.getCurrentItem();
            FoliaMenuTemplateItem copied = click == ClickType.LEFT && source != null && !source.isEmpty()
                    ? FoliaMenuTemplateItem.capture(source) : null;
            perform(holder.window.player, borrowed -> {
                if (!current(holder.window, borrowed)) {
                    throw new CancellationException("编辑窗口已被替换或关闭。");
                }
                Draft draft = holder.window.draft;
                requireEditable(draft);
                if (top) {
                    draft.selected = rawSlot;
                    if (click == ClickType.RIGHT) {
                        put(draft, rawSlot, null);
                    } else if (copied != null) {
                        put(draft, rawSlot, copied);
                    }
                } else if (copied != null) {
                    put(draft, draft.selected, copied);
                }
                render(borrowed.getOpenInventory().getTopInventory(), draft.current);
                borrowed.sendMessage("已选槽位 " + (draft.selected + 1) + "；使用 name/lore 修改文字，save 保存。");
                return CompletableFuture.completedFuture(null);
            }).whenComplete((ignored, failure) -> reportClickFailure(holder.window, failure));
        } catch (RuntimeException exception) {
            reportClickFailure(holder.window, exception);
        }
    }

    /** 事件没有返回阶段，集中观察并记录其异步失败，再在实体域反馈。 */
    private void reportClickFailure(Window window, @Nullable Throwable failure) {
        if (failure == null) {
            return;
        }
        Throwable cause = TaskFuture.unwrapException(failure);
        if (cause instanceof CancellationException) {
            return;
        }
        logger.log(Level.WARNING, "菜单模板编辑操作失败。", cause);
        try {
            execution.runForPlayer(window.player, player -> {
                if (current(window, player)) {
                    player.sendMessage("编辑未完成：" + cause.getMessage());
                }
            }).whenComplete((ignored, dispatchFailure) -> {
                if (dispatchFailure != null) {
                    logger.log(Level.FINE, "菜单编辑错误反馈未能送达玩家。", dispatchFailure);
                }
            });
        } catch (RuntimeException exception) {
            logger.log(Level.FINE, "菜单编辑错误反馈未能调度。", exception);
        }
    }

    /** @param event 拖拽不会被转换为真实物品移动 */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof EditorHolder holder
                && holder.serviceId.equals(serviceId)) {
            event.setCancelled(true);
        }
    }

    /** @param event 关闭窗口只释放窗口资源，保留玩家的纯数据草稿 */
    @EventHandler
    public void onClosed(InventoryCloseEvent event) {
        if (event.getInventory().getHolder(false) instanceof EditorHolder holder
                && holder.serviceId.equals(serviceId)
                && holder.window.player.uuid().equals(event.getPlayer().getUniqueId())) {
            windows.remove(holder.window.player.uuid(), holder.window);
            holder.window.retire();
        }
    }

    /** @param event 退出时丢弃草稿并结束该玩家的排队操作 */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID playerId = event.getPlayer().getUniqueId();
        drafts.remove(playerId);
        windows.remove(playerId);
        for (Window window : List.copyOf(ownedWindows)) {
            if (window.player.uuid().equals(playerId)) {
                window.retire();
            }
        }
        for (Pending operation : List.copyOf(pending)) {
            if (operation.playerId.equals(playerId)) {
                operation.result.completeExceptionally(new CancellationException("玩家已退出菜单编辑。"));
            }
        }
    }

    /**
     * 停止接收操作并在实体域关闭全部窗口；关闭失败时保留库存移动保护。
     *
     * @return 全部窗口关闭阶段，运行期间停用组件应先等待此阶段
     */
    public CompletionStage<Void> closeAll() {
        synchronized (this) {
            accepting = false;
        }
        CompletableFuture<?>[] closing = List.copyOf(ownedWindows).stream()
                .map(window -> closeWindow(window).toCompletableFuture()).toArray(CompletableFuture<?>[]::new);
        return CompletableFuture.allOf(closing).minimalCompletionStage();
    }

    /** 幂等停止观察阶段并清理资源，完整停服期间的窗口关闭仅尽力安排。 */
    @Override
    public synchronized void close() {
        accepting = false;
        if (!registered) {
            return;
        }
        for (Pending operation : List.copyOf(pending)) {
            operation.result.completeExceptionally(new CancellationException("菜单编辑器正在关闭。"));
        }
        for (Window window : List.copyOf(ownedWindows)) {
            closeWindow(window).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger.log(Level.FINE, "插件关闭期间菜单编辑窗口结束调度。", failure);
                }
            });
            window.retire();
        }
        drafts.clear();
        windows.clear();
        HandlerList.unregisterAll(this);
        registered = false;
    }

    /** 关闭请求只作用于其拥有的窗口身份，不会关闭之后打开的其他菜单。 */
    private CompletionStage<Void> closeWindow(Window window) {
        window.closing.set(true);
        try {
            return execution.runForPlayer(window.player, player -> {
                if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof EditorHolder holder
                        && holder.serviceId.equals(serviceId) && holder.window == window) {
                    player.closeInventory();
                }
            }).thenRun(() -> {
                windows.remove(window.player.uuid(), window);
                window.retire();
            });
        } catch (RuntimeException exception) {
            return CompletableFuture.failedStage(exception);
        }
    }

    /** 当前查询已经位于玩家实体域。 */
    private boolean current(Window window, Player player) {
        return accepting && !window.closing.get() && windows.get(window.player.uuid()) == window
                && drafts.get(window.player.uuid()) == window.draft
                && player.getOpenInventory().getTopInventory().getHolder(false) instanceof EditorHolder holder
                && holder.serviceId.equals(serviceId) && holder.window == window;
    }

    /**
     * 仅由所属玩家的实体回调读写，跨域映射仅负责身份与生命周期。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Draft {
        private FoliaMenuTemplate current;
        private @Nullable FoliaMenuTemplate expected;
        private int selected;
        private @Nullable SaveAttempt saving;

        private Draft(FoliaMenuTemplate current, @Nullable FoliaMenuTemplate expected) {
            this.current = current;
            this.expected = expected;
        }
    }

    /**
     * 文件完成回调只发布结果状态，草稿版本的实际更新始终留在玩家实体域。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class SaveAttempt {
        private final FoliaMenuTemplate snapshot;
        private volatile boolean finished;
        private boolean succeeded;

        private SaveAttempt(FoliaMenuTemplate snapshot) {
            this.snapshot = snapshot;
        }
    }

    /**
     * 窗口身份不持有 Bukkit 活对象，实际库存由服务端视图拥有。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Window {
        private final FoliaOnlinePlayerRef player;
        private final Draft draft;
        private final AtomicBoolean closing = new AtomicBoolean();
        private final CompletableFuture<Void> closed = new CompletableFuture<>();

        private Window(FoliaOnlinePlayerRef player, Draft draft) {
            this.player = player;
            this.draft = draft;
        }

        /** 窗口关闭、退出和插件关闭共用幂等释放入口。 */
        private void retire() {
            closing.set(true);
            closed.complete(null);
        }
    }

    /**
     * 服务端库存拥有此持有者，编辑器映射只保存其中的纯数据窗口身份。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class EditorHolder implements InventoryHolder {
        private final UUID serviceId;
        private final Window window;
        private final Inventory inventory;

        private EditorHolder(UUID serviceId, Window window) {
            this.serviceId = serviceId;
            this.window = window;
            this.inventory = Bukkit.createInventory(this, window.draft.current.rows() * 9,
                    FoliaMenuTemplateText.render(window.draft.current.title()));
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    /**
     * 退出和停服时可被明确结束的单次操作观察阶段。
     *
     * @param playerId 所属玩家
     * @param result 对外完成阶段
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Pending(UUID playerId, CompletableFuture<Void> result) {
    }
}
