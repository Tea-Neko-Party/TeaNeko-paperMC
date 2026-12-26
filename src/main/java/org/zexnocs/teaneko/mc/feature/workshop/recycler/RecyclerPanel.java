package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.feature.workshop.api.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton.described;
import static org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton.named;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerStock.CAPACITY;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerStock.THRESHOLD;

/**
 * 回收机主面板、原槽选择和两种独立确认。选择与核对原件均在实体域，只有不可变凭据进入同主队列。
 * 各页先打开空窗口，首次订阅刷新时再显示可点击的按钮。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, RecyclerInputs.class})
final class RecyclerPanel implements IWorkshopObserver, ITeaNekoInitializer, Listener {
    private static final String PREFIX = "recycler.teaneko.";
    private static final FoliaMenuSkin MAIN_SKIN = new FoliaMenuSkin(MACHINE, 3);
    private static final FoliaMenuSkin SELECT_SKIN =
            new FoliaMenuSkin(new NamespacedKey("teaneko", "recycler_select"), 5);
    private static final FoliaMenuSkin CONFIRM_SKIN =
            new FoliaMenuSkin(new NamespacedKey("teaneko", "recycler_confirm"), 3);
    private static final FoliaMenuSkin DISCARD_SKIN =
            new FoliaMenuSkin(new NamespacedKey("teaneko", "recycler_discard"), 3);

    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("回收机选料", HandlerList::unregisterAll);
    private final FoliaChangeListeners<UUID> machines = new FoliaChangeListeners<>();
    private final FoliaChangeListeners<UUID> selectors = new FoliaChangeListeners<>();
    private final IWorkshop workshop;
    private final RecyclerInputs inputs;
    private final IFoliaItemRegistry items;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final FoliaMessages messages;
    private final ILogger logger;

    RecyclerPanel(IWorkshop workshop, RecyclerInputs inputs, IFoliaItemRegistry items, FoliaMenuService menus,
                  FoliaExecutionService execution, RecyclerContent content, ILogger logger) {
        this.workshop = workshop;
        this.inputs = inputs;
        this.items = items;
        this.menus = menus;
        this.execution = execution;
        messages = content.messages;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** 只通知正在选择或确认原料的玩家，忽略装备和副手。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onSlotChange(PlayerInventorySlotChangeEvent event) {
        if (event.getSlot() >= 0 && event.getSlot() < 36) {
            selectors.changed(event.getPlayer().getUniqueId());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void changed(MachineRef ref, Change change) {
        if (MACHINE.equals(ref.type())) {
            machines.changed(ref.instanceId());
            selectors.changed(ref.ownerId());
        }
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        listener.close();
        selectors.close();
        machines.close();
    }

    /**
     * 机器和修订固定在选料之前。外部变动只能使旧确认失效，不能替换玩家看到的结果。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Page(MachineRef ref, long revision, RecyclerStock stock) {
    }

    /**
     * 原料始终保留完整单件组件和原整叠数量，右键选一件也不放宽复核。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Selection(int slot, int count, int amount, StackSample input,
                             RecyclerInputs.Ingredient ingredient, StackSample amber) {
    }

    /** 从已授权的机身进入，首次绘制仍需检查玩家是否在现场。 */
    void open(MachineRef ref, FoliaOnlinePlayerRef player) {
        main(ref, player, null).whenComplete((ignored, error) -> {
            if (error != null && !(TaskFuture.unwrapException(error) instanceof CancellationException)) {
                logger.error("猫猫工坊", "打开回收机失败：" + ref, TaskFuture.unwrapException(error));
            }
        });
    }

    /** 开窗和每次刷新都在实体域核验权限，旧页迟到的回调只能替换自己的会话。 */
    private CompletionStage<Void> show(MachineRef ref, FoliaOnlinePlayerRef player, @Nullable FoliaMenuClick from,
                                       String title, FoliaMenuSkin skin, boolean inventory,
                                       Function<Player, Map<Integer, FoliaMenuButton>> draw) {
        Function<Player, FoliaMenu> factory = viewer -> {
            authorize(viewer, ref);
            var caption = skin.title(text(messages.text(title)), skin.rows(), menus.hasMenuResources(viewer));
            return new FoliaMenu(caption, skin.rows(), Map.of());
        };
        var opened = from == null ? menus.openSession(player, "", factory) : menus.replaceForViewer(from, "", factory);
        return opened.thenCompose(session -> menus.watchForViewer(player, session.id(), null,
                signal -> inventory ? selectors.watch(player.uuid(), signal) : machines.watch(ref.instanceId(), signal),
                viewer -> {
                    authorize(viewer, ref);
                    return draw.apply(viewer);
                }));
    }

    /** 机器失效或玩家失去权限时，立即关闭窗口并终止本次绘制。 */
    private void authorize(Player viewer, MachineRef ref) {
        if (!workshop.authorized(viewer, ref)) {
            viewer.sendMessage(text(messages.text("workshop.teaneko.error.denied"), RED));
            viewer.closeInventory();
            throw new CancellationException("回收机已离线或玩家失去权限。");
        }
    }

    private Component hint(String name) {
        return text(messages.text(PREFIX + name), WHITE);
    }

    private Component progress(long value) {
        return text(messages.format(PREFIX + "progress", Map.of("progress", value, "threshold", THRESHOLD)), GOLD);
    }

    /** 机身只投影已提交的进度和原存样品。满仓不接受任何原料，清余只对空出口开放。 */
    private CompletionStage<Void> main(MachineRef ref, FoliaOnlinePlayerRef player, @Nullable FoliaMenuClick from) {
        return show(ref, player, from, "item.teaneko.recycler.name", MAIN_SKIN, false, viewer -> {
            long revision = workshop.revision(ref);
            var stock = workshop.read(ref, FIELD, RecyclerStock.class, RecyclerStock.empty());
            if (revision != workshop.revision(ref)) {
                return Map.of(13, named(Material.CLOCK, text(messages.text("workshop.teaneko.error.busy"), YELLOW)));
            }
            var page = new Page(ref, revision, stock);
            var buttons = new HashMap<Integer, FoliaMenuButton>();
            buttons.put(10, stock.productCount() == CAPACITY ? named(Material.BARRIER, hint("full"))
                    : named(Material.HOPPER, hint("input"), List.of(hint("seed"), hint("product"), hint("batch")))
                    .withAction(click -> select(page, click)));
            buttons.put(13, named(Material.EXPERIENCE_BOTTLE, progress(stock.progress()), List.of(
                    text(messages.format(PREFIX + "remaining", Map.of("remaining", THRESHOLD - stock.progress()))),
                    hint("rules"), hint("carry"))));
            var capacity = text(messages.format(PREFIX + "capacity",
                    Map.of("amount", stock.productCount(), "capacity", CAPACITY)));
            if (stock.product() != null) {
                var stack = stock.product().item(stock.productCount());
                buttons.put(16, described(stack, capacity, hint("output.take"))
                        .withAction(click -> submit(page, click, TAKE, null)));
            } else {
                buttons.put(16, named(Material.CHEST, hint("output.empty"), List.of(capacity)));
                if (stock.progress() > 0) {
                    buttons.put(22, named(Material.CAULDRON, hint("discard"))
                            .withAction(click -> discard(page, click)));
                }
            }
            return buttons;
        });
    }

    /** 取消始终返回主面板。修订变化时，原确认页无法清除新的余量。 */
    private CompletionStage<Void> discard(Page page, FoliaMenuClick click) {
        return show(page.ref, click.player(), click, PREFIX + "discard", DISCARD_SKIN, false, viewer -> Map.of(
                10, named(Material.ARROW, hint("cancel")).withAction(back -> main(page.ref, back.player(), back)),
                13, named(Material.CAULDRON, text(messages.format(PREFIX + "discard_warning",
                        Map.of("progress", page.stock.progress())), RED)),
                16, workshop.revision(page.ref) == page.revision
                        ? named(Material.RED_DYE, hint("discard_confirm"))
                        .withAction(confirm -> submit(page, confirm, DISCARD, null))
                        : named(Material.BARRIER, hint("changed"))));
    }

    /** 背包镜像只绑定单件样品，不把原槽活对象带入回调。 */
    private CompletionStage<Void> select(Page page, FoliaMenuClick from) {
        return show(page.ref, from.player(), from, PREFIX + "select", SELECT_SKIN, true, viewer -> {
            var buttons = new HashMap<Integer, FoliaMenuButton>();
            buttons.put(44, named(Material.ARROW, hint("back"))
                    .withAction(click -> main(page.ref, click.player(), click)));
            if (workshop.revision(page.ref) != page.revision) {
                buttons.put(40, named(Material.BARRIER, hint("changed")));
                return buttons;
            }
            var existing = page.stock.product();
            var amber = existing == null ? StackSample.of(items.create(AMBER, 1)) : existing;
            var storage = viewer.getInventory().getStorageContents();
            for (int slot = 0; slot < storage.length; slot++) {
                var item = storage[slot];
                var ingredient = inputs.identify(item);
                if (ingredient == null) {
                    continue;
                }
                int count = item.getAmount();
                var sample = StackSample.of(item);
                var hints = details(page.stock, ingredient);
                hints.add(hint("choose"));
                buttons.put(slot, described(item, hints.toArray(Component[]::new)).withAction(click -> {
                    var selected = new Selection(click.slot(), count, click.click() == ClickType.RIGHT ? 1 : count,
                            sample, ingredient, amber);
                    return show(page.ref, click.player(), click, PREFIX + "preview", CONFIRM_SKIN, true,
                            owner -> preview(page, selected, owner));
                }));
            }
            buttons.put(40, named(Material.HOPPER, hint(buttons.size() == 1 ? "none" : "select"),
                    List.of(hint("choose"), hint("origin"))));
            return buttons;
        });
    }

    /** 在原物说明之后列出实际计分依据。距离下一枚的件数按本机尚未投料时的余量计算。 */
    private List<Component> details(RecyclerStock stock, RecyclerInputs.Ingredient ingredient) {
        var value = ingredient.value();
        var hints = new ArrayList<Component>();
        if (value.tier() < 0) {
            hints.add(text(messages.format(PREFIX + "strain", Map.of("growth", value.growth(),
                    "yield", value.yield(), "resistance", value.resistance()))));
            hints.add(text(messages.format(PREFIX + "potential", Map.of("potential", ingredient.potential()))));
        } else {
            hints.add(text(messages.format(PREFIX + "tier", Map.of("tier", value.tier()))));
        }
        hints.add(text(messages.format(PREFIX + "unit", Map.of("points", value.points())), GOLD));
        long need = Math.ceilDiv(THRESHOLD - stock.progress(), value.points());
        hints.add(text(messages.format(PREFIX + "need", Map.of("amount", need))));
        return hints;
    }

    /** 选料和最终点击共用原物校验。工坊还会在试算及改槽前核验同一整叠。 */
    private boolean current(Page page, Selection selected, Player player) {
        var item = player.getInventory().getItem(selected.slot);
        return workshop.revision(page.ref) == page.revision && item != null && item.getAmount() == selected.count
                && selected.ingredient.equals(inputs.identify(item)) && item.isSimilar(selected.input.item(1));
    }

    /** 展示整笔扣料、出件和结转后的准确余数，超容时只允许重选。 */
    private Map<Integer, FoliaMenuButton> preview(Page page, Selection selected, Player owner) {
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        buttons.put(22, named(Material.ARROW, hint("reselect")).withAction(click -> select(page, click)));
        if (!current(page, selected, owner)) {
            buttons.put(13, named(Material.BARRIER, hint("changed")));
            return buttons;
        }
        var value = selected.ingredient.value();
        var hints = details(page.stock, selected.ingredient);
        hints.add(text(messages.format(PREFIX + "selected", Map.of("amount", selected.amount))));
        int after = selected.count - selected.amount;
        hints.add(text(messages.format(PREFIX + "slot", Map.of("before", selected.count,
                "amount", selected.amount, "after", after))));
        if (after == 0 && value.tier() < 0) {
            hints.add(hint("seed_empty").color(YELLOW));
        }
        buttons.put(10, described(selected.input.item(selected.amount), hints.toArray(Component[]::new)));
        long total = page.stock.total(value, selected.amount);
        long produced = total / THRESHOLD;
        buttons.put(13, named(Material.EXPERIENCE_BOTTLE, progress(total % THRESHOLD), List.of(
                text(messages.format(PREFIX + "gain", Map.of("points", total - page.stock.progress()))),
                text(messages.format(PREFIX + "yield", Map.of("amount", produced))),
                hint("origin"))));
        long overflow = page.stock.productCount() + produced - CAPACITY;
        if (overflow > 0) {
            buttons.put(16, named(Material.BARRIER, hint("full"), List.of(
                    text(messages.format(PREFIX + "free_space", Map.of("amount", overflow)), YELLOW))));
            return buttons;
        }
        buttons.put(16, named(Material.LIME_DYE, hint("confirm"), List.of(hint("consume")))
                .withPlayerStage((click, viewer) -> {
                    if (!workshop.authorized(viewer, page.ref) || !current(page, selected, viewer)) {
                        viewer.sendMessage(text(messages.text(PREFIX + "changed"), RED));
                        return completedFuture(null);
                    }
                    return submit(page, click, PUT, selected);
                }));
        return buttons;
    }

    /** 投料必须原槽足额成交，领取按可装量扣实存。弃余独立提交，不能附带物品交付。 */
    private CompletionStage<Void> submit(Page page, FoliaMenuClick click, String action, @Nullable Selection selected) {
        var player = click.player();
        var stock = page.stock;
        int max = click.click() == ClickType.RIGHT ? 1 : stock.productCount();
        var request = switch (action) {
            case PUT -> put(click.clickId(), page.revision, selected.slot, selected.count, selected.amount,
                    selected.input, selected.ingredient.value(), selected.amber);
            case TAKE -> take(click.clickId(), page.revision, stock.product(), max);
            case DISCARD -> WorkshopRequest.of(click.clickId(), DISCARD, Long.toString(page.revision),
                    Integer.toString(stock.version()), Long.toString(stock.progress()));
            default -> throw new IllegalArgumentException("未知回收机操作。");
        };
        var noSpace = new AtomicBoolean();
        return workshop.submit(page.ref, player, request, edit -> {
            if (!edit.require(page.ref, page.revision, true)) {
                return completedFuture(0);
            }
            var current = edit.read(page.ref, FIELD, RecyclerStock.class, RecyclerStock.empty());
            if (!current.equals(stock)) {
                return completedFuture(0);
            }
            if (DISCARD.equals(action)) {
                if (!player.uuid().equals(page.ref.ownerId()) || current.productCount() != 0
                        || current.progress() == 0) {
                    return completedFuture(0);
                }
                edit.write(page.ref, FIELD, RecyclerStock.empty());
                return completedFuture(1);
            }
            if (selected != null) {
                var next = current.recycle(selected.ingredient.value(), selected.amount, selected.amber);
                if (next == null) {
                    return completedFuture(0);
                }
                var deposit = edit.deposit(selected.slot, selected.input, selected.count, selected.amount);
                return deposit.thenApply(amount -> {
                    if (amount != selected.amount) {
                        return 0;
                    }
                    edit.write(page.ref, FIELD, next);
                    return amount;
                });
            }
            return edit.withdraw(current.product(), max).thenApply(amount -> {
                if (amount == 0) {
                    noSpace.set(true);
                    return 0;
                }
                edit.write(page.ref, FIELD, current.withdraw(amount));
                return amount;
            });
        }).thenCompose(receipt -> {
            String reason = switch (receipt.status()) {
                case COMMITTED -> null;
                case UNCERTAIN -> "pending";
                case REJECTED -> noSpace.get() ? "no_space" : "changed";
            };
            CompletionStage<Void> feedback = reason == null ? completedFuture(null)
                    : execution.runForPlayer(player,
                            viewer -> viewer.sendMessage(text(messages.text(PREFIX + reason), RED)));
            if (!TAKE.equals(action) && receipt.status() != Transfer.Status.UNCERTAIN) {
                return feedback.thenCompose(ignored -> main(page.ref, player, click));
            }
            return feedback;
        }).exceptionallyCompose(error -> {
            if (TaskFuture.unwrapException(error) instanceof RejectedExecutionException) {
                return execution.runForPlayer(player,
                        viewer -> viewer.sendMessage(text(messages.text(PREFIX + "pending"), RED)));
            }
            return CompletableFuture.failedFuture(error);
        });
    }
}
