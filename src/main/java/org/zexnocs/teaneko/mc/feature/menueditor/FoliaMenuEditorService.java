package org.zexnocs.teaneko.mc.feature.menueditor;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuListener;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplate;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateConflictException;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateItem;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateText;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.logging.Level;

/**
 * 在管理员实体域编辑菜单图标副本，始终取消原版物品移动。草稿只持有不可变模板数据，
 * 关闭窗口后可继续通过指令修改和保存；退出、替换草稿或停服时丢弃未保存内容。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(priority = 450,
        dependsOn = {FoliaExecutionService.class, FoliaMenuTemplateService.class})
public final class FoliaMenuEditorService extends FoliaMenuListener {
    public static final String PERMISSION = "teaneko.menu.admin";

    private final FoliaExecutionService execution;
    private final FoliaMenuTemplateService templates;
    private final FoliaMessages messages;
    private final UUID serviceId = UUID.randomUUID();
    private final ConcurrentMap<UUID, FoliaMenuDraft> drafts = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, Window> windows = new ConcurrentHashMap<>();
    private final Set<Window> ownedWindows = ConcurrentHashMap.newKeySet();
    private final Set<Pending> pending = ConcurrentHashMap.newKeySet();

    /**
     * @param execution 实体域执行入口
     * @param templates 模板快照与文件服务
     * @param dataDirectory 存放编辑器文案覆盖项的插件数据目录
     */
    public FoliaMenuEditorService(FoliaExecutionService execution, FoliaMenuTemplateService templates,
                                  @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        messages = FoliaMessages.load(Path.of(dataDirectory), "menu-editor");
        this.execution = Objects.requireNonNull(execution, "编辑器执行域服务不能为空。");
        this.templates = Objects.requireNonNull(templates, "编辑器模板服务不能为空。");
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
            FoliaMenuTemplate template;
            try {
                template = new FoliaMenuTemplate(id, id, rows, Map.of());
            } catch (IllegalArgumentException failure) {
                throw new FoliaMenuEditException(rows < 1 || rows > FoliaMenu.DEFAULT_ROWS
                        ? "editor.teaneko.invalid_rows" : "editor.teaneko.invalid_id");
            }
            if (templates.find(id).isPresent()) {
                throw new FoliaMenuEditException("editor.teaneko.exists", Map.of("id", id));
            }
            replaceDraft(player, borrowed, new FoliaMenuDraft(template, null));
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
            FoliaMenuTemplate template;
            try {
                template = templates.find(id)
                        .orElseThrow(() -> new FoliaMenuEditException("editor.teaneko.missing", Map.of("id", id)));
            } catch (IllegalArgumentException failure) {
                throw new FoliaMenuEditException("editor.teaneko.invalid_id");
            }
            replaceDraft(player, borrowed, new FoliaMenuDraft(template, template));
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
     * 在实体域重新授权并捕获草稿，异步保存后回到实体域反馈结果。
     * 保存期间不接受草稿修改，冲突或文件失败会保留草稿供管理员处理。
     *
     * @param player 管理员身份
     * @return 文件保存与玩家反馈完成的阶段
     */
    public CompletionStage<Void> save(FoliaOnlinePlayerRef player) {
        return perform(player, borrowed -> {
            FoliaMenuDraft draft = requireDraft(player.uuid());
            String id = draft.current().id();
            return draft.save(templates).handle((ignored, failure) -> failure)
                    .thenCompose(failure -> execution.runForPlayer(player, currentPlayer -> {
                        if (!accepting() || drafts.get(player.uuid()) != draft) {
                            throw new CancellationException("菜单草稿已经结束，保存结果不再反馈。");
                        }
                        if (failure != null) {
                            throw new CompletionException(failure);
                        }
                        currentPlayer.sendMessage(messages.format("editor.teaneko.saved", Map.of("id", id)));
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
            draft.setName(name);
            borrowed.sendMessage(messages.text(name == null
                    ? "editor.teaneko.name_reset" : "editor.teaneko.name_changed"));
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
            draft.setLore(snapshot);
            borrowed.sendMessage(messages.format("editor.teaneko.lore_changed", Map.of("lines", snapshot.size())));
        });
    }

    /**
     * @param player 管理员身份
     * @param title 新标题
     * @return 草稿及已打开窗口的标题更新阶段
     */
    public CompletionStage<Void> setTitle(FoliaOnlinePlayerRef player, String title) {
        return change(player, (borrowed, draft) -> {
            draft.setTitle(title);
            Window window = windows.get(player.uuid());
            if (window != null && current(window, borrowed)) {
                show(player, borrowed, draft);
            }
            borrowed.sendMessage(messages.text("editor.teaneko.title_changed"));
        });
    }

    /**
     * @param player 管理员身份
     * @return 清除选中槽位并反馈的阶段
     */
    public CompletionStage<Void> clear(FoliaOnlinePlayerRef player) {
        return change(player, (borrowed, draft) -> {
            draft.replaceSelected(null);
            borrowed.sendMessage(messages.format("editor.teaneko.cleared", Map.of("slot", draft.selected() + 1)));
        });
    }

    /** 变更必须在玩家实体域重新授权，并且只刷新属于当前草稿的窗口。 */
    private CompletionStage<Void> change(FoliaOnlinePlayerRef player, BiConsumer<Player, FoliaMenuDraft> action) {
        return perform(player, borrowed -> {
            FoliaMenuDraft draft = requireDraft(player.uuid());
            Window window = windows.get(player.uuid());
            action.accept(borrowed, draft);
            if (window != null && window.draft == draft && current(window, borrowed)) {
                render(borrowed.getOpenInventory().getTopInventory(), draft.current());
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
            if (!accepting()) {
                return CompletableFuture.failedStage(new IllegalStateException("菜单编辑器尚未就绪或已经关闭。"));
            }
            pending.add(operation);
        }
        result.whenComplete((ignored, failure) -> pending.remove(operation));
        try {
            execution.supplyForPlayer(player, borrowed -> {
                if (!accepting() || result.isDone()) {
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
        return ScopedStage.readOnly(result);
    }

    /** 保存中的草稿仍拥有异步写入，不能在写入结束前丢弃。 */
    private void replaceDraft(FoliaOnlinePlayerRef reference, Player player, FoliaMenuDraft replacement) {
        FoliaMenuDraft previous = drafts.get(reference.uuid());
        if (previous != null) {
            previous.requireEditable();
        }
        drafts.put(reference.uuid(), replacement);
        show(reference, player, replacement);
    }

    /** 在实体域创建独立窗口；窗口身份与草稿分离，正常关闭不会丢弃草稿。 */
    private void show(FoliaOnlinePlayerRef reference, Player player, FoliaMenuDraft draft) {
        var window = new Window(reference, draft);
        var holder = new EditorHolder(serviceId, window);
        render(holder.inventory, draft.current());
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
            player.sendMessage(messages.format("editor.teaneko.editing", Map.of("id", draft.current().id())));
            player.sendMessage(messages.text("editor.teaneko.draft_hint"));
        } catch (RuntimeException exception) {
            windows.remove(reference.uuid(), window);
            window.retire();
            throw exception;
        }
    }

    /** 图标反序列化和库存写入仅在该玩家实体域执行，渲染不触碰玩家库存与光标。 */
    private static void render(Inventory inventory, FoliaMenuTemplate template) {
        ItemStack[] icons = new ItemStack[FoliaMenu.sizeForRows(template.rows())];
        for (var entry : template.slots().entrySet()) {
            icons[entry.getKey()] = entry.getValue().createItem();
        }
        inventory.setContents(icons);
    }

    /** @throws IllegalStateException 玩家还没有草稿时抛出 */
    private FoliaMenuDraft requireDraft(UUID playerId) {
        FoliaMenuDraft draft = drafts.get(playerId);
        if (draft == null) {
            throw new FoliaMenuEditException("editor.teaneko.no_draft");
        }
        return draft;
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
            player.sendMessage(messages.text("editor.teaneko.denied"));
            return;
        }
        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }
        int rawSlot = event.getRawSlot();
        int size = FoliaMenu.sizeForRows(holder.window.draft.current().rows());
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
                FoliaMenuDraft draft = holder.window.draft;
                if (top) {
                    draft.select(rawSlot);
                }
                if (click == ClickType.RIGHT || copied != null) {
                    draft.replaceSelected(copied);
                }
                render(borrowed.getOpenInventory().getTopInventory(), draft.current());
                borrowed.sendMessage(messages.format("editor.teaneko.selected",
                        Map.of("slot", draft.selected() + 1)));
                return CompletableFuture.completedFuture(null);
            }).whenComplete((ignored, failure) -> reportClickFailure(holder.window, failure));
        } catch (RuntimeException exception) {
            reportClickFailure(holder.window, exception);
        }
    }

    /**
     * 指令和点击共用可公开的拒绝原因。其他异常交由调用入口记录，避免将内部细节发给玩家。
     *
     * @param cause 已解包的失败原因
     * @return 可直接发送的反馈，未知故障返回空值
     */
    public @Nullable String feedback(Throwable cause) {
        return switch (cause) {
            case FoliaMenuEditException rejection -> messages.format(rejection.key, rejection.arguments);
            case FoliaMenuTemplateConflictException conflict ->
                    messages.format("editor.teaneko.conflict", Map.of("id", conflict.id()));
            case SecurityException ignored -> messages.text("editor.teaneko.denied");
            case CancellationException ignored -> messages.text("editor.teaneko.cancelled");
            default -> null;
        };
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
        String reason = feedback(cause);
        if (reason == null) {
            logger().log(Level.WARNING, "菜单模板编辑操作失败，异常类型：{0}", cause.getClass().getName());
        }
        try {
            execution.runForPlayer(window.player, player -> {
                if (current(window, player)) {
                    player.sendMessage(reason != null ? reason : messages.text("editor.teaneko.failed"));
                }
            }).whenComplete((ignored, dispatchFailure) -> {
                if (dispatchFailure != null) {
                    logger().log(Level.FINE, "菜单编辑错误反馈未能送达玩家。", dispatchFailure);
                }
            });
        } catch (RuntimeException exception) {
            logger().log(Level.FINE, "菜单编辑错误反馈未能调度。", exception);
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
            stopAccepting();
        }
        var closing = List.copyOf(ownedWindows).stream()
                .map(this::closeWindow)
                .toArray(CompletionStage<?>[]::new);
        return ScopedStage.allOf(closing);
    }

    /** 幂等停止观察阶段并清理资源，完整停服期间的窗口关闭仅尽力安排。 */
    @Override
    protected void closeSessions() {
        for (Pending operation : List.copyOf(pending)) {
            operation.result.completeExceptionally(new CancellationException("菜单编辑器正在关闭。"));
        }
        for (Window window : List.copyOf(ownedWindows)) {
            closeWindow(window).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    logger().log(Level.FINE, "插件关闭期间菜单编辑窗口结束调度。", failure);
                }
            });
            window.retire();
        }
        drafts.clear();
        windows.clear();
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
        return accepting() && !window.closing.get() && windows.get(window.player.uuid()) == window
                && drafts.get(window.player.uuid()) == window.draft
                && player.getOpenInventory().getTopInventory().getHolder(false) instanceof EditorHolder holder
                && holder.serviceId.equals(serviceId) && holder.window == window;
    }

    /**
     * 窗口身份不持有 Bukkit 活对象，实际库存由服务端视图拥有。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Window {
        private final FoliaOnlinePlayerRef player;
        private final FoliaMenuDraft draft;
        private final AtomicBoolean closing = new AtomicBoolean();
        private final CompletableFuture<Void> closed = new CompletableFuture<>();

        private Window(FoliaOnlinePlayerRef player, FoliaMenuDraft draft) {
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
     * @date 2026/12/20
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
            this.inventory = Bukkit.createInventory(this, FoliaMenu.sizeForRows(window.draft.current().rows()),
                    FoliaMenuTemplateText.render(window.draft.current().title()));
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
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Pending(UUID playerId, CompletableFuture<Void> result) {
    }
}
