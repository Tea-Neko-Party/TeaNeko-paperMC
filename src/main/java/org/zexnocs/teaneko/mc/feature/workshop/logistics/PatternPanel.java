package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubCraft.Problem;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubCraft.Quote;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubCraft.View;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubPatterns.Pattern;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubStock.Row;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Supplier;

import static net.kyori.adventure.text.format.NamedTextColor.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsDisplay.H;

/**
 * 机主在中枢登记做法、核对单步合成。缺料时可查上一步，返回原样板要重新选仓和报价。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class PatternPanel {
    private static final String KEY = H + "pattern.";
    private static final int[] INPUTS = {19, 21, 18, 20, 22, 23, 24, 27, 28};
    private static final Consumer<LogisticsPage> HOME = p -> new PatternPanel(p).home(0);
    private final LogisticsPage page;

    PatternPanel(LogisticsPage page) {
        this.page = page;
    }

    /** 本轮目录按做法标识排列，同一做法的全部可替代格归为一组。旧失效登记只按编号管理。 */
    void home(int index) {
        var view = page.patterns();
        if (view == null) {
            return;
        }
        var first = view.book().entries().keySet().stream().filter(id -> !view.invalid().contains(id))
                .findFirst().orElse(null);
        if (first != null) {
            draw(view, new Selection(first, null, null), null);
        } else if (!view.choices().isEmpty()) {
            var pattern = view.choices().stream().min(Comparator.comparing(Pattern::recipeId)).orElseThrow();
            draw(view, new Selection(null, pattern, null), null);
        } else {
            retired(view, index);
        }
    }

    /** 选做法时只复用同版本、同品样的已登记号。不得把失效登记的原料或产物交给绘制路径。 */
    private static Selection select(View view, Pattern choice) {
        for (var entry : view.book().entries().entrySet()) {
            if (!view.invalid().contains(entry.getKey()) && sameChoice(entry.getValue(), choice)) {
                return new Selection(entry.getKey(), null, null);
            }
        }
        return new Selection(null, choice, null);
    }

    /** 只有存在已撤回或不可解码的原登记时才提供此清单。 */
    private void retired(View view, int index) {
        if (view.choices().isEmpty()) {
            page.backHome();
        } else {
            page.back(HOME);
        }
        var ids = view.book().entries().keySet().stream().filter(view.invalid()::contains).toList();
        if (ids.isEmpty()) {
            page.overview(page.tr(KEY + "empty"));
            return;
        }
        page.list(ids, index, 27, next -> p -> {
            var current = p.patterns();
            if (current != null) {
                new PatternPanel(p).retired(current, next);
            }
        }, id -> {
            var item = page.icon("disabled", Material.BARRIER, page.tr(KEY + "invalid").color(RED),
                    page.tr(KEY + "number", "id", id));
            return page.act(item, click -> page.show(click,
                    p -> new PatternPanel(p).detail(new Selection(id, null, null), null)));
        });
    }

    /** 上方两格切换做法，另外两格按公开目录循环切换具体品样。换料必定撤下旧仓报价。 */
    private void choices(View view, Pattern selected) {
        var groups = new TreeMap<String, List<Pattern>>();
        for (var choice : view.choices()) {
            groups.computeIfAbsent(choice.recipeId(), ignored -> new ArrayList<>()).add(choice);
        }
        var recipes = List.copyOf(groups.keySet());
        int first = Math.max(0, recipes.indexOf(selected.recipeId())) / 2 * 2;
        for (int i = first; i < Math.min(first + 2, recipes.size()); i++) {
            var group = groups.get(recipes.get(i));
            boolean active = selected.recipeId().equals(recipes.get(i));
            var choice = active ? selected : group.getFirst();
            var item = choice.output().item(1);
            var title = page.name(choice.output()).color(active ? GREEN : GOLD);
            var next = select(view, choice);
            page.link((i - first) * 2, page.button(item, title, List.of(page.tr(KEY + "inspect"))),
                    p -> new PatternPanel(p).detail(next, null));
        }
        if (recipes.size() > 2) {
            var next = select(view, groups.get(recipes.get(first + 2 < recipes.size() ? first + 2 : 0)).getFirst());
            page.link(3, page.icon("flow", Material.ARROW, page.tr(LogisticsDisplay.L + "next")),
                    p -> new PatternPanel(p).detail(next, null));
        }
        if (!view.invalid().isEmpty()) {
            page.link(4, page.icon("disabled", Material.BARRIER, page.tr(KEY + "invalid")),
                    p -> {
                        var current = p.patterns();
                        if (current != null) {
                            new PatternPanel(p).retired(current, 0);
                        }
                    });
        }
        var variants = groups.get(selected.recipeId());
        if (variants == null || variants.size() < 2) {
            return;
        }
        int current = 0;
        while (current < variants.size() && !sameChoice(variants.get(current), selected)) {
            current++;
        }
        for (int step : List.of(-1, 1)) {
            int offset = variants.size() == 2 ? (step < 0 ? 0 : 1) : Math.floorMod(current + step, variants.size());
            var choice = variants.get(offset);
            var next = select(view, choice);
            page.link(7 + step, summary(choice, variants), p -> new PatternPanel(p).detail(next, null));
        }
    }

    /** 可替代格以该格原图区分，同一种产物的不同做法仍逐项列出全部需要的材料。 */
    private FoliaMenuButton summary(Pattern pattern, List<Pattern> choices) {
        var icon = pattern.output();
        variants:
        for (var other : choices) {
            if (pattern == other || !pattern.recipeId().equals(other.recipeId())) {
                continue;
            }
            for (int i = 0; i < pattern.inputs().size(); i++) {
                var input = pattern.inputs().get(i);
                if (!input.similar(other.inputs().get(i))) {
                    icon = input;
                    break variants;
                }
            }
        }
        var hints = new ArrayList<Component>();
        for (var input : pattern.inputs()) {
            hints.add(page.tr(KEY + "input", "product", page.name(input), "amount", 1));
        }
        hints.add(page.tr(KEY + "inspect").color(AQUA));
        return page.button(icon.item(1), page.tr(KEY + "output", "product", page.name(pattern.output()),
                "amount", pattern.amount()), hints);
    }

    /**
     * 登记和撤销只接受最初加载的中枢。卸载后即使修订未变，也必须重新确认。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Change(UUID opId, long revision, long epoch) {
        private Change(View view) {
            this(UUID.randomUUID(), view.revision(), view.epoch());
        }

        private boolean matches(View view) {
            return epoch >= 0 && view.epoch() == epoch && view.revision() == revision;
        }
    }

    /** 查看期间只复核最初选择。登记、撤销需要另一次左键确认，两者都不改实仓。 */
    private void change(Selection selection, Change change) {
        var view = page.patterns();
        if (view == null) {
            return;
        }
        var cancel = page.icon("button_cancel", Material.RED_DYE, page.tr(LogisticsDisplay.L + "cancel"));
        page.buttons.put(48, page.left(cancel, click -> page.show(click,
                p -> new PatternPanel(p).detail(selection, null))));
        if (!change.matches(view)) {
            page.overview(page.tr(KEY + "changed").color(RED));
            return;
        }
        var id = selection.id();
        var pattern = selection.choice();
        if (id != null) {
            var previous = view.book().entries().get(id);
            if (previous == null) {
                page.overview(page.tr(KEY + "changed").color(RED));
                return;
            }
            var number = page.tr(KEY + "number", "id", id);
            if (view.invalid().contains(id)) {
                page.overview(page.tr(KEY + "invalid").color(RED), number);
            } else {
                recipe(previous, null);
            }
            var success = page.tr(KEY + "removed");
            confirm("remove", change.opId(), () -> page.panel.craft.revoke(page.entry, page.window.player,
                    change.opId(), change.revision(), change.epoch(), id), ignored -> success, HOME,
                    number, page.tr(KEY + "revoke_hint"));
            return;
        }
        if (pattern == null || view.choices().stream().noneMatch(choice -> sameChoice(choice, pattern))) {
            page.overview(page.tr(KEY + "invalid").color(RED));
            return;
        }
        recipe(pattern, null);
        var success = page.tr(KEY + "registered");
        confirm("register", change.opId(), () -> page.panel.craft.register(page.entry, page.window.player,
                change.opId(), change.revision(), change.epoch(), pattern), ignored -> success,
                p -> new PatternPanel(p).detail(new Selection(change.opId(), null, null), null),
                page.tr(KEY + "lock"), page.tr(KEY + "free"));
    }

    /** 存档编码会随重新序列化变化，按实际合堆规则比较所选各格。 */
    private static boolean sameChoice(Pattern current, Pattern selected) {
        if (!current.recipeId().equals(selected.recipeId()) || current.version() != selected.version()
                || current.amount() != selected.amount() || current.inputs().size() != selected.inputs().size()
                || !current.output().similar(selected.output())) {
            return false;
        }
        for (int i = 0; i < current.inputs().size(); i++) {
            if (!current.inputs().get(i).similar(selected.inputs().get(i))) {
                return false;
            }
        }
        return true;
    }

    /**
     * 当前会话的样板定位。查上一步只记一次返回的登记号，不保留原仓、预览或可递归的回调链。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Selection(@Nullable UUID id, @Nullable Pattern choice, @Nullable UUID origin) {
    }

    /** 按整件的全部组件统计当前可用量，返回原样板时不复用查询前的库存。 */
    private static int available(HubStock stock, StackSample input) {
        int amount = 0;
        for (var row : stock.available()) {
            var source = row.stock();
            if (source.amount() > 0 && input.similar(source.sample())) {
                amount += source.amount();
            }
        }
        return amount;
    }

    /** 选错成品仓时，仓内已有的原料不能当成全网缺货。 */
    private static List<UUID> missingSources(View view, UUID original, StackSample missing) {
        var matches = view.sourcesFor(original, missing);
        if (matches.isEmpty()) {
            return List.of();
        }
        long needed = view.book().entries().get(original).inputs().stream().filter(missing::similar).count();
        return available(view.stock(), missing) < needed ? matches : List.of();
    }

    /** 点击或换页时原料可能已经补齐，撤销重登的同名做法也不能替换原登记。 */
    private static boolean sourceChanged(View view, Selection selection, Pattern pattern) {
        var origin = selection.origin();
        return origin != null && (view.invalid().contains(selection.id())
                || !missingSources(view, origin, pattern.output()).contains(selection.id()));
    }

    private void backToPattern(Selection original) {
        page.link(49, page.icon("button_back", Material.ARROW, page.tr(KEY + "return_pattern").color(AQUA)),
                p -> new PatternPanel(p).detail(original, null));
    }

    /** 多个来源按当前登记顺序供本人选择，重绘不替玩家改选剩下的做法。 */
    private void sources(Selection original, StackSample missing, int index) {
        var view = page.patterns();
        if (view == null) {
            return;
        }
        backToPattern(original);
        var matches = missingSources(view, original.id(), missing);
        if (matches.isEmpty()) {
            page.overview(page.tr(KEY + "changed").color(RED));
            return;
        }
        page.overview(page.tr(KEY + "sources", "product", page.name(missing)), page.tr(KEY + "source_step"));
        page.list(matches, index, 27, next -> p -> new PatternPanel(p).sources(original, missing, next), id -> {
            var item = summary(view.book().entries().get(id), view.choices());
            var source = new Selection(id, null, original.id());
            return page.act(item, click -> page.show(click, p -> new PatternPanel(p).detail(source, null)));
        });
    }

    /** 选择、查上一步和核对分别绑定原登记号。确认时只有取消和执行两个可点击位置。 */
    private void detail(Selection selection, @Nullable Preview preview) {
        var view = page.patterns();
        if (view != null) {
            draw(view, selection, preview);
        } else if (preview != null) {
            preview.expired = true;
        }
    }

    /** 普通样板与查上一步共用一行实仓。返回原样板只恢复登记号，不能复用先前的报价。 */
    private void draw(View view, Selection selection, @Nullable Preview preview) {
        var id = selection.id();
        var origin = selection.origin();
        if (origin == null) {
            page.backHome();
        } else {
            backToPattern(new Selection(origin, null, null));
        }
        var pattern = id == null ? selection.choice() : view.book().entries().get(id);
        if (pattern == null || sourceChanged(view, selection, pattern)
                || id == null && view.choices().stream().noneMatch(choice -> sameChoice(choice, pattern))) {
            page.overview(page.tr(KEY + "changed").color(RED));
            if (preview != null) {
                preview.expired = true;
            }
            return;
        }
        if (origin == null) {
            var button = id == null
                    ? page.icon("button_register", Material.WRITABLE_BOOK, page.tr(KEY + "register"),
                            page.tr(KEY + "lock"), page.tr(KEY + "free"))
                    : page.icon("button_forget", Material.SHEARS, page.tr(KEY + "revoke"),
                            page.tr(KEY + "number", "id", id), page.tr(KEY + "revoke_hint"));
            page.buttons.put(37, page.left(button, click -> {
                var change = new Change(view);
                return page.show(click, p -> new PatternPanel(p).change(selection, change));
            }));
            if (id != null && view.invalid().contains(id)) {
                page.overview(page.tr(KEY + "invalid").color(RED), page.tr(KEY + "number", "id", id));
                return;
            }
            choices(view, pattern);
        }
        targets(selection, view, preview);
        if (preview == null) {
            recipe(pattern, view.stock());
        } else {
            preview(selection, view, preview, false);
        }
    }

    /** 登记与撤销只显示配方。选仓前显示本帧实存，查阅本身不绑定仓或生成报价。 */
    private void recipe(Pattern pattern, @Nullable HubStock stock) {
        for (int i = 0; i < pattern.inputs().size(); i++) {
            var input = pattern.inputs().get(i);
            var icon = input.item(1);
            if (stock == null) {
                page.buttons.put(INPUTS[i], new FoliaMenuButton(icon));
            } else {
                int amount = available(stock, input);
                var line = page.tr(H + "stock.group_amount", "amount", amount);
                page.buttons.put(INPUTS[i], page.button(icon, icon.effectiveName().hoverEvent(null),
                        List.of(amount == 0 ? line.color(RED) : line)));
            }
        }
        page.buttons.put(25, page.button(pattern.output().item(pattern.amount()),
                page.tr(KEY + "output", "product", page.name(pattern.output()), "amount", pattern.amount()),
                List.of(page.tr(KEY + "once"))));
    }

    /** 保留离线仓的物理顺序，仓号只进提示。重新选择才会从本帧库存取得一份新报价。 */
    private void targets(Selection selection, View view, @Nullable Preview preview) {
        var stock = view.stock();
        for (int i = 0; i < stock.members().size(); i++) {
            var access = stock.members().get(i);
            var silo = access.silo();
            var row = stock.available().stream().filter(r -> r.access().equals(access)).findFirst().orElse(null);
            var number = page.tr(H + "stock.number", "number", i + 1);
            if (row == null) {
                page.buttons.put(9 + i, page.button(page.panel.items.create(LogisticsContent.SILO, 1), number,
                        List.of(page.device(silo), page.online(silo))));
                continue;
            }
            var hints = new ArrayList<>(page.stockLines(row.stock()));
            hints.add(page.location(silo, page.world));
            hints.add(page.tr(KEY + (selection.id() == null ? "hint" : "select")).color(AQUA));
            var sample = row.stock().sample();
            var item = sample == null || row.stock().amount() == 0 ? page.panel.items.create(LogisticsContent.SILO, 1)
                    : sample.item(row.stock().amount() > sample.maxStackSize() ? 1 : row.stock().amount());
            if (preview != null && row.equals(preview.target)) {
                item.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
                page.buttons.put(31, page.button(page.panel.items.create(LogisticsContent.SILO, 1), number,
                        List.of(page.device(silo))));
            }
            var button = page.button(item, number, hints);
            if (selection.id() == null) {
                page.buttons.put(9 + i, button);
            } else {
                page.buttons.put(9 + i, page.left(button, click -> {
                    var selected = new Preview(row, page.panel.craft.preview(view, selection.id(), access));
                    return page.show(click, p -> new PatternPanel(p).detail(selection, selected));
                }));
            }
        }
    }

    /**
     * 同一订阅的实体域状态。只保留选仓时的不可变报价，任一参与仓失效后即使重上线也须重选。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private static final class Preview {
        private final Row target;
        private final Quote quote;
        private boolean expired;

        private Preview(Row target, Quote quote) {
            this.target = target;
            this.quote = quote;
        }
    }

    /** 点击 43 后锁定原报价，重绘不重分料。取消仍可回到原报价，失效后需重新选仓。 */
    private void confirmation(Selection selection, Preview preview) {
        var view = page.patterns();
        if (view == null) {
            preview.expired = true;
            return;
        }
        var cancel = page.icon("button_cancel", Material.RED_DYE, page.tr(LogisticsDisplay.L + "cancel"));
        page.buttons.put(48, page.left(cancel, click -> page.show(click,
                p -> new PatternPanel(p).detail(selection, preview))));
        preview(selection, view, preview, true);
    }

    /** 仅复核中枢与实际参与的仓。完整仓行包含入网凭证、修订、加载代次与库存前像。 */
    private void preview(Selection selection, View view, Preview preview, boolean confirming) {
        var target = preview.target;
        var quote = preview.quote;
        var id = selection.id();
        var pattern = view.book().entries().get(id);
        if (pattern == null || view.invalid().contains(id) || quote.problem() == Problem.INVALID_PATTERN) {
            preview.expired = true;
            page.overview(page.tr(KEY + "invalid").color(RED));
            return;
        }
        var rows = view.stock().available();
        var plan = quote.plan();
        boolean planChanged = plan != null && (view.revision() != plan.revision() || view.epoch() != plan.epoch()
                || !target.equals(plan.target()) || plan.debits().stream().anyMatch(debit -> !rows.contains(debit.source())));
        if (preview.expired || quote.problem() == Problem.CHANGED || view.epoch() < 0
                || !rows.contains(target) || planChanged
                || sourceChanged(view, selection, pattern)) {
            preview.expired = true;
            page.overview(page.tr(KEY + "changed").color(RED));
            return;
        }
        if (plan == null) {
            blocked(selection, pattern, target, view, quote.problem());
            return;
        }
        var bill = new ArrayList<Component>();
        int index = 0;
        for (var debit : plan.debits()) {
            var row = debit.source();
            var sample = row.stock().sample();
            int before = row.stock().amount();
            bill.add(page.tr(KEY + "input", "product", page.name(sample), "amount", debit.amount()));
            bill.add(page.location(row.access().silo(), page.world));
            bill.add(page.tr(KEY + "source", "before", before, "after", before - debit.amount()));
            page.buttons.put(INPUTS[index++], page.button(sample.item(debit.amount()),
                    page.tr(KEY + "input", "product", page.name(sample), "amount", debit.amount()),
                    List.of(page.location(row.access().silo(), page.world), page.tr(KEY + "source",
                            "before", before, "after", before - debit.amount()))));
        }
        var product = page.name(pattern.output());
        var location = page.location(target.access().silo(), page.world);
        var stock = target.stock();
        var hints = new ArrayList<Component>();
        hints.add(location);
        hints.add(page.tr(KEY + "destination", "before", stock.amount(), "after", stock.amount() + pattern.amount(),
                "room", stock.room(pattern.output(), false) - pattern.amount()));
        if (stock.sample() == null) {
            hints.add(page.tr(KEY + "first").color(YELLOW));
        }
        page.buttons.put(25, page.button(pattern.output().item(pattern.amount()),
                page.tr(KEY + "output", "product", product, "amount", pattern.amount()), hints));
        bill.add(page.tr(KEY + "output", "product", product, "amount", pattern.amount()));
        bill.addAll(hints);
        if (!confirming) {
            var craft = page.icon("button_craft", Material.CRAFTING_TABLE,
                    page.tr(KEY + "confirm"), bill.toArray(Component[]::new));
            page.buttons.put(43, page.left(craft, click -> page.confirm(click, page.tr(KEY + "charge"),
                    p -> new PatternPanel(p).confirmation(selection, preview))));
            return;
        }
        var labels = page.panel.labels;
        var origin = selection.origin();
        Consumer<LogisticsPage> destination = origin == null ? HOME
                : p -> new PatternPanel(p).detail(new Selection(origin, null, null), null);
        confirm("confirm", plan.opId(), () -> page.panel.craft.craft(page.window.player, plan),
                moved -> labels.render(KEY + "crafted",
                        Map.of("product", product, "amount", moved, "location", location)), destination,
                bill.toArray(Component[]::new));
    }

    /** 无法成单时只显示分组内可用的件数与每项缺口，不把假设的分料当作已锁定的来源。 */
    private void blocked(Selection selection, Pattern pattern, Row target, View view, Problem problem) {
        var reason = switch (problem) {
            case CHANGED -> "changed";
            case INVALID_PATTERN -> "invalid";
            case MISSING_INPUT -> "shortage";
            case WRONG_TARGET -> "wrong";
            case NO_ROOM -> "full";
        };
        var groups = view.stock().groups();
        var remaining = new ArrayList<>(pattern.inputs());
        int slot = 0;
        boolean missing = false;
        while (!remaining.isEmpty()) {
            var input = remaining.getFirst();
            int size = remaining.size();
            remaining.removeIf(input::similar);
            int required = size - remaining.size();
            var group = groups.stream().filter(candidate -> candidate.sample().similar(input)).findFirst();
            var sources = group.stream().flatMap(candidate -> candidate.rows().stream())
                    .filter(row -> !row.equals(target) && row.stock().amount() > 0).toList();
            int available = sources.stream().mapToInt(row -> row.stock().amount()).sum();
            var hints = new ArrayList<Component>();
            hints.add(page.tr(H + "stock.group_amount", "amount", available));
            for (var source : sources) {
                hints.add(page.tr(H + "stock.group_source", "location", page.location(source.access().silo(), page.world),
                        "amount", source.stock().amount(), "room", source.stock().limit() - source.stock().amount()));
            }
            List<UUID> matches = List.of();
            if (available < required) {
                missing = true;
                hints.add(page.tr(KEY + "missing", "amount", required - available).color(RED));
                if (selection.origin() == null && group.map(HubStock.Group::amount).orElse(0) < required) {
                    matches = view.sourcesFor(selection.id(), input);
                }
                if (!matches.isEmpty()) {
                    hints.add(page.tr(KEY + "source_hint").color(AQUA));
                }
            }
            var item = page.button(input.item(1),
                    page.tr(KEY + "input", "product", page.name(input), "amount", required), hints);
            int position = INPUTS[slot++];
            if (matches.isEmpty()) {
                page.buttons.put(position, item);
            } else if (matches.size() == 1) {
                var source = new Selection(matches.getFirst(), null, selection.id());
                page.link(position, item, p -> new PatternPanel(p).detail(source, null));
            } else {
                page.link(position, item, p -> new PatternPanel(p).sources(selection, input, 0));
            }
        }
        if (!missing && problem == Problem.MISSING_INPUT) {
            reason = "changed";
        }
        var hints = new ArrayList<Component>();
        hints.add(page.location(target.access().silo(), page.world));
        hints.addAll(page.stockLines(target.stock()));
        if (target.stock().sample() == null) {
            hints.add(page.tr(LogisticsDisplay.S + "free_room", "amount", target.stock().room(pattern.output(), false)));
        }
        hints.add(page.tr(KEY + reason).color(RED));
        page.buttons.put(25, page.button(pattern.output().item(pattern.amount()),
                page.tr(KEY + "output", "product", page.name(pattern.output()), "amount", pattern.amount()), hints));
    }

    /** 同一确认只响应左键，实交数量交给原连接回执，展示图标从不转入背包。 */
    private void confirm(String key, UUID opId, Supplier<CompletionStage<Transfer>> submit,
                         IntFunction<Component> confirmed, Consumer<LogisticsPage> destination, Component... hints) {
        var button = page.icon("accept", Material.LIME_DYE, page.tr(KEY + key), hints);
        page.buttons.put(50, page.left(button, click ->
                page.patternResult(click, opId, submit.get(), confirmed, destination)));
    }
}
