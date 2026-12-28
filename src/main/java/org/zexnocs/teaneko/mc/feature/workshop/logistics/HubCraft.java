package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubPatterns.Pattern;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubStock.Row;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Membership;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.SiloAccess.Access;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser.RECIPE_PERMISSION;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.HUB;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsRecords.PATTERNS;

/**
 * 现场中枢的样板与一次手动制作。实体域确认做法和品样，同主队列只对已选实仓提交一笔内账。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
@Service
final class HubCraft {
    private final IWorkshop workshop;
    private final SiloAccess storage;
    private final HubRecipes recipes;
    private final FoliaExecutionService execution;

    HubCraft(IWorkshop workshop, SiloAccess storage, HubRecipes recipes, FoliaExecutionService execution) {
        this.workshop = workshop;
        this.storage = storage;
        this.recipes = recipes;
        this.execution = execution;
    }

    /**
     * 一帧的已登记做法与公开选择。失效登记只可撤销。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record View(MachineRef hub, long revision, long epoch, HubPatterns book, List<Pattern> choices,
                Set<UUID> invalid, HubStock stock) {
        View {
            choices = List.copyOf(choices);
            invalid = Set.copyOf(invalid);
        }

        /**
         * 在玩家实体域查本帧已授权中枢的直接来源。缺口由预览按所选仓计算，查阅不报价或占料。
         *
         * @param patternId 原做法的登记号
         * @param missing 原格选定的具体缺料品样
         * @return 按登记顺序可产出该品样的其他有效登记号
         */
        List<UUID> sourcesFor(UUID patternId, StackSample missing) {
            var pattern = book.entries().get(patternId);
            if (pattern == null || invalid.contains(patternId)
                    || pattern.inputs().stream().noneMatch(missing::similar)) {
                return List.of();
            }
            return book.entries().entrySet().stream()
                    .filter(entry -> !entry.getKey().equals(patternId) && !invalid.contains(entry.getKey()))
                    .filter(entry -> missing.similar(entry.getValue().output()))
                    .map(entry -> entry.getKey())
                    .toList();
        }
    }

    /**
     * 同仓各格合并后的实际用量。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Debit(Row source, int amount) {
    }

    /**
     * 预览固定的原号、做法和仓位前像。没有预占、补料或换仓权。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Plan(UUID opId, MachineRef hub, long revision, long epoch, UUID patternId, Pattern pattern,
                List<Debit> debits, Row target) {
        Plan {
            debits = List.copyOf(debits);
        }
    }

    /**
     * 本次预览无法生成确认动作的原因。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    enum Problem {
        CHANGED, INVALID_PATTERN, MISSING_INPUT, WRONG_TARGET, NO_ROOM
    }

    /**
     * 仅成功时携带可确认的计划。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Quote(@Nullable Problem problem, @Nullable Plan plan) {
        Quote {
            if ((problem == null) == (plan == null)) {
                throw new IllegalArgumentException("中枢报价必须给出计划或失败原因之一。");
            }
        }
    }

    /**
     * 已核验浏览权的玩家实体域读取。跨修订时不给可提交的登记或库存，等下一帧重绘。
     *
     * @param hub 中枢实物
     * @param routes 本帧联网目录
     * @return 同一中枢修订下的样板与可选实仓
     */
    View view(MachineRef hub, NetworkRoutes routes) {
        long revision = workshop.revision(hub);
        long epoch = workshop.loadEpoch(hub);
        if (revision >= 0 && epoch >= 0 && HUB.equals(hub.type()) && !workshop.pending(hub)
                && hub.equals(workshop.find(hub.instanceId()))) {
            var book = workshop.read(hub, PATTERNS, HubPatterns.class, HubPatterns.EMPTY);
            var stock = HubStock.capture(hub, routes, workshop, storage);
            var invalid = new HashSet<UUID>();
            book.entries().forEach((id, pattern) -> {
                if (!recipes.permits(pattern, pattern.inputs())) {
                    invalid.add(id);
                }
            });
            var choices = recipes.choices();
            if (revision == workshop.revision(hub) && epoch == workshop.loadEpoch(hub)) {
                return new View(hub, revision, epoch, book, choices, invalid, stock);
            }
        }
        return new View(hub, -1, -1, HubPatterns.EMPTY, List.of(), Set.of(), new HubStock(List.of(), List.of(), 0));
    }

    /**
     * 玩家实体域按手选结果仓报价，不占库存。重复点击同一份预览必须保留返回的操作号。
     *
     * @param view 本帧已授权的视图
     * @param patternId 所选登记号
     * @param target 结果仓及原票
     * @return 失败原因或一次确认计划
     */
    Quote preview(View view, UUID patternId, Access target) {
        var pattern = view.book().entries().get(patternId);
        if (view.revision() < 0 || view.revision() != workshop.revision(view.hub())
                || view.epoch() < 0 || view.epoch() != workshop.loadEpoch(view.hub()) || pattern == null) {
            return new Quote(Problem.CHANGED, null);
        }
        if (view.invalid().contains(patternId)) {
            return new Quote(Problem.INVALID_PATTERN, null);
        }
        var rows = view.stock().available();
        var selected = rows.stream().filter(row -> row.access().equals(target)).findFirst().orElse(null);
        if (selected == null) {
            return new Quote(Problem.CHANGED, null);
        }
        var quote = allocate(UUID.randomUUID(), view.hub(), view.revision(), view.epoch(),
                patternId, pattern, rows, selected);
        // 点选时上一帧可能仍在等待刷新。只核对即将展示的实仓，不能从新库存重新选料。
        var plan = quote.plan();
        if (plan != null && (!current(selected)
                || plan.debits().stream().anyMatch(debit -> !current(debit.source())))) {
            return new Quote(Problem.CHANGED, null);
        }
        return quote;
    }

    private boolean current(Row row) {
        var silo = row.access().silo();
        return storage.allowed(row.access()) && workshop.revision(silo) == row.revision()
                && row.epoch() >= 0 && workshop.loadEpoch(silo) == row.epoch();
    }

    /**
     * 玩家实体域逐格择料。预览可从整网选择，确认只给原来源，逐格交回真实仓样再核当前做法。
     */
    private Quote allocate(UUID opId, MachineRef hub, long revision, long epoch, UUID patternId,
                           Pattern pattern, List<Row> rows, Row target) {
        var destination = target.stock();
        int room = destination.room(pattern.output(), false);
        if (room < pattern.amount()) {
            boolean mismatch = room == 0 && destination.sample() != null
                    && !destination.sample().similar(pattern.output());
            return new Quote(mismatch ? Problem.WRONG_TARGET : Problem.NO_ROOM, null);
        }
        var used = new LinkedHashMap<Row, Integer>();
        var actual = new ArrayList<StackSample>();
        for (var input : pattern.inputs()) {
            Row source = null;
            for (var row : rows) {
                var stock = row.stock();
                if (!row.access().silo().equals(target.access().silo()) && stock.sample() != null
                        && stock.amount() > used.getOrDefault(row, 0) && input.similar(stock.sample())) {
                    source = row;
                    break;
                }
            }
            if (source == null) {
                return new Quote(Problem.MISSING_INPUT, null);
            }
            used.merge(source, 1, Integer::sum);
            actual.add(Objects.requireNonNull(source.stock().sample()));
        }
        if (!recipes.permits(pattern, actual)) {
            return new Quote(Problem.INVALID_PATTERN, null);
        }
        var debits = used.entrySet().stream().map(entry -> new Debit(entry.getKey(), entry.getValue())).toList();
        return new Quote(null, new Plan(opId, hub, revision, epoch, patternId, pattern, debits, target));
    }

    /**
     * 登记号即首次请求号。同一做法只按所选各格的实际组件去重，不要求仓内已有原料。
     *
     * @param hub 中枢实物
     * @param actor 原玩家连接
     * @param opId 本次登记号
     * @param revision 确认时的中枢修订
     * @param epoch 确认时的中枢加载代次
     * @param pattern 选定的完整做法
     * @return 原号回执，仅新增一份登记时成交
     */
    CompletionStage<Transfer> register(MachineRef hub, FoliaOnlinePlayerRef actor, UUID opId,
                                       long revision, long epoch, Pattern pattern) {
        var request = new WorkshopRequest(opId, "hub.register", patternIntent(revision, pattern));
        return workshop.submit(hub, actor, request, edit -> {
            if (!bindHub(edit, hub, revision, epoch)) {
                return completedFuture(0);
            }
            var book = edit.read(hub, PATTERNS, HubPatterns.class, HubPatterns.EMPTY);
            return execution.supplyForPlayer(actor, viewer -> {
                if (!workshop.authorized(viewer, hub) || !viewer.hasPermission(RECIPE_PERMISSION)
                        || !recipes.permits(pattern, pattern.inputs())) {
                    return false;
                }
                return book.entries().values().stream().noneMatch(previous ->
                        previous.recipeId().equals(pattern.recipeId()) && previous.version() == pattern.version()
                                && recipes.permits(previous, pattern.inputs()));
            }).thenApply(allowed -> {
                if (!allowed || book.entries().containsKey(opId)) {
                    return 0;
                }
                var entries = new LinkedHashMap<>(book.entries());
                entries.put(opId, pattern);
                edit.write(hub, PATTERNS, new HubPatterns(entries));
                return 1;
            });
        });
    }

    /**
     * 撤销只按原修订和登记号定位，不尝试还原已经无法使用的物品。
     *
     * @param hub 中枢实物
     * @param actor 原玩家连接
     * @param opId 本次撤销号
     * @param revision 确认时的中枢修订
     * @param epoch 确认时的中枢加载代次
     * @param patternId 原登记号
     * @return 原号回执，仅实际移除时成交
     */
    CompletionStage<Transfer> revoke(MachineRef hub, FoliaOnlinePlayerRef actor, UUID opId,
                                     long revision, long epoch, UUID patternId) {
        var request = WorkshopRequest.of(opId, "hub.revoke", Long.toString(revision), patternId.toString());
        return workshop.submit(hub, actor, request, edit -> {
            if (!bindHub(edit, hub, revision, epoch)) {
                return completedFuture(0);
            }
            var book = edit.read(hub, PATTERNS, HubPatterns.class, HubPatterns.EMPTY);
            if (!book.entries().containsKey(patternId)) {
                return completedFuture(0);
            }
            return execution.supplyForPlayer(actor, viewer ->
                    workshop.authorized(viewer, hub) && viewer.hasPermission(RECIPE_PERMISSION)).thenApply(allowed -> {
                if (!allowed) {
                    return 0;
                }
                var entries = new LinkedHashMap<>(book.entries());
                entries.remove(patternId);
                edit.write(hub, PATTERNS, new HubPatterns(entries));
                return 1;
            });
        });
    }

    /**
     * 先按原意图提交，确保已成交原号只查回执。仅首次受理才重验登记、逐仓前像、授权与实物。
     *
     * @param actor 原玩家连接
     * @param plan 玩家确认的冻结计划
     * @return 仅成交时计入指定仓的产物件数，不产生二次发货权
     */
    CompletionStage<Transfer> craft(FoliaOnlinePlayerRef actor, Plan plan) {
        var hub = plan.hub();
        var pattern = plan.pattern();
        var target = plan.target();
        var args = patternIntent(plan.revision(), pattern);
        args.add(plan.patternId().toString());
        args.add(Integer.toString(plan.debits().size()));
        for (var debit : plan.debits()) {
            appendSilo(args, debit.source(), debit.amount());
        }
        appendSilo(args, target, pattern.amount());
        var request = new WorkshopRequest(plan.opId(), "hub.craft", args);
        return workshop.submit(hub, actor, request, edit -> {
            if (!bindHub(edit, hub, plan.revision(), plan.epoch())) {
                return completedFuture(0);
            }
            var book = edit.read(hub, PATTERNS, HubPatterns.class, HubPatterns.EMPTY);
            if (!pattern.equals(book.entries().get(plan.patternId())) || !bind(edit, hub, target)) {
                return completedFuture(0);
            }
            var sources = plan.debits().stream().map(Debit::source).toList();
            for (var source : sources) {
                if (!bind(edit, hub, source)) {
                    return completedFuture(0);
                }
            }
            return execution.supplyForPlayer(actor, viewer -> {
                if (!workshop.authorized(viewer, hub) || !viewer.hasPermission(RECIPE_PERMISSION)
                        || !recipes.permits(pattern, pattern.inputs())) {
                    return false;
                }
                var checked = allocate(plan.opId(), hub, plan.revision(), plan.epoch(), plan.patternId(),
                        pattern, sources, target);
                return plan.equals(checked.plan());
            }).thenApply(allowed -> {
                if (!allowed) {
                    return 0;
                }
                for (var debit : plan.debits()) {
                    var row = debit.source();
                    edit.write(row.access().silo(), SiloStock.KEY, row.stock().withdrawn(debit.amount()));
                }
                var stock = target.stock();
                var incoming = stock.sample() == null ? pattern.output() : stock.sample();
                edit.write(target.access().silo(), SiloStock.KEY, stock.received(incoming, pattern.amount(), null));
                return pattern.amount();
            });
        });
    }

    /** 先绑定队内加载代次再对照预览，封存后仍由工坊在原连接复核图鉴权限。 */
    private boolean bindHub(IWorkshopEdit edit, MachineRef hub, long revision, long epoch) {
        edit.requirePermission(RECIPE_PERMISSION);
        return HUB.equals(hub.type()) && epoch >= 0 && edit.require(hub, revision, true)
                && workshop.loadEpoch(hub) == epoch;
    }

    /** 只绑定预览涉及的实仓。原票、库存前像和加载代次缺一不可，无关仓的上下线不影响确认。 */
    private boolean bind(IWorkshopEdit edit, MachineRef hub, Row row) {
        var access = row.access();
        var silo = access.silo();
        return hub.equals(access.entry()) && row.epoch() >= 0 && edit.require(silo, row.revision(), true)
                && workshop.loadEpoch(silo) == row.epoch() && storage.allowed(access)
                && access.membership().equals(edit.read(silo, NetworkRoutes.KEY, Membership.class, Membership.NONE))
                && row.stock().equals(edit.read(silo, SiloStock.KEY, SiloStock.class, SiloStock.EMPTY));
    }

    /** 请求身份固定原始样板及格序。原编码只用于同号冲突校验，不用于判断物品能否合堆。 */
    private static List<String> patternIntent(long revision, Pattern pattern) {
        var args = new ArrayList<String>();
        args.add(Long.toString(revision));
        args.add(pattern.recipeId());
        args.add(Integer.toString(pattern.version()));
        args.add(Integer.toString(pattern.inputs().size()));
        for (var input : pattern.inputs()) {
            appendSample(args, input);
        }
        appendSample(args, pattern.output());
        args.add(Integer.toString(pattern.amount()));
        return args;
    }

    /** 按扣料顺序追加各仓，结果仓最后写入。 */
    private static void appendSilo(List<String> args, Row row, int amount) {
        var access = row.access();
        args.add(access.entry().instanceId().toString());
        args.add(access.silo().instanceId().toString());
        args.add(Objects.toString(access.membership().hub(), ""));
        args.add(Objects.toString(access.membership().ticket(), ""));
        args.add(Long.toString(row.revision()));
        args.add(Integer.toString(amount));
        args.add(Integer.toString(row.stock().amount()));
        appendSample(args, row.stock().sample());
    }

    private static void appendSample(List<String> args, @Nullable StackSample sample) {
        args.add(sample == null ? "" : Integer.toString(sample.format()));
        args.add(sample == null ? "" : sample.encoded());
        args.add(sample == null ? "" : Integer.toString(sample.maxStackSize()));
    }
}
