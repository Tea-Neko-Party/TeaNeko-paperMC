package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.GameMode;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaDepositMenu.Selection;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static net.kyori.adventure.text.Component.text;

/**
 * 手持封样查看实收品系和双亲。实际点中空架时可从原背包选芽珀，拆封和育成分别在原窗确认。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaMenuService.class, IFoliaItemRegistry.class, CropSamples.class})
final class CropSampleMenu implements ITeaNekoInitializer, Listener {
    private static final int CULTIVATE = 4;
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("种子封样", HandlerList::unregisterAll);
    private final IFoliaItemRegistry items;
    private final CropSamples samples;
    private final CropField field;
    private final FoliaBlockService blocks;
    private final CropBreeding breeding;
    private final CropLabels labels;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final ILogger logger;

    CropSampleMenu(IFoliaItemRegistry items, CropSamples samples, CropField field, FoliaBlockService blocks,
                   CropBreeding breeding, CropLabels labels, FoliaMenuService menus, FoliaExecutionService execution,
                   ILogger logger) {
        this.items = items;
        this.samples = samples;
        this.field = field;
        this.blocks = blocks;
        this.breeding = breeding;
        this.labels = labels;
        this.menus = menus;
        this.execution = execution;
        this.logger = logger;
    }

    /** {@inheritDoc} */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
    }

    /** {@inheritDoc} */
    @Override
    public void close() {
        listener.close();
    }

    /**
     * 开窗时独占的原槽封样副本，换页不能改用当前主手的新物品。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Sample(int slot, UUID id, ItemStack original) {
    }

    /**
     * 可育成时保留本次命中的空架代次和公开读数来源，预览不占架也不签发凭证。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Offer(EmptyRack rack, ElementOrigin preview) {
    }

    /**
     * 空点或其他方块只提供查看与还种。登记田架交给方块入口，不提前取消原事件或取得育成许可。
     *
     * @param event 当前玩家的主手右键交互
     */
    @EventHandler(priority = EventPriority.HIGH)
    public void interact(PlayerInteractEvent event) {
        var action = event.getAction();
        if (listener.current() == null || event.getHand() != EquipmentSlot.HAND
                || action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK
                || event.useItemInHand() == Event.Result.DENY
                || action == Action.RIGHT_CLICK_BLOCK && event.useInteractedBlock() == Event.Result.DENY) {
            return;
        }
        var stack = event.getItem();
        if (stack == null || !stack.getPersistentDataContainer().has(CropSampleItem.SAMPLE)) {
            return;
        }
        var clicked = event.getClickedBlock();
        if (clicked != null && blocks.find(clicked).filter(instance ->
                NekoCrops.FIELD.equals(instance.type()) || NekoCrops.RACK.equals(instance.type())).isPresent()) {
            return;
        }
        event.setCancelled(true);
        var source = event.getPlayer();
        var reference = new FoliaOnlinePlayerRef(source.getUniqueId(), source.getName());
        execution.visitOwnedPlayer(reference, (connection, player) -> {
            if (player == source) {
                open(connection, player, player.getInventory().getHeldItemSlot(), stack.clone(), null);
            }
        });
    }

    /**
     * 只在本次原生主手事件最终获准后同步复查命中实例和原手。没有同包作用域时不开放育成。
     *
     * @param reference 方块入口确认的本次连接
     * @param player 同步借用的原玩家
     * @param clicked 玩家实际点中的下田或上架
     * @param hand 本次主手的完整封样
     */
    void request(FoliaOnlinePlayerRef reference, Player player, Block clicked, ItemStack hand) {
        var target = blocks.find(clicked).orElse(null);
        if (target == null || !NekoCrops.FIELD.equals(target.type()) && !NekoCrops.RACK.equals(target.type())) {
            return;
        }
        int slot = player.getInventory().getHeldItemSlot();
        var original = hand.clone();
        FoliaPlacementUse.Interaction.defer(player, clicked, () -> {
            execution.visitOwnedPlayer(reference, (connection, current) -> {
                if (current == player && clicked.getType() == target.carrier()
                        && blocks.find(clicked).filter(target::equals).isPresent()) {
                    open(connection, current, slot, original, clicked);
                }
            });
            return true;
        });
    }

    /** 主手复核通过后才取空架。未授权的查看入口始终不携带方块。 */
    private void open(FoliaOnlinePlayerRef connection, Player player, int slot, ItemStack original,
                      @Nullable Block clicked) {
        var id = CropSampleItem.id(items, original);
        if (id == null) {
            player.sendMessage(labels.field("sample.invalid"));
            return;
        }
        var sample = new Sample(slot, id, original);
        if (held(player, sample) == null) {
            return;
        }
        var rack = clicked == null ? null : field.emptyRack(player, clicked, System.currentTimeMillis());
        var preview = rack == null ? null : samples.preview(id);
        CompletionStage<Void> opened;
        if (rack != null && preview != null) {
            var offer = new Offer(rack, preview);
            opened = menus.openSession(connection, "", viewer ->
                    new FoliaMenu(text(labels.field("initial.title")), 1, Map.of()))
                    .thenCompose(session -> watch(connection, session.id(), sample, offer));
        } else {
            if (rack != null) {
                player.sendMessage(labels.field("initial.evidence"));
            }
            opened = menus.openForViewer(connection, "", viewer -> new FoliaMenu(text(labels.field("sample.view")),
                    1, buttons(viewer, sample, null, null, false)));
        }
        opened.whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "打开种子封样界面失败。", TaskFuture.unwrapException(failure));
            }
        });
    }

    /** 在实体域复核原热栏位置、当前主手和服务端记录，换手或已拆封后旧按钮不再有效。 */
    private CropSamples.@Nullable Origin held(Player player, Sample sample) {
        if (listener.current() == null || !player.isOnline() || player.isDead()) {
            return null;
        }
        if (player.getGameMode() != GameMode.SURVIVAL) {
            player.sendMessage(labels.field("sample.survival"));
            return null;
        }
        if (CropSampleItem.stillHeld(player.getInventory(), sample.slot(), sample.original())) {
            var origin = samples.lookup(sample.id());
            if (origin != null) {
                return origin;
            }
        }
        player.sendMessage(labels.field("sample.invalid"));
        return null;
    }

    /** 只在原会话订阅空架。选料只记录原槽整叠，只有再次左击确认才会申请扣一枚。 */
    private CompletionStage<Void> watch(FoliaOnlinePlayerRef connection, UUID session, Sample sample, Offer offer) {
        var menu = new FoliaDepositMenu<Selection>(Set.of(CULTIVATE), (viewer, selection) -> {
            try {
                if (selection.slot() == sample.slot()
                        || items.keyOf(selection.stack()).filter(CropSamples.AMBER::equals).isEmpty()) {
                    viewer.sendMessage(labels.field("initial.pick"));
                    return null;
                }
            } catch (IllegalArgumentException invalid) {
                viewer.sendMessage(labels.field("initial.amberChanged"));
                return null;
            }
            viewer.sendMessage(labels.field("initial.cost"));
            viewer.sendMessage(labels.field("initial.gain"));
            return selection;
        }, (viewer, selected) -> buttons(viewer, sample, offer, selected, false));
        return menus.watchDepositForViewer(connection, session, null,
                signal -> field.watch(offer.rack().soil(), signal), menu);
    }

    /** 品系图标仅取实收种粒的外观和公开说明。原操作格在确认页改为取消，避免连续点击直接拆封。 */
    private Map<Integer, FoliaMenuButton> buttons(Player viewer, Sample sample, @Nullable Offer offer,
                                                 @Nullable Selection selected, boolean confirming) {
        var origin = held(viewer, sample);
        if (origin == null) {
            throw new CancellationException("主手种子封样已失效。");
        }
        var journal = new CropJournal(menus.hasMenuResources(viewer), labels, items);
        var seed = origin.seed();
        var type = breeding.species(seed.species());
        var lines = new ArrayList<>(labels.seedLore(type, seed));
        lines.add(journal.line("growth.base", Map.of("seconds", seed.baseSeconds())));
        lines.add(journal.line("sample.origin", Map.of(
                "first", breeding.species(origin.pedigree().first().strain().species()).name(),
                "second", breeding.species(origin.pedigree().second().strain().species()).name())));
        var name = offer == null || confirming ? type.seedName()
                : labels.field("initial.sample", Map.of("strain", type.name()));
        var details = journal.crop(type, type.model(seed), text(name, labels.name), lines);
        var cost = text(labels.field("sample.restoreHint"), labels.warning);
        var change = confirming
                ? journal.button(Icon.BACK, text(labels.field("confirm.cancel"), labels.action),
                        journal.line("confirm.back"))
                : journal.button(Icon.SHEARS, text(labels.field("sample.restore"), labels.action), cost);
        var toggle = change.withAction(click -> {
            if (click.click() != ClickType.LEFT) {
                return CompletableFuture.completedFuture(null);
            }
            if (confirming && offer != null) {
                return watch(click.player(), click.sessionId(), sample, offer);
            }
            return menus.updateForViewer(click.player(), click.sessionId(), null,
                    current -> buttons(current, sample, offer, null, !confirming));
        });
        if (confirming) {
            var confirm = journal.button(Icon.ACTION_CONFIRM, text(labels.field("sample.unseal"), labels.danger), cost)
                    .withPlayerStage((click, player) -> restore(click, player, sample));
            return Map.of(2, details, 4, confirm, 6, toggle);
        }
        if (offer == null) {
            return Map.of(2, details, 6, toggle);
        }
        if (!samples.current(viewer, offer.rack())) {
            var changed = journal.button(Icon.WEED_WARNING, text(labels.field("initial.changed"), labels.warning));
            return Map.of(0, toggle, 2, details, CULTIVATE, changed);
        }
        var preview = offer.preview();
        var total = preview.innate().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        var gain = journal.line("initial.gain");
        var payment = text(labels.field("initial.cost"), labels.warning);
        var result = journal.button(Icon.SPROUT, text(labels.field("initial.item"), labels.name),
                gain, journal.line("initial.seed"),
                journal.line("initial.stock", Map.of("stored", total.stripTrailingZeros().toPlainString(),
                        "capacity", ElementPlant.CAPACITY)),
                journal.line("initial.tolerance", Map.of("heat", preview.heat().stripTrailingZeros().toPlainString(),
                        "wet", preview.wet().stripTrailingZeros().toPlainString())),
                journal.line("initial.pairing", Map.of("heat", preview.heatPair().stripTrailingZeros().toPlainString(),
                        "wet", preview.wetPair().stripTrailingZeros().toPlainString())));
        var action = selected == null
                ? FoliaMenuButton.described(items.create(CropSamples.AMBER, 1), journal.line("initial.pick"), payment, gain)
                : journal.button(Icon.ACTION_CONFIRM, text(labels.field("initial.confirm"), labels.danger), payment, gain)
                        .withPlayerStage((click, player) -> cultivate(click, player, sample, offer.rack(), selected));
        var cancel = journal.button(Icon.BACK, text(labels.field("initial.cancel"), labels.action))
                .withPlayerAction((click, player) -> {
                    if (click.click() == ClickType.LEFT && selected == null) {
                        player.closeInventory();
                    }
                });
        return Map.of(0, toggle, 2, details, CULTIVATE, action, 6, result, 8, cancel);
    }

    /** 先关闭发起确认的原窗，再复核关窗事件后的背包。异步回执只送回原连接，不操作后开的窗口。 */
    private CompletionStage<Void> restore(FoliaMenuClick click, Player player, Sample sample) {
        if (click.click() != ClickType.LEFT) {
            return CompletableFuture.completedFuture(null);
        }
        player.closeInventory();
        if (held(player, sample) == null) {
            return CompletableFuture.completedFuture(null);
        }
        return samples.restore(player, sample.slot(), sample.original()).thenCompose(result -> {
            var key = switch (result) {
                case OK -> "sample.restored";
                case BUSY -> "sample.busy";
                case FULL, CHANGED, LAST -> "sample.invalid";
            };
            return execution.runForPlayer(click.player(), current -> current.sendMessage(labels.field(key)));
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "拆封种子失败。", TaskFuture.unwrapException(failure));
            }
        });
    }

    /** 原槽选料已由菜单消费。关窗事件仍可能换物或改变原田，须在申请核销前重新核实。 */
    private CompletionStage<Void> cultivate(FoliaMenuClick click, Player player, Sample sample, EmptyRack rack,
                                            Selection selected) {
        if (click.click() != ClickType.LEFT) {
            return CompletableFuture.completedFuture(null);
        }
        player.closeInventory();
        if (held(player, sample) == null) {
            return CompletableFuture.completedFuture(null);
        }
        if (!selected.matches(player)) {
            player.sendMessage(labels.field("initial.amberChanged"));
            return CompletableFuture.completedFuture(null);
        }
        if (!samples.current(player, rack)) {
            player.sendMessage(labels.field("initial.changed"));
            return CompletableFuture.completedFuture(null);
        }
        return samples.cultivate(player, sample.slot(), sample.original(), rack, selected.slot(), selected.stack())
                .thenCompose(result -> {
                    var key = switch (result) {
                        case OK -> "initial.done";
                        case BUSY -> "sample.busy";
                        case FULL -> "initial.amberFull";
                        case CHANGED, LAST -> "initial.changed";
                    };
                    return execution.runForPlayer(click.player(), current -> current.sendMessage(labels.field(key)));
                }).whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.error("育种田", "育成噬元种失败。", TaskFuture.unwrapException(failure));
                    }
                });
    }
}
