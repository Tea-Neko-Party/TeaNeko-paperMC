package org.zexnocs.teaneko.mc.feature.breeding;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.CropJournal.Icon;
import org.zexnocs.teaneko.mc.feature.breeding.ElementPairing.Choice;
import org.zexnocs.teaneko.mc.feature.breeding.ElementPairing.Parent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static net.kyori.adventure.text.Component.text;

/**
 * 空架上选择实际点过的两株。选亲期间不占架，不动普通授粉期限，确认只提交当前显示的那份报价。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaBlockService.class, FoliaPlayerDirectory.class})
final class ElementParents implements ITeaNekoInitializer, Listener {
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("噬元种选亲", HandlerList::unregisterAll);
    private final Map<UUID, Pick> picks = new ConcurrentHashMap<>();
    private final CropField field;
    private final CropBreeding breeding;
    private final ElementGeneration generation;
    private final ElementSupply supply;
    private final PollenLoans loans;
    private final FoliaBlockService blocks;
    private final FoliaPlayerDirectory players;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;
    private final IFoliaItemRegistry items;
    private final CropLabels labels;
    private final ILogger logger;

    ElementParents(CropField field, CropBreeding breeding, ElementGeneration generation, ElementSupply supply,
                   PollenLoans loans, FoliaBlockService blocks, FoliaPlayerDirectory players, FoliaMenuService menus,
                   FoliaExecutionService execution, IFoliaItemRegistry items, CropLabels labels, ILogger logger) {
        this.field = field;
        this.breeding = breeding;
        this.generation = generation;
        this.supply = supply;
        this.loans = loans;
        this.blocks = blocks;
        this.players = players;
        this.menus = menus;
        this.execution = execution;
        this.items = items;
        this.labels = labels;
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
        picks.clear();
    }

    /** 离线丢弃尚未提交的选亲意向。 */
    @EventHandler
    public void quit(PlayerQuitEvent event) {
        picks.remove(event.getPlayer().getUniqueId());
    }

    /**
     * 只记录原连接与值快照。重新点架或换服后不能沿用过去的许可。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Pick(FoliaOnlinePlayerRef actor, EmptyRack rack, HybridSnapshot rules, @Nullable Parent main) {
    }

    boolean selecting(FoliaOnlinePlayerRef actor) {
        var pick = picks.get(actor.uuid());
        return pick != null && actor.equals(pick.actor());
    }

    /** 仅在原架实点已获最终许可的观察页出现。 */
    FoliaMenuButton entry(Player viewer, EmptyRack rack) {
        var journal = new CropJournal(menus.hasMenuResources(viewer), labels, items);
        return journal.button(Icon.FAMILY, text(labels.field("legacy.pair"), labels.action),
                journal.line("legacy.select")).withPlayerAction((click, player) -> {
            if (click.click() != ClickType.LEFT) {
                return;
            }
            player.closeInventory();
            if (!present(player, rack) || loans.selecting(player.getUniqueId())) {
                player.sendMessage(labels.field("initial.changed"));
                return;
            }
            picks.put(player.getUniqueId(), new Pick(click.player(), rack, breeding.snapshot(), null));
            player.sendMessage(labels.field("legacy.pickMain"));
        });
    }

    /** 原连接复核架、田和载入代次，不访问异区或强行加载。 */
    private boolean present(Player player, EmptyRack rack) {
        var at = rack.soil();
        var world = player.getWorld();
        return at.worldId().equals(world.getUID()) && Bukkit.isOwnedByCurrentRegion(world, at.chunkX(), at.chunkZ())
                && world.isChunkLoaded(at.chunkX(), at.chunkZ())
                && rack.equals(field.emptyRack(player, world.getBlockAt(at.x(), at.y(), at.z()), System.currentTimeMillis()))
                && !field.borrowing(rack) && !field.cultivating.containsKey(rack.rack().instanceId());
    }

    /** 实际原版交互通过最终权限裁定后才抵达。重复点选或过期不保留半份旧选择。 */
    boolean choose(Player player, Block soil, FoliaBlockInstance instance) {
        var pick = picks.remove(player.getUniqueId());
        if (pick == null) {
            return false;
        }
        if (!pick.actor().equals(players.referenceOf(player)) || pick.rules() != breeding.snapshot()
                || !player.getInventory().getItemInMainHand().isEmpty() || !present(player, pick.rack())
                || !CropField.reachable(player, soil) || !blocks.find(soil).filter(instance::equals).isPresent()
                || field.busy(soil, instance) || CropField.covered(soil)) {
            player.sendMessage(labels.field("initial.changed"));
            return true;
        }
        var plot = field.current(soil, instance, System.currentTimeMillis());
        var plant = plot.element();
        if (plant == null || !plant.mature() || !pick.actor().uuid().equals(plot.owner())) {
            player.sendMessage(labels.field("legacy.select"));
            return true;
        }
        var parent = new Parent(FoliaBlockPosition.capture(soil), instance, pick.actor().uuid(), plant,
                field.epoch(instance));
        if (!parent.adjacent(pick.rack().soil()) || pick.main() != null
                && pick.main().plant().origin().plantId().equals(plant.origin().plantId())) {
            player.sendMessage(labels.field("legacy.select"));
            return true;
        }
        if (loans.active(plant.origin().plantId())
                || supply.bound(soil, instance, parent.owner(), plant.origin().plantId())) {
            player.sendMessage(labels.field("legacy.busy"));
            return true;
        }
        if (pick.main() == null) {
            picks.put(parent.owner(), new Pick(pick.actor(), pick.rack(), pick.rules(), parent));
            player.sendMessage(labels.field("legacy.pickMate"));
            return true;
        }
        var page = new Offer(pick, parent);
        menus.openSession(pick.actor(), "", viewer -> new FoliaMenu(text(labels.field("legacy.pair")), 3, Map.of()))
                .thenCompose(session -> menus.watchForViewer(pick.actor(), session.id(), null, refresh -> {
                    page.signal = refresh;
                    return () -> page.closed = true;
                }, viewer -> layout(viewer, page))).whenComplete((ignored, failure) -> {
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.error("育种田", "无法打开传代报价。", TaskFuture.unwrapException(failure));
                    }
                });
        return true;
    }

    /**
     * 仅当前实体域内编辑，两株独立暂选，不持有物品或真实库存。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private static final class Offer {
        final Pick pick;
        final Parent mate;
        final Map<String, Integer> left = new HashMap<>();
        final Map<String, Integer> right = new HashMap<>();
        boolean second;
        int page;
        int upgrade;
        int direction;
        long revision;
        volatile boolean closed;
        Runnable signal;

        Offer(Pick pick, Parent mate) {
            this.pick = pick;
            this.mate = mate;
        }

        private void change() {
            revision++;
            signal.run();
        }
    }

    /** 两亲的当前原项各占一格。实付只绑定按槽号实际参与的整叠快照。 */
    private Map<Integer, FoliaMenuButton> layout(Player viewer, Offer page) {
        var pick = page.pick;
        var a = java.util.Objects.requireNonNull(pick.main());
        var b = page.mate;
        var journal = new CropJournal(menus.hasMenuResources(viewer), labels, items);
        var names = new ElementReadings(labels);
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var active = page.second ? b : a;
        var out = page.second ? page.right : page.left;
        var editing = text(labels.field("legacy.editing",
                Map.of("role", labels.field(page.second ? "legacy.mate" : "legacy.main"))), labels.action);
        for (var parent : List.of(a, b)) {
            var role = labels.field(parent == a ? "legacy.main" : "legacy.mate");
            var pos = parent.soil();
            var title = labels.field("legacy.parent", Map.of("role", role,
                    "location", pos.x() + ", " + pos.y() + ", " + pos.z()));
            var lines = new ArrayList<Component>();
            if (parent == active) {
                lines.add(editing);
            }
            lines.add(names.rank(parent.plant().origin()));
            lines.add(journal.line("legacy.limit", Map.of("count", parent.limit())));
            var selected = parent == a ? page.left : page.right;
            var stock = parent.plant().stock();
            for (String id : ElementStock.ITEMS) {
                if (stock.amount(id).signum() > 0) {
                    int give = selected.getOrDefault(id, 0);
                    lines.add(journal.line("legacy.item", Map.of("item", names.item(id), "give", give,
                            "left", stock.amount(id).subtract(BigDecimal.valueOf(give)).stripTrailingZeros().toPlainString())));
                }
            }
            buttons.put(parent == a ? 1 : 7, journal.button(parent == active ? Icon.FAMILY : Icon.TRAIT_LEGACY,
                    text(title, parent == active ? labels.action : labels.body), lines.toArray(Component[]::new))
                    .withPlayerAction((click, player) -> {
                        page.second = parent == b;
                        page.page = 0;
                        page.change();
                    }));
        }
        var stock = active.plant().stock();
        var available = ElementStock.ITEMS.stream().filter(id -> ElementStock.BASE.contains(id)
                || stock.compounds().containsKey(id)).toList();
        int pages = Math.ceilDiv(available.size(), 6);
        for (int i = 0; i < 6 && page.page * 6 + i < available.size(); i++) {
            var id = available.get(page.page * 6 + i);
            int n = out.getOrDefault(id, 0);
            var title = labels.field("legacy.item", Map.of("item", names.item(id), "give", n,
                    "left", stock.amount(id).subtract(BigDecimal.valueOf(n)).stripTrailingZeros().toPlainString()));
            var name = text(title, n > 0 ? labels.action : labels.body);
            var balance = names.available(stock, id);
            var adjust = journal.line("legacy.adjust");
            var button = page.page == 0
                    ? FoliaMenuButton.named(ElementReadings.SOURCES.get(i), name, List.of(editing, balance, adjust))
                    : journal.button(Icon.GENES, name, editing, balance, adjust);
            buttons.put(10 + i, button.withPlayerAction((click, player) -> {
                if (!click.click().isLeftClick() && !click.click().isRightClick()) {
                    return;
                }
                int delta = click.click().isShiftClick() ? 8 : 1;
                int limit = Math.min(stock.available(id).intValue(),
                        active.limit() + n - out.values().stream().mapToInt(Integer::intValue).sum());
                int next = Math.clamp(n + (click.click().isLeftClick() ? delta : -delta), 0, limit);
                if (next == 0) {
                    out.remove(id);
                } else {
                    out.put(id, next);
                }
                page.direction = 0;
                page.change();
            }).withShiftClicks());
        }
        if (pages > 1) {
            buttons.put(16, journal.button(Icon.BASKET, text(labels.field("legacy.page",
                    Map.of("page", page.page + 1, "pages", pages)), labels.action)).withPlayerAction((click, player) -> {
                page.page = (page.page + 1) % pages;
                page.change();
            }));
        }
        int low = Math.min(a.plant().origin().tier(), b.plant().origin().tier());
        var upgrades = ElementStock.RECIPES.stream().filter(r -> r.tier() == low + 1).toList();
        var recipe = page.upgrade == 0 ? null : upgrades.get(page.upgrade - 1);
        var level = recipe == null ? labels.field("legacy.plain")
                : labels.field("legacy.upgrade", Map.of("item", names.item(recipe.item())));
        if (!upgrades.isEmpty()) {
            var hint = new ArrayList<Component>();
            hint.add(journal.line("legacy.switchTier"));
            if (recipe != null) {
                hint.add(journal.line("legacy.needs",
                        Map.of("first", names.item(recipe.first()), "second", names.item(recipe.second()))));
            }
            buttons.put(18, journal.button(Icon.GENES, text(level, labels.action), hint.toArray(Component[]::new))
                    .withPlayerAction((click, player) -> {
                        page.upgrade = Math.floorMod(page.upgrade + (click.click().isRightClick() ? -1 : 1),
                                upgrades.size() + 1);
                        page.change();
                    }));
        }
        var choice = new Choice(pick.rack(), a, b, page.left, page.right, recipe == null ? null : recipe.item(), null);
        var directions = new LinkedHashSet<ElementDirection>();
        for (var parent : List.of(a, b)) {
            if (parent.plant().origin().direction() != null) {
                directions.add(parent.plant().origin().direction());
            }
        }
        if (choice.base() >= 85 && choice.base() <= 95) {
            for (String from : ElementStock.BASE) {
                for (String to : ElementStock.BASE) {
                    if (!from.equals(to) && choice.paid(from, to, 1)) {
                        var selected = new ElementDirection(from, to, false);
                        boolean full = ElementPairing.sameWay(a.plant().origin().direction(), selected)
                                || ElementPairing.sameWay(b.plant().origin().direction(), selected);
                        directions.add(new ElementDirection(from, to, full));
                    }
                }
            }
        }
        var direction = page.direction == 0 ? null : List.copyOf(directions).get(page.direction - 1);
        if (!directions.isEmpty() || choice.base() >= 85 && choice.base() <= 95) {
            var title = direction == null ? labels.field("legacy.neutral")
                    : labels.field(direction.full() ? "legacy.inherit" : "legacy.direction",
                    Map.of("from", names.item(direction.from()), "to", names.item(direction.to())));
            buttons.put(20, journal.button(Icon.FIELD_POLLEN, text(title, labels.action),
                    journal.line("legacy.directionHint")).withPlayerAction((click, player) -> {
                page.direction = Math.floorMod(page.direction + (click.click().isRightClick() ? -1 : 1),
                        directions.size() + 1);
                page.change();
            }));
        }
        var quote = ElementPairing.quote(new Choice(pick.rack(), a, b, page.left, page.right, choice.upgrade(), direction));
        buttons.put(25, journal.button(Icon.BACK, text(labels.field("initial.cancel"), labels.action))
                .withPlayerAction((click, player) -> player.closeInventory()));
        if (quote == null) {
            buttons.put(4, journal.button(Icon.SPROUT, text(labels.field("legacy.invalid"), labels.warning)));
            return buttons;
        }
        var child = new ArrayList<Component>();
        child.add(journal.line("legacy.rank", Map.of("generation", 1 + Math.max(a.plant().origin().generation(),
                b.plant().origin().generation()), "tier", quote.tier())));
        child.add(journal.line("legacy.capacity", Map.of("base", quote.base(), "chance",
                BigDecimal.valueOf(quote.chance()).movePointRight(2).setScale(4, RoundingMode.HALF_UP)
                        .stripTrailingZeros().toPlainString())));
        var amounts = names.amounts(quote.child(), false);
        amounts.forEach(line -> child.add(text(line, labels.body)));
        buttons.put(4, journal.button(Icon.SPROUT, text(labels.field("legacy.child"), labels.name),
                child.toArray(Component[]::new)));
        var amber = payment(viewer, quote.cost());
        int have = amber.available();
        var price = have >= quote.cost() ? journal.line("legacy.price", Map.of("cost", quote.cost(),
                "left", have - quote.cost())) : journal.line("legacy.short", Map.of("cost", quote.cost(), "have", have));
        var sample = amber.slots().values().stream().findFirst().map(ItemStack::clone)
                .orElseGet(() -> items.create(CropSamples.AMBER, 1));
        sample.setAmount(quote.cost());
        buttons.put(24, FoliaMenuButton.described(sample, price));
        if (have >= quote.cost()) {
            long revision = page.revision;
            var result = amounts.size() <= 2
                    ? journal.line("legacy.outcome", Map.of("tier", quote.tier(),
                            "items", String.join(labels.messages.text("guide.teaneko.trait.separator"), amounts)))
                    : journal.line("legacy.outcomeMore", Map.of("tier", quote.tier(), "count", amounts.size()));
            buttons.put(22, journal.button(Icon.ACTION_CONFIRM, text(labels.field("legacy.confirm"), labels.action),
                    result, price, journal.line("legacy.rest")).withPlayerStage((click, player) -> {
                if (click.click() != ClickType.LEFT || page.closed || revision != page.revision
                        || !pick.actor().equals(click.player())) {
                    return CompletableFuture.completedFuture(null);
                }
                page.closed = true;
                player.closeInventory();
                if (pick.rules() != breeding.snapshot() || !present(player, pick.rack())) {
                    player.sendMessage(labels.field("initial.changed"));
                    return CompletableFuture.completedFuture(null);
                }
                return generation.confirm(player, quote, amber.slots()).thenCompose(outcome ->
                        execution.runForPlayer(pick.actor(), current -> current.sendMessage(switch (outcome) {
                            case COMMITTED -> labels.field("legacy.done", Map.of("cost", quote.cost()));
                            case REJECTED -> labels.field("initial.changed");
                            case FULL -> labels.field("initial.bagFull");
                            case UNCERTAIN -> labels.field("initial.check");
                        })));
            }));
        }
        return buttons;
    }

    /**
     * 同组件的一组芽珀。本次只提交扣料涉及的原槽整叠，不能拼接不同改名品。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Payment(int available, Map<Integer, ItemStack> slots) {
    }

    /**
     * 同品普通芽珀优先。满包时按交易层的升序扣法，从可清空且后续合计足额的槽开始。
     * 若没有可腾位组合，保留原满包试装和拒绝反馈。
     */
    private Payment payment(Player player, int cost) {
        var ordinary = items.create(CropSamples.AMBER, 1);
        var groups = new ArrayList<Map<Integer, ItemStack>>();
        boolean full = true;
        for (int slot = 0; slot < 36; slot++) {
            var stack = player.getInventory().getItem(slot);
            if (stack == null || stack.isEmpty()) {
                full = false;
                continue;
            }
            if (stack.getAmount() > stack.getMaxStackSize() || items.keyOf(stack).filter(CropSamples.AMBER::equals).isEmpty()) {
                continue;
            }
            var group = groups.stream().filter(g -> g.values().iterator().next().isSimilar(stack)).findFirst()
                    .orElse(null);
            if (group == null) {
                group = new java.util.LinkedHashMap<>();
                if (ordinary.isSimilar(stack)) {
                    groups.addFirst(group);
                } else {
                    groups.add(group);
                }
            }
            group.put(slot, stack.clone());
        }
        Payment fallback = null;
        int most = 0;
        for (var group : groups) {
            int have = group.values().stream().mapToInt(ItemStack::getAmount).sum();
            most = Math.max(most, have);
            if (have < cost) {
                continue;
            }
            int remaining = have;
            int first = -1;
            if (full) {
                for (var entry : group.entrySet()) {
                    if (remaining < cost) {
                        break;
                    }
                    if (entry.getValue().getAmount() <= cost) {
                        first = entry.getKey();
                        break;
                    }
                    remaining -= entry.getValue().getAmount();
                }
            }
            var chosen = new HashMap<Integer, ItemStack>();
            int need = cost;
            for (var entry : group.entrySet()) {
                if (entry.getKey() >= first) {
                    chosen.put(entry.getKey(), entry.getValue());
                    need -= entry.getValue().getAmount();
                    if (need <= 0) {
                        break;
                    }
                }
            }
            var result = new Payment(have, Map.copyOf(chosen));
            if (!full || first >= 0) {
                return result;
            }
            if (fallback == null) {
                fallback = result;
            }
        }
        return fallback == null ? new Payment(most, Map.of()) : fallback;
    }
}
