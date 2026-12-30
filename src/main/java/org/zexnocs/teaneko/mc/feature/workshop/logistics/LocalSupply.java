package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Reserve;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Stamp;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyPermit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyRoute;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplySetting;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingInput;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingProduct;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static java.util.concurrent.CompletableFuture.failedStage;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;

/**
 * 一台转运器只走正反两面的一条线。现场试送与持续补料共用同主事务和受料机验料，途中没有库存。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.11.0
 * @version MC-1.14.0
 */
final class LocalSupply {
    private final IWorkshop workshop;
    private final FoliaExecutionService execution;
    private final ProcessingInput input;
    private final Consumer<MachineRef> notifyDelivery;
    private final UUID session = UUID.randomUUID();
    private final Map<MachineRef, Receipt> receipts = new ConcurrentHashMap<>();
    private final Map<FoliaOnlinePlayerRef, ReceiptView> views = new ConcurrentHashMap<>();
    private volatile boolean closed;

    LocalSupply(IWorkshop workshop, FoliaExecutionService execution, ProcessingInput input,
                Consumer<MachineRef> notifyDelivery) {
        this.workshop = workshop;
        this.execution = execution;
        this.input = input;
        this.notifyDelivery = notifyDelivery;
    }

    /**
     * 本人确认的方向、工艺和前像。单份产量只用于展示，试送仍只交一件原料。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.11.0
     * @version MC-1.14.0
     */
    record Preview(UUID opId, MachineRef entry, SupplyRoute route, Action action, @Nullable UUID permit,
                   Map<MachineRef, Stamp> stamps, int sourceCount, int targetCount, int reserve,
                   int amount, @Nullable StackSample result, int resultAmount, @Nullable String problem, UUID session) {
        Preview {
            stamps = Map.copyOf(stamps);
        }
    }

    /**
     * 现场读数及原许可最近一次实送。出口缺口只解释本次受阻，不写入预览或许可。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.11.0
     * @version MC-1.14.0
     */
    record Status(int sent, int sourceCount, int targetCount, int reserve, int clearance,
                  @Nullable StackSample result, int resultAmount, @Nullable String problem) {
        /** 忙、堵或料不足时可以先核准等待，旧料和错误样品均不得授权。 */
        boolean canEnable() {
            return result != null && !"legacy_input".equals(problem) && !"recheck".equals(problem);
        }
    }

    /**
     * 仓前单独授权的全仓留量。与任一条转运许可的生命周期无关。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record ReservePreview(UUID opId, MachineRef silo, Stamp stamp, int current, int amount,
                          @Nullable String problem, UUID session) {
    }

    /**
     * 一次读取的来源实存，交付时只扣原仓库存或原加工报价。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Source(@Nullable SiloStock stock, Transfer.@Nullable Offer offer, int reserve) {
        int count() {
            return stock != null ? stock.amount() : offer != null ? offer.available() : 0;
        }

        @Nullable StackSample sample() {
            return stock != null ? stock.sample() : offer == null ? null : offer.sample();
        }

        /** 仅在实体或受料区域解码完整组件。试送后上游恰好取空，仍可按原品样明确授权。 */
        boolean matches(SupplyRoute route) {
            if (stock == null && !ProcessingProduct.matches(route.source().type(), route.sample())) {
                return false;
            }
            var sample = sample();
            return sample == null ? stock == null : route.sample().similar(sample);
        }
    }

    /** 玩家实体域按背面实物列出正面的可选工艺，不从载体、邻机类型或空闲状态猜品。 */
    List<SupplyRoute> choices(MachineRef transporter) {
        var routes = new NetworkRoutes(workshop, transporter);
        if (closed || routes.occupied(transporter) || !workshop.online(transporter) || workshop.pending(transporter)) {
            return List.of();
        }
        var available = new ArrayList<SupplyRoute>();
        for (var target : routes.adjacentProcessors(transporter)) {
            var source = routes.behind(transporter, target);
            if (source == null || !workshop.online(source) || !workshop.online(target)
                    || workshop.pending(source) || workshop.pending(target)) {
                continue;
            }
            var stock = source(source, 0, null);
            var sample = stock.sample();
            if (sample == null) {
                continue;
            }
            var quote = input.inspect(target, sample);
            if (quote.recipe() == null) {
                continue;
            }
            var route = new SupplyRoute(source, transporter, target, sample, quote.recipe(), 8, 0);
            if (routes.free(route) && stock.matches(route)) {
                available.add(route);
            }
        }
        return List.copyOf(available);
    }

    /** 同主操作内重读本笔草稿；预览和唤醒筛选才允许只读目录快照。 */
    private Source source(MachineRef ref, int reserve, @Nullable IWorkshopEdit edit) {
        if (!SILO.equals(ref.type())) {
            return new Source(null, edit == null ? workshop.offer(ref) : edit.offer(ref), reserve);
        }
        if (edit == null) {
            return new Source(workshop.read(ref, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY), null,
                    workshop.read(ref, Reserve.KEY, Reserve.class, Reserve.EMPTY).amount());
        }
        return new Source(edit.read(ref, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY), null,
                edit.read(ref, Reserve.KEY, Reserve.class, Reserve.EMPTY).amount());
    }

    /** 减权页面可附上现场读数，但读数缺失或随后变化不影响撤销原许可。 */
    Preview preview(MachineRef entry, SupplyRoute route, Action action) {
        var stamps = stamps(workshop, route);
        var routes = new NetworkRoutes(workshop, entry);
        var current = routes.supplies(route.transporter()).stream()
                .filter(line -> line.route().equals(route)).findFirst().orElse(null);
        boolean first = action == Action.TRY_ONE || action == Action.ENABLE;
        var permit = first || current == null ? null : current.id();
        var problem = authorization(routes, entry, route, action, permit);
        var status = new Status(0, 0, 0, route.reserve(), 0, null, 0, problem);
        if (problem == null) {
            if (action == Action.PAUSE || action == Action.REVOKE) {
                status = observe(route, stamps, 0, false);
            } else {
                status = inspect(route, 0, action == Action.TRY_ONE, null);
                problem = stamps.equals(stamps(workshop, route)) ? status.problem() : "recheck";
            }
        }
        return new Preview(UUID.randomUUID(), entry, route, action, permit, stamps,
                status.sourceCount(), status.targetCount(), status.reserve(),
                action == Action.TRY_ONE && problem == null ? 1 : 0, status.result(), status.resultAmount(),
                problem, session);
    }

    /** 每次重绘只展示本许可的实收，不将其他线路的回执或设置成功计入数量。 */
    Status status(SupplyPermit permit) {
        var route = permit.route();
        var routes = new NetworkRoutes(workshop, route.transporter());
        if (closed || !routes.unique(permit)) {
            return new Status(0, 0, 0, route.reserve(), 0, null, 0, "revoked");
        }
        var receipt = receipts.get(route.transporter());
        int sent = receipt != null && receipt.permit().equals(permit.id()) ? receipt.amount() : 0;
        return observe(route, stamps(workshop, route), sent, permit.enabled());
    }

    /** 草稿只看原来的三台机器和样品，未点击动作时不生成操作号。 */
    Status candidate(NetworkRoutes routes, SupplyRoute route) {
        if (closed || !routes.free(route)) {
            return new Status(0, 0, 0, route.reserve(), 0, null, 0, routes.connected(route) ? "assigned" : "revoked");
        }
        return observe(route, stamps(workshop, route), 0, true);
    }

    /** 只读提示不参与授权。原件不可用时让页面明确标示无法核实，不把缺省值冒充实存。 */
    private Status observe(SupplyRoute route, Map<MachineRef, Stamp> stamps, int sent, boolean moving) {
        var problem = offline(route);
        if (problem == null) {
            try {
                var status = inspect(route, sent, moving, null);
                if (stamps.equals(stamps(workshop, route)) && offline(route) == null) {
                    return status;
                }
                problem = "recheck";
            } catch (IllegalArgumentException | IllegalStateException invalid) {
                problem = "mismatch";
            }
        }
        return new Status(sent, 0, 0, route.reserve(), 0, null, 0, problem);
    }

    /** 启用与恢复允许先等货或等批次结束，不能据异料、错误工艺或无效原件授权。 */
    private Status inspect(SupplyRoute route, int sent, boolean moving, @Nullable IWorkshopEdit edit) {
        var stock = source(route.source(), route.reserve(), edit);
        var quote = input.inspect(route.target(), route.sample());
        String problem = null;
        if (!route.recipe().equals(quote.recipe()) || "mismatch".equals(quote.problem()) || !stock.matches(route)) {
            return new Status(sent, 0, 0, stock.reserve(), 0, null, 0, "mismatch");
        } else if ("legacy_input".equals(quote.problem()) || "recheck".equals(quote.problem())) {
            problem = quote.problem();
        } else if (moving) {
            problem = quote.problem();
            if (problem == null && quote.stored() >= route.fillTo()) {
                problem = "enough";
            }
            if (problem == null && stock.count() <= stock.reserve()) {
                problem = stock.count() == 0 ? "empty" : "reserved";
            }
        }
        int clearance = "blocked".equals(problem) ? quote.clearance() : 0;
        return new Status(sent, stock.count(), quote.stored(), stock.reserve(), clearance, quote.result(),
                quote.resultAmount(), problem);
    }

    /** 试送和新授权只能在转运器前确认；原线任一端都可暂停、恢复或解除。 */
    private @Nullable String authorization(NetworkRoutes routes, MachineRef entry, SupplyRoute route, Action action,
                                           @Nullable UUID permit) {
        var controller = route.transporter();
        if (closed || !entry.equals(routes.find(entry.instanceId()))
                || !controller.equals(routes.find(controller.instanceId()))) {
            return "revoked";
        }
        if (!entry.equals(controller) && (!entry.equals(route.source()) && !entry.equals(route.target())
                || action == Action.TRY_ONE || action == Action.ENABLE)) {
            return "denied";
        }
        if (!workshop.online(entry)) {
            return "unloaded";
        }
        if (workshop.pending(entry) || workshop.pending(controller)) {
            return "unsettled";
        }
        if (action == Action.PAUSE || action == Action.REVOKE) {
            return routes.supplies(controller).stream().anyMatch(line -> line.id().equals(permit)
                    && line.route().equals(route) && (line.enabled() || action == Action.REVOKE)) ? null : "revoked";
        }
        if (!routes.connected(route)) {
            return "revoked";
        }
        if (action == Action.RESUME) {
            if (permit == null || !routes.unique(new SupplyPermit(permit, route, false))) {
                return "revoked";
            }
        } else if (permit != null || !routes.free(route)) {
            return "assigned";
        }
        return offline(route);
    }

    /** 无需强载，任一端待核或不可见都等下一次真实变更。 */
    private @Nullable String offline(SupplyRoute route) {
        for (var ref : List.of(route.source(), route.transporter(), route.target())) {
            if (workshop.pending(ref)) {
                return "unsettled";
            }
            if (!workshop.online(ref)) {
                return "unloaded";
            }
        }
        return null;
    }

    /** 实例、修订和本轮加载代次一并冻结，只有修订参与持久请求身份。 */
    static Map<MachineRef, Stamp> stamps(IWorkshop workshop, SupplyRoute route) {
        var stamps = new HashMap<MachineRef, Stamp>();
        for (var ref : List.of(route.source(), route.transporter(), route.target())) {
            stamps.put(ref, new Stamp(workshop.revision(ref), workshop.loadEpoch(ref)));
        }
        return Map.copyOf(stamps);
    }

    /** 同号操作先经工坊查原回执，现场授权与三端修订只约束尚未执行的操作。 */
    CompletionStage<Transfer> confirm(Preview expected, FoliaOnlinePlayerRef actor) {
        if (closed || !session.equals(expected.session())) {
            return failedStage(new RejectedExecutionException("补料页面已停用，须按原号核实结果。"));
        }
        var entry = expected.entry();
        var route = expected.route();
        var action = expected.action();
        var stamps = expected.stamps();
        var sample = route.sample();
        if (expected.problem() != null || !entry.ownerId().equals(actor.uuid())
                || expected.amount() != (action == Action.TRY_ONE ? 1 : 0)) {
            return completedFuture(new Transfer(expected.opId(), 0, Transfer.Status.REJECTED));
        }
        var request = WorkshopRequest.of(expected.opId(), "logistics.supply", action.name(),
                route.source().instanceId().toString(), route.transporter().instanceId().toString(),
                route.target().instanceId().toString(), String.valueOf(expected.permit()),
                Integer.toString(sample.format()), sample.encoded(), Integer.toString(sample.maxStackSize()),
                route.recipe().asString(), Integer.toString(route.fillTo()), Integer.toString(route.reserve()),
                Integer.toString(expected.reserve()), Long.toString(stamps.get(route.source()).revision()),
                Long.toString(stamps.get(route.transporter()).revision()),
                Long.toString(stamps.get(route.target()).revision()), Integer.toString(expected.sourceCount()),
                Integer.toString(expected.targetCount()), Integer.toString(expected.amount()));
        return workshop.submit(entry, actor, request, edit -> {
            var routes = new NetworkRoutes(workshop, entry);
            if (authorization(routes, entry, route, action, expected.permit()) != null) {
                return completedFuture(0);
            }
            var controller = route.transporter();
            if (action == Action.REVOKE || action == Action.PAUSE) {
                if (!edit.require(entry, workshop.revision(entry), true)
                        || workshop.loadEpoch(entry) != stamps.get(entry).epoch()
                        || !edit.require(controller, workshop.revision(controller), false)) {
                    return completedFuture(0);
                }
                var next = action == Action.REVOKE ? SupplySetting.EMPTY
                        : SupplySetting.of(new SupplyPermit(expected.permit(), route, false));
                edit.write(controller, SupplySetting.KEY, next);
                return completedFuture(1);
            }
            if (!DeliveryRound.bind(workshop, edit, stamps, true)) {
                return completedFuture(0);
            }
            if (action == Action.TRY_ONE) {
                return move(edit, route, 1);
            }
            var accepted = new AtomicBoolean();
            return execution.runAtBlock(route.target().position(), block -> {
                // 即使本次只授权，也要对原出口报价登记截止点，不能在工艺切换的缝隙里确权。
                var status = inspect(route, 0, false, edit);
                accepted.set(status.problem() == null && status.reserve() == expected.reserve()
                        && status.sourceCount() == expected.sourceCount() && status.targetCount() == expected.targetCount());
            }).thenApply(ignored -> {
                if (closed || !accepted.get()) {
                    return 0;
                }
                var permit = new SupplyPermit(expected.opId(), route, true);
                edit.write(controller, SupplySetting.KEY, SupplySetting.of(permit));
                return 1;
            });
        });
    }

    /** 仅允许在已定品的原仓设置全仓留量。留量可以高于本刻实存，不能高于满仓容量。 */
    ReservePreview previewReserve(MachineRef silo, int amount) {
        var stamp = new Stamp(workshop.revision(silo), workshop.loadEpoch(silo));
        int current = 0;
        String problem = null;
        if (closed || !SILO.equals(silo.type()) || !silo.equals(workshop.find(silo.instanceId()))) {
            problem = "revoked";
        } else if (workshop.pending(silo)) {
            problem = "unsettled";
        } else if (stamp.epoch() < 0) {
            problem = "unloaded";
        } else {
            var stock = workshop.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
            current = workshop.read(silo, Reserve.KEY, Reserve.class, Reserve.EMPTY).amount();
            if (stock.sample() == null || amount < 0 || amount > stock.limit()) {
                problem = "mismatch";
            } else if (stamp.revision() != workshop.revision(silo) || stamp.epoch() != workshop.loadEpoch(silo)) {
                problem = "recheck";
            }
        }
        return new ReservePreview(UUID.randomUUID(), silo, stamp, current, amount, problem, session);
    }

    /** 留量只改一次仓记录。同主后笔按该仓最新记录重新计算可取数。 */
    CompletionStage<Transfer> confirmReserve(ReservePreview expected, FoliaOnlinePlayerRef actor) {
        if (closed || !session.equals(expected.session())) {
            return failedStage(new RejectedExecutionException("留量页面已停用，须按原号核实结果。"));
        }
        var silo = expected.silo();
        if (expected.problem() != null || !SILO.equals(silo.type()) || !actor.uuid().equals(silo.ownerId())) {
            return completedFuture(new Transfer(expected.opId(), 0, Transfer.Status.REJECTED));
        }
        var request = WorkshopRequest.of(expected.opId(), "logistics.reserve",
                Long.toString(expected.stamp().revision()), Integer.toString(expected.current()),
                Integer.toString(expected.amount()));
        return workshop.submit(silo, actor, request, edit -> {
            if (closed || workshop.pending(silo)
                    || !DeliveryRound.bind(workshop, edit, Map.of(silo, expected.stamp()), true)) {
                return completedFuture(0);
            }
            var stock = edit.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY);
            var current = edit.read(silo, Reserve.KEY, Reserve.class, Reserve.EMPTY);
            if (stock.sample() == null || expected.amount() < 0 || expected.amount() > stock.limit()
                    || current.amount() != expected.current()) {
                return completedFuture(0);
            }
            edit.write(silo, Reserve.KEY, new Reserve(1, expected.amount()));
            return completedFuture(1);
        });
    }

    /**
     * 只在实际变更后调度。先在受料区域筛掉没有缺口的线路，进同主队列后仍按原许可和最新实存重算。
     * 机主无需在线，任何一端卸载、改向或换代都不能借用新许可。
     */
    CompletionStage<Void> deliver(MachineRef transporter) {
        var routes = new NetworkRoutes(workshop, transporter);
        var lines = routes.supplies(transporter);
        if (closed || !workshop.ready() || lines.size() != 1) {
            return completedFuture(null);
        }
        var permit = lines.getFirst();
        var route = permit.route();
        var stamps = stamps(workshop, route);
        if (!permit.enabled() || !routes.unique(permit) || offline(route) != null) {
            return completedFuture(null);
        }
        var ready = new AtomicBoolean();
        return execution.runAtBlock(route.target().position(), block ->
                ready.set(!closed && inspect(route, 0, true, null).problem() == null)).thenCompose(ignored -> {
            if (closed || !ready.get()) {
                return completedFuture(null);
            }
            var sample = route.sample();
            var request = WorkshopRequest.of(UUID.randomUUID(), "logistics.supply_auto",
                    route.source().instanceId().toString(), transporter.instanceId().toString(),
                    route.target().instanceId().toString(), permit.id().toString(),
                    Integer.toString(sample.format()), sample.encoded(), Integer.toString(sample.maxStackSize()),
                    route.recipe().asString(), Integer.toString(route.fillTo()), Integer.toString(route.reserve()));
            return workshop.submit(route.source(), request, edit -> {
                var current = new NetworkRoutes(workshop, transporter);
                if (closed || !current.unique(permit) || offline(route) != null
                        || !DeliveryRound.bind(workshop, edit, stamps, false)) {
                    return completedFuture(0);
                }
                return move(edit, route, route.sample().maxStackSize());
            }).thenAccept(receipt -> {
                if (receipt.status() != Transfer.Status.COMMITTED || receipt.amount() <= 0 || closed) {
                    return;
                }
                var delivered = new Receipt(permit.id(), receipt.amount(), System.currentTimeMillis() + 2000);
                var visible = receipts.compute(transporter, (key, prior) ->
                        current(key, delivered) ? delivered : prior);
                if (visible == delivered && !closed) {
                    notifyDelivery.accept(transporter);
                }
            });
        });
    }

    /**
     * 受料区域只写当前草稿，完成后才扣同笔来源，不能并发写同一个编辑器。
     * 拒绝、失效和扣取失败一律返回零，由公共事务放弃整份草稿。
     */
    private CompletionStage<Integer> move(IWorkshopEdit edit, SupplyRoute route, int limit) {
        var source = source(route.source(), route.reserve(), edit);
        var sample = source.sample();
        int available = Math.min(limit, source.count() - source.reserve());
        if (sample == null || available <= 0) {
            return completedFuture(0);
        }
        var received = new AtomicInteger();
        return execution.runAtBlock(route.target().position(), block -> {
            if (!closed && source.matches(route)) {
                received.set(input.receive(edit, route.target(), sample, route.recipe(), route.fillTo(), available));
            }
        }).thenApply(ignored -> {
            int amount = received.get();
            if (closed || amount <= 0) {
                return 0;
            }
            if (source.stock() != null) {
                edit.write(route.source(), SiloStock.KEY, source.stock().withdrawn(amount));
                return amount;
            }
            return source.offer() != null && edit.take(source.offer(), amount) ? amount : 0;
        });
    }

    /**
     * 只有本次启用且对应许可未撤销，才能显示上次实送数。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Receipt(UUID permit, int amount, long until) {
    }

    /** 只有提交后短时显示收据，页面重绘和重新打开均不延长显示。 */
    long receiptUntil(SupplyPermit permit) {
        var receipt = receipts.get(permit.route().transporter());
        return receipt != null && receipt.permit().equals(permit.id()) ? receipt.until() : 0;
    }

    /**
     * 每个转运器窗口只保留一个消隐任务。任务在玩家实体域创建和到期，关窗可从其他域撤销。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private static final class ReceiptView {
        private final StageScope timers = new StageScope();
        private final Runnable refresh;
        private @Nullable CompletableFuture<Void> timer;
        private long until;

        private ReceiptView(Runnable refresh) {
            this.refresh = refresh;
        }
    }

    /** 同页机器订阅与收据计时共用退订句柄，旧页退出时不得撤掉新页。 */
    AutoCloseable watchReceipt(FoliaOnlinePlayerRef player, AutoCloseable machines, Runnable refresh) {
        var view = new ReceiptView(refresh);
        var previous = views.put(player, view);
        if (previous != null) {
            previous.timers.close();
        }
        if (closed) {
            views.remove(player, view);
            view.timers.close();
        }
        return () -> {
            views.remove(player, view);
            view.timers.close();
            machines.close();
        };
    }

    /** 仅显示收据的窗口预约一次重绘。提前到达的实体刻允许按剩余时间补约。 */
    void expireReceipt(FoliaOnlinePlayerRef player, long until) {
        var view = views.get(player);
        if (closed || view == null) {
            return;
        }
        if (view.timer != null && !view.timer.isDone()) {
            if (view.until == until) {
                return;
            }
            view.timer.cancel(false);
        }
        view.until = until;
        long ticks = Math.max(1, Math.ceilDiv(until - System.currentTimeMillis(), 50L));
        view.timer = view.timers.track(execution.runForPlayerLater(player, ticks, ignored -> {
            if (!closed && views.get(player) == view && view.until == until) {
                view.refresh.run();
            }
        }));
    }

    /** 暂停仍保留最近的回执，重新授权后不沿用旧数。 */
    void forgetRevoked(MachineRef transporter) {
        receipts.computeIfPresent(transporter, (ref, receipt) -> current(ref, receipt) ? receipt : null);
    }

    /** 机器变更通知可乱序到达，必须在更新同一条回执的临界段内核对原实例此刻的许可。 */
    private boolean current(MachineRef transporter, Receipt receipt) {
        if (closed || !transporter.equals(workshop.find(transporter.instanceId()))) {
            return false;
        }
        try {
            var saved = workshop.read(transporter, SupplySetting.KEY, SupplySetting.class, SupplySetting.EMPTY);
            return saved.version() == 2 && saved.line() != null && saved.line().id().equals(receipt.permit());
        } catch (IllegalStateException removed) {
            if (workshop.revision(transporter) < 0) {
                return false;
            }
            throw removed;
        }
    }

    /** 旧轮次不再接受页面操作或反馈。 */
    void close() {
        closed = true;
        views.values().forEach(view -> view.timers.close());
        views.clear();
        receipts.clear();
    }
}
