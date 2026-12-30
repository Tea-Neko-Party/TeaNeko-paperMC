package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.Material;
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
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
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
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.feature.breeding.ElementPlant.WIND_COST;

/**
 * 一次登录内的隔畦借粉。四处实点仅授权这一对亲本，抽取仍由原架的自然时钟驱动。
 * 点击、提交和到期复核都在玩家实体域，并且必须同时持有现场。异域通知只能撤销或排队。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
@TeaNekoInitializer(dependsOn = {FoliaBlockService.class, FoliaPlayerDirectory.class, PollenProof.class})
final class PollenLoans implements ITeaNekoInitializer, Listener {
    private final CropField field;
    private final CropBreeding breeding;
    private final FoliaBlockService blocks;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final FoliaMenuService menus;
    private final CropLabels labels;
    private final PollenProof proof;
    private final ElementSupply supply;
    private final ILogger logger;
    private final RegistrationSlot<Listener> listener = new RegistrationSlot<>("隔畦借粉", HandlerList::unregisterAll);
    private final Map<UUID, Choice> selecting = new ConcurrentHashMap<>();
    private final Map<UUID, Authorization> active = new ConcurrentHashMap<>();
    private volatile boolean open;

    PollenLoans(CropField field, CropBreeding breeding, FoliaBlockService blocks, FoliaPlayerDirectory players,
                FoliaExecutionService execution, FoliaMenuService menus, CropLabels labels, PollenProof proof,
                ILogger logger, ElementSupply supply) {
        this.supply = supply;
        this.field = field;
        this.breeding = breeding;
        this.blocks = blocks;
        this.players = players;
        this.execution = execution;
        this.menus = menus;
        this.labels = labels;
        this.proof = proof;
        this.logger = logger;
    }

    /** 规则切换不能沿用旧授权，按确认时的实际快照核对。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        listener.register(() -> this, events -> plugin.getServer().getPluginManager().registerEvents(events, plugin));
        open = true;
    }

    /** 已进同号证明的交付由证明服务排空，未抽的授权不跨启动。 */
    @Override
    public void close() {
        open = false;
        listener.close();
        selecting.clear();
        active.values().forEach(this::release);
    }

    /**
     * 保留实际点中的田或上架，复验时不能把点上架取得的许可挪给另一架。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private record Site(FoliaBlockPosition soil, FoliaBlockInstance field, FoliaBlockPosition hit,
                        FoliaBlockInstance clicked) {
        boolean adjacent(Site other) {
            var pos = other.soil;
            return soil.worldId().equals(pos.worldId()) && soil.y() == pos.y()
                    && Math.max(Math.abs(soil.x() - pos.x()), Math.abs(soil.z() - pos.z())) == 1;
        }

        String location() {
            return "(" + soil.x() + ", " + soil.y() + ", " + soil.z() + ")";
        }
    }

    /**
     * 预览不锁地。先点的亲本记录原株号，最后由本人补点唯一近亲，再给确认按钮。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private static final class Choice {
        final FoliaOnlinePlayerRef actor;
        final Site source;
        final ElementPlant plant;
        final HybridSnapshot rules;
        volatile @Nullable Site remote;
        @Nullable CropPlant remotePlant;
        volatile @Nullable Site target;
        @Nullable EmptyRack rack;
        volatile @Nullable Site local;
        @Nullable CropPlant localPlant;
        List<CropParent> parents = List.of();

        Choice(FoliaOnlinePlayerRef actor, Site source, ElementPlant plant, HybridSnapshot rules) {
            this.actor = actor;
            this.source = source;
            this.plant = plant;
            this.rules = rules;
        }

        boolean includes(Predicate<FoliaBlockPosition> test) {
            return test.test(source.soil) || remote != null && test.test(remote.soil)
                    || target != null && test.test(target.soil) || local != null && test.test(local.soil);
        }
    }

    boolean active(UUID plantId) {
        return active.containsKey(plantId);
    }

    boolean selecting(UUID player) {
        return selecting.containsKey(player);
    }

    boolean involved(UUID player, FoliaBlockPosition soil) {
        return active.values().stream().anyMatch(a -> a.choice.actor.uuid().equals(player)
                && a.choice.includes(soil::equals));
    }

    /** 改用途、取回或主动撤销，均在原玩家域解除未抽的许可。 */
    void cancel(UUID plantId) {
        var authorization = active.get(plantId);
        if (authorization != null) {
            release(authorization);
        }
        selecting.values().removeIf(choice -> choice.plant.origin().plantId().equals(plantId));
    }

    /** 供能者已经在原田合法右键，并从同一连接的管理窗明确选择。 */
    void select(Player player, Block soil, FoliaBlockInstance instance, CropFieldState shown) {
        var element = shown.element();
        if (!open || !proof.ready() || element == null || !element.mature()
                || !player.getUniqueId().equals(shown.owner()) || !CropField.reachable(player, soil)
                || field.busy(soil, instance) || active(element.origin().plantId())
                || supply.bound(soil, instance, player.getUniqueId(), element.origin().plantId())) {
            player.sendMessage(labels.field("initial.changed"));
            return;
        }
        var missing = WIND_COST.subtract(element.stock().available("wind"));
        if (missing.signum() > 0) {
            player.sendMessage(labels.field("initial.noWind", Map.of("missing", missing.stripTrailingZeros().toPlainString())));
            return;
        }
        var position = FoliaBlockPosition.capture(soil);
        var choice = new Choice(players.referenceOf(player), new Site(position, instance, position, instance),
                element, breeding.snapshot());
        selecting.put(player.getUniqueId(), choice);
        player.sendMessage(labels.field("initial.range"));
        player.sendMessage(labels.field("initial.select"));
    }

    /** 每次仅在原生包完成最终权限裁定后接收一个点，点回本株即放弃未确认选择。 */
    boolean choose(Player player, Block clicked, Block soil, FoliaBlockInstance instance) {
        var choice = selecting.get(player.getUniqueId());
        if (choice == null) {
            return false;
        }
        var hit = blocks.find(clicked).orElse(null);
        long now = System.currentTimeMillis();
        if (hit == null || !CropField.reachable(player, clicked) || !validSource(player, choice)
                || field.busy(soil, instance)) {
            reject(player, choice, "forbidden");
            return true;
        }
        var site = new Site(FoliaBlockPosition.capture(soil), instance, FoliaBlockPosition.capture(clicked), hit);
        if (site.soil.equals(choice.source.soil)) {
            reject(player, choice, "cancelled");
        } else if (choice.remote == null) {
            var parent = field.current(soil, instance, now).plant();
            if (!site.adjacent(choice.source) || parent == null || parent.matureAt() > now) {
                player.sendMessage(labels.field("initial.needRemote"));
                return true;
            }
            choice.remotePlant = parent;
            choice.remote = site;
            player.sendMessage(labels.field("initial.chooseRack"));
        } else if (choice.target == null) {
            if (!site.adjacent(choice.source) || site.soil.chunkX() != choice.source.soil.chunkX()
                    || site.soil.chunkZ() != choice.source.soil.chunkZ()) {
                player.sendMessage(labels.field("initial.range"));
                return true;
            }
            if (site.adjacent(choice.remote) || site.soil.equals(choice.remote.soil)) {
                reject(player, choice, "needRemote");
                return true;
            }
            var rack = field.emptyRack(player, clicked, now);
            if (rack == null || !rack.field().equals(instance) || !rack.soil().equals(site.soil)
                    || field.borrowing(rack) || field.cultivating.containsKey(rack.rack().instanceId())) {
                player.sendMessage(labels.field("initial.chooseRack"));
                return true;
            }
            if (!parentMatches(player, choice.remote, choice.remotePlant, now)) {
                reject(player, choice, "invalidated");
                return true;
            }
            var near = field.neighbors(soil, now).entrySet().stream()
                    .filter(entry -> entry.getValue().matureAt() <= now).toList();
            if (near.size() != 1) {
                reject(player, choice, near.isEmpty() ? "needLocal" : "natural");
                return true;
            }
            int slot = near.getFirst().getKey();
            var local = soil.getRelative(slot % 3 - 1, 0, slot / 3 - 1);
            var localField = blocks.find(local).orElseThrow();
            var pos = FoliaBlockPosition.capture(local);
            choice.rack = rack;
            choice.localPlant = near.getFirst().getValue();
            choice.local = new Site(pos, localField, pos, localField);
            choice.target = site;
            player.sendMessage(labels.field("initial.chooseLocal", Map.of("local",
                    name(choice.local, choice.localPlant))));
        } else if (!site.soil.equals(choice.local.soil) || !site.field.equals(choice.local.field)) {
            reject(player, choice, "invalidated");
        } else {
            choice.local = site;
            choice.parents = List.of(parent(site, choice.localPlant, choice.target),
                    parent(choice.remote, choice.remotePlant, choice.target));
            preview(player, choice);
        }
        return true;
    }

    private void reject(Player player, Choice choice, String reason) {
        selecting.remove(player.getUniqueId(), choice);
        player.sendMessage(labels.field("initial." + reason));
    }

    private String name(Site site, CropPlant plant) {
        return breeding.species(plant.strain().species()).name() + " " + site.location();
    }

    private static CropParent parent(Site site, CropPlant plant, Site target) {
        return CropParent.borrow(site.soil.x() - target.soil.x(), site.soil.z() - target.soil.z(),
                plant.strain(), plant.matureAt(), site.field.instanceId(), plant.id());
    }

    /** 先判持区与加载再取方块；不因读亲本而要求它和落账处同块。 */
    private @Nullable Block resolve(Player player, Site site) {
        var world = player.getWorld();
        var pos = site.soil;
        if (!world.getUID().equals(pos.worldId()) || !Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                || !world.isChunkLoaded(pos.chunkX(), pos.chunkZ())) {
            return null;
        }
        var soil = world.getBlockAt(pos.x(), pos.y(), pos.z());
        var hit = world.getBlockAt(site.hit.x(), site.hit.y(), site.hit.z());
        return CropField.reachable(player, hit) && hit.getType() == site.clicked.carrier()
                && soil.getType() == site.field.carrier() && blocks.find(hit).filter(site.clicked::equals).isPresent()
                && blocks.find(soil).filter(site.field::equals).isPresent() && !field.busy(soil, site.field)
                ? soil : null;
    }

    private boolean validSource(Player player, Choice choice) {
        if (!open || !proof.ready() || !choice.actor.equals(players.referenceOf(player))
                || choice.rules != breeding.snapshot()) {
            return false;
        }
        var soil = resolve(player, choice.source);
        if (soil == null || CropField.covered(soil)) {
            return false;
        }
        var current = field.read(soil, choice.source.field);
        return player.getUniqueId().equals(current.owner()) && choice.plant.equals(current.element())
                && choice.plant.mature() && choice.plant.stock().available("wind").compareTo(WIND_COST) >= 0
                && !supply.bound(soil, choice.source.field, player.getUniqueId(), choice.plant.origin().plantId());
    }

    private boolean parentMatches(Player player, Site site, CropPlant parent, long now) {
        var soil = resolve(player, site);
        if (soil == null) {
            return false;
        }
        var plot = field.current(soil, site.field, now);
        var plant = plot.plant();
        return plot.harvest() == null && plant != null && plant.id().equals(parent.id())
                && plant.strain().equals(parent.strain()) && plant.matureAt() == parent.matureAt()
                && plant.matureAt() <= now;
    }

    /** 自然检测优先结清；即便本次空检，只要自然双亲已齐也不准再借。 */
    private @Nullable String problem(Player player, Choice choice, long now) {
        if (!validSource(player, choice) || !parentMatches(player, choice.remote, choice.remotePlant, now)
                || !parentMatches(player, choice.local, choice.localPlant, now)) {
            return "forbidden";
        }
        var target = resolve(player, choice.target);
        if (target == null) {
            return "forbidden";
        }
        var hit = choice.target.hit;
        var rack = field.emptyRack(player, player.getWorld().getBlockAt(hit.x(), hit.y(), hit.z()), now);
        var mature = field.neighbors(target, now).values().stream().filter(p -> p.matureAt() <= now).toList();
        if (mature.size() > 1) {
            return "natural";
        }
        if (!choice.rack.equals(rack) || field.cultivating.containsKey(choice.rack.rack().instanceId())
                || mature.size() != 1 || !mature.getFirst().id().equals(choice.localPlant.id())) {
            return "invalidated";
        }
        return null;
    }

    /** 确认页只显示已有事实。关窗或换页后不能再用旧按钮发起一次授权。 */
    private void preview(Player player, Choice choice) {
        var reason = problem(player, choice, System.currentTimeMillis());
        if (reason != null) {
            reject(player, choice, reason);
            return;
        }
        var cancel = FoliaMenuButton.named(Material.BARRIER, text(labels.field("initial.cancel")))
                .withPlayerAction((click, viewer) -> viewer.closeInventory());
        var lines = List.of(
                text(labels.field("initial.local",
                        Map.of("local", name(choice.local, choice.localPlant))), labels.body),
                text(labels.field("initial.remote",
                        Map.of("remote", name(choice.remote, choice.remotePlant))), labels.body),
                text(labels.field("initial.target", Map.of("location", choice.target.location())), labels.body),
                text(labels.field("initial.wind", Map.of("wind", WIND_COST.toPlainString())), labels.warning),
                text(labels.field("initial.keep"), labels.body),
                text(labels.field("initial.odds"), labels.body),
                text(labels.field("initial.stay"), labels.body))
                .stream().map(line -> line.decoration(ITALIC, false)).toList();
        var allow = FoliaMenuButton.named(Material.LIME_DYE, text(labels.field("initial.allow")), lines)
                .withPlayerAction((click, viewer) -> {
                    if (click.click() == ClickType.LEFT) {
                        confirm(viewer, choice);
                        viewer.closeInventory();
                    }
                });
        menus.openSession(choice.actor, "", viewer -> {
            if (selecting.get(choice.actor.uuid()) != choice || problem(viewer, choice, System.currentTimeMillis()) != null) {
                throw new CancellationException("借粉预览的原田已变化。");
            }
            return new FoliaMenu(text(labels.field("initial.borrow")), 1, Map.of(2, cancel, 6, allow));
        }).thenCompose(session -> session.closed()).whenComplete((ignored, failure) -> {
            selecting.remove(choice.actor.uuid(), choice);
            if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                logger.error("育种田", "借粉预览失败。", TaskFuture.unwrapException(failure));
            }
        });
    }

    private void confirm(Player player, Choice choice) {
        long now = System.currentTimeMillis();
        var reason = problem(player, choice, now);
        if (reason != null || !selecting.remove(choice.actor.uuid(), choice)) {
            player.sendMessage(labels.field("initial." + (reason == null ? "invalidated" : reason)));
            return;
        }
        var loan = new Authorization(choice, now + PollenWindow.interval(choice.parents, now, breeding),
                this::request, this::revoke);
        UUID id = choice.plant.origin().plantId();
        if (active.putIfAbsent(id, loan) != null) {
            player.sendMessage(labels.field("initial.busy"));
            return;
        }
        if (field.loans.putIfAbsent(choice.target.field.instanceId(), loan.window) != null) {
            active.remove(id, loan);
            player.sendMessage(labels.field("initial.busy"));
            return;
        }
        try {
            synchronized (loan) {
                if (loan.live.get()) {
                    loan.watches.add(field.watch(choice.target.soil, () -> request(loan)));
                    loan.watches.add(field.watch(choice.remote.soil, () -> request(loan)));
                    loan.watches.add(breeding.watchRules(() -> revoke(loan, false)));
                }
            }
            if (!open || breeding.snapshot() != choice.rules || !loan.live.get()) {
                revoke(loan, false);
                return;
            }
            var target = resolve(player, choice.target);
            if (target == null) {
                revoke(loan, false);
                return;
            }
            field.current(target, choice.target.field, now);
            if (loan.live.get()) {
                field.changes.changed(choice.source.soil);
                player.sendMessage(labels.field("initial.waiting"));
            }
        } catch (RuntimeException failure) {
            release(loan);
            throw failure;
        }
    }

    /** 只清本次连接的意向，已经受理的双田证明不再依赖玩家是否在线。 */
    @EventHandler
    public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        selecting.remove(id);
        active.values().stream().filter(a -> a.choice.actor.uuid().equals(id)).forEach(this::release);
    }

    /** 四处任意一处卸载均结束本次授权，即使同名同株重新载入也不能续用。 */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void unload(ChunkUnloadEvent event) {
        var chunk = event.getChunk();
        var world = chunk.getWorld().getUID();
        Predicate<FoliaBlockPosition> match = pos -> pos.worldId().equals(world)
                && pos.chunkX() == chunk.getX() && pos.chunkZ() == chunk.getZ();
        selecting.values().removeIf(choice -> choice.includes(match));
        active.values().stream().filter(a -> a.choice.includes(match)).forEach(a -> revoke(a, false));
    }

    /** 仅看本人的真实拒绝；正常选点使用延期接管，此时尚未被平台消费。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void denied(PlayerInteractEvent event) {
        var block = event.getClickedBlock();
        if (block == null || event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK
                || event.useInteractedBlock() != Event.Result.DENY && event.useItemInHand() != Event.Result.DENY) {
            return;
        }
        var id = event.getPlayer().getUniqueId();
        var pos = FoliaBlockPosition.capture(block);
        Predicate<FoliaBlockPosition> same = soil -> soil.worldId().equals(pos.worldId()) && soil.x() == pos.x()
                && soil.z() == pos.z() && (soil.y() == pos.y() || soil.y() + 1 == pos.y());
        selecting.remove(id);
        active.values().stream().filter(a -> a.choice.actor.uuid().equals(id) && a.choice.includes(same))
                .forEach(a -> revoke(a, false));
    }

    /**
     * 同一架到期只投递一次。玩家离开、改权与卸载可在别处取消，只有取得最终使用权的人才能交证明。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.14.0
     * @version MC-1.14.0
     */
    private static final class Authorization {
        private final Choice choice;
        private final AtomicBoolean live = new AtomicBoolean(true);
        private final AtomicBoolean queued = new AtomicBoolean();
        private final List<AutoCloseable> watches = new ArrayList<>();
        private final PollenWindow.Loan window;

        private Authorization(Choice choice, long due, Consumer<Authorization> request,
                              BiConsumer<Authorization, Boolean> revoke) {
            this.choice = choice;
            window = new PollenWindow.Loan(choice.plant.origin().plantId(), due, () -> request.accept(this),
                    natural -> revoke.accept(this, natural));
        }
    }

    private void request(Authorization loan) {
        if (loan.live.get() && loan.queued.compareAndSet(false, true)) {
            execution.runForPlayerLater(loan.choice.actor, 1, player -> verify(loan, player)).whenComplete((ignored, failure) -> {
                loan.queued.set(false);
                if (failure != null) {
                    release(loan);
                    if (!(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        logger.error("育种田", "借粉核查失败。", TaskFuture.unwrapException(failure));
                    }
                }
            });
        }
    }

    /** 进入实体域后再让普通架结算到此刻。空检只改本次授权期限，不补抽。 */
    private void verify(Authorization loan, Player player) {
        var choice = loan.choice;
        if (!loan.live.get()) {
            return;
        }
        long now = System.currentTimeMillis();
        var reason = problem(player, choice, now);
        if (reason != null) {
            if (release(loan)) {
                player.sendMessage(labels.field("initial." + reason));
            }
            return;
        }
        if (!loan.live.get() || now < loan.window.due) {
            return;
        }
        var target = resolve(player, choice.target);
        var source = resolve(player, choice.source);
        if (target == null || source == null || choice.rules != breeding.snapshot()) {
            revoke(loan, false);
            return;
        }
        var before = field.read(target, choice.target.field);
        var original = field.read(source, choice.source.field);
        var success = breeding.detect(choice.parents, 1, ThreadLocalRandom.current(), choice.rules);
        if (success == null) {
            loan.window.due = now + PollenWindow.interval(choice.parents, now, breeding);
            field.current(target, choice.target.field, now);
            return;
        }
        var child = CropPlant.start(breeding.species(success.strain().species()), success.strain(),
                now, success.pedigree());
        var after = field.seedling(before, child, field.weeds(target, now), now, null);
        var spent = original.planted(choice.actor.uuid(), choice.plant.spendWind(WIND_COST));
        if (choice.rules != breeding.snapshot() || !release(loan)) {
            return;
        }
        proof.commit(target, choice.rack, before, after, source, choice.source.field, original, spent)
                .whenComplete((committed, failure) -> execution.runForPlayer(choice.actor, current -> {
                    if (failure != null) {
                        current.sendMessage(labels.field("initial.check"));
                    } else if (Boolean.TRUE.equals(committed)) {
                        current.sendMessage(labels.field("initial.born", Map.of("wind", WIND_COST.toPlainString())));
                    } else {
                        current.sendMessage(labels.field("initial.invalidated"));
                    }
                }));
    }

    private void revoke(Authorization loan, boolean natural) {
        if (release(loan) && open) {
            execution.runForPlayer(loan.choice.actor, viewer -> viewer.sendMessage(
                    labels.field(natural ? "initial.natural" : "initial.invalidated")));
        }
    }

    /** 成功取得一次性处理权后，后续回调只能退出。 */
    private boolean release(Authorization loan) {
        var choice = loan.choice;
        if (!loan.live.compareAndSet(true, false)) {
            return false;
        }
        synchronized (loan) {
            for (var watch : loan.watches) {
                try {
                    watch.close();
                } catch (Exception failure) {
                    logger.error("育种田", "释放借粉观察失败。", failure);
                }
            }
            loan.watches.clear();
        }
        field.loans.remove(choice.target.field.instanceId(), loan.window);
        active.remove(choice.plant.origin().plantId(), loan);
        field.changes.changed(choice.source.soil);
        return true;
    }
}
