package org.zexnocs.teaneko.mc.feature.workshop.planter;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.breeding.CropLabels.SeedLines;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Preview;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 从同一次生产快照绘制三档盆的数值与提示。只在玩家实体域创建图标，不保存图标或背包引用。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
record PlanterDisplay(PlanterCycle cycle, IFoliaItemRegistry items, FoliaMessages labels, State state, boolean textured) {
    private static final String PREFIX = "planter.teaneko.";
    static final List<String> GRADES = List.of("Ⅰ", "Ⅱ", "Ⅲ");

    String label(String key) {
        return labels.text(PREFIX + key);
    }

    String format(String key, Map<String, ?> args) {
        return labels.format(PREFIX + key, args);
    }

    String item(String id) {
        return labels.text("item.teaneko." + id + ".name");
    }

    /** 物品名交给客户端翻译，特殊收获物沿用育种物品名。 */
    private Component productLine(String key, ItemStack product, Map<String, ?> args) {
        var name = items.keyOf(product).<Component>map(id -> text(item(id.getKey())))
                .orElseGet(() -> Component.translatable(product.getType()));
        var values = new HashMap<String, Object>(args);
        values.put("product", "{product}");
        return text(format(key, values), WHITE).decoration(ITALIC, false)
                .replaceText(rule -> rule.matchLiteral("{product}").replacement(name));
    }

    /** 使用同一份按钮文字支持装包和未装包两种连接。 */
    FoliaMenuButton icon(String model, Material fallback, String title, String... hints) {
        var icon = WorkshopIcons.icon(model, fallback, textured);
        if (!icon.editMeta(meta -> {
            meta.itemName(text(title, GOLD));
            meta.lore(Arrays.stream(hints).map(hint -> text(hint, WHITE).decoration(ITALIC, false)).toList());
        })) {
            throw new IllegalStateException("无法创建栽培盆菜单图标：" + model);
        }
        return new FoliaMenuButton(icon);
    }

    String module(Module module) {
        return switch (module) {
            case FERTILIZER -> item("planter_fertilizer");
            case GLEANER -> item("planter_gleaner");
            case WEEDER -> item("planter_weeder");
            case COUNTER -> item("planter_counter");
            case JOINT -> item("planter_joint");
            case RESERVE -> item("planter_reserve");
            case NONE -> throw new IllegalStateException("栽培盆尚未安装插件。");
        };
    }

    String supply(Module purpose) {
        return switch (purpose) {
            case FERTILIZER -> item("nitrophosphate");
            case WEEDER -> item("herbicide");
            default -> throw new IllegalArgumentException("该插件没有主用料。");
        };
    }

    /**
     * 按插件槽的用料用途判断扣料顺序，主格即使暂时缺料也保留优先级。
     * @param index 插件槽号
     * @return 有同用途主备之分时的提示，单独用料或尚未绑定的备用格返回空值
     */
    @Nullable String supplyRole(int index) {
        var rack = state.rack();
        var kind = rack.purpose(index);
        if (kind == null || !rack.has(Module.RESERVE) || rack.reserveFor() != null && rack.reserveFor() != kind) {
            return null;
        }
        return label(rack.slots().get(index).module() == Module.RESERVE ? "supply.backup" : "supply.primary");
    }

    /** 直取与多选共用同一来源提示，只有单独用料沿用通用取回文案。 */
    String takeSupply(int index) {
        var role = supplyRole(index);
        return role != null ? role : label("supply.take");
    }

    /**
     * @param index 插件槽号
     * @param showRole 首次绑定预览时，不参与本次投料的格子只显示普通补料提示
     * @return 保留原物品与本格库存的只读按钮
     */
    FoliaMenuButton supplyStock(int index, boolean showRole) {
        var rack = state.rack();
        var slot = rack.slots().get(index);
        var kind = rack.purpose(index);
        if (kind == null) {
            boolean enabled = rack.has(Module.FERTILIZER) || rack.has(Module.WEEDER);
            return icon("ghost_supply", Material.HOPPER, label("reserve.empty"),
                    label(enabled ? "reserve.bind" : "supply.module"));
        }
        var material = supply(kind);
        String title = format("supply.stock", Map.of("material", material, "amount", slot.count(),
                "limit", slot.supply() == null ? 64 : slot.supply().maxStackSize()));
        var role = showRole ? supplyRole(index) : null;
        var line = role != null ? role : format("supply.add", Map.of("material", material));
        var choose = label("deposit.choose");
        var fallback = slot.module() == Module.RESERVE ? Material.HOPPER : Material.FLOWER_POT;
        return slot.supply() == null ? icon("ghost_supply", fallback, title, line, choose)
                : FoliaMenuButton.described(slot.supply().item(slot.count()), text(title, WHITE),
                        text(line, YELLOW), text(choose, WHITE));
    }

    /** 所有目标均拒收后才解释原因。主格放不下但备用格可收时仍应给玩家选择。 */
    String rejection(Action action, NamespacedKey key) {
        var rack = state.rack();
        if (action == Action.PUT_PLUGIN) {
            var plugin = Module.PLUGINS.get(key);
            if (plugin.grade() > rack.slots().size()) {
                return format("plugin.grade", Map.of("tier", GRADES.get(plugin.grade() - 1)));
            }
            if (rack.has(plugin)) {
                return label("plugin.duplicate");
            }
            return label(state.stopped() ? "plugin.occupied" : "plugin.stop");
        }
        if (PlanterContent.HERBICIDE.equals(key) || "teaneko:nitrophosphate".equals(key.asString())) {
            var kind = PlanterContent.HERBICIDE.equals(key) ? Module.WEEDER : Module.FERTILIZER;
            if (!rack.has(kind)) {
                return format("plugin.need", Map.of("plugin", module(kind)));
            }
            if (rack.reserveFor() != null && rack.reserveFor() != kind) {
                return format("reserve.only", Map.of("item", supply(rack.reserveFor())));
            }
            var slot = rack.slots().get(rack.index(kind));
            if (slot.supply() != null && slot.count() == slot.supply().maxStackSize()) {
                return label("supply.full");
            }
        }
        return label("deposit.invalid");
    }

    /** 原件保留名称与自带说明。拆件条件仅检查该件及其所绑定的备用格。 */
    FoliaMenuButton plugin(int index) {
        var rack = state.rack();
        var slot = rack.slots().get(index);
        var effect = switch (slot.module()) {
            case FERTILIZER -> format("plugin.fertilize", Map.of("fertilizer", supply(Module.FERTILIZER),
                    "amount", 1, "percent", 20));
            case GLEANER -> format("plugin.glean", Map.of("chance", 10));
            case WEEDER -> format("plugin.weed", Map.of("low", 1, "high", 3));
            case COUNTER -> mode();
            case JOINT -> label("joint.threshold");
            case RESERVE -> rack.reserveFor() != null
                    ? format("reserve.only", Map.of("item", supply(rack.reserveFor())))
                    : label(rack.has(Module.FERTILIZER) || rack.has(Module.WEEDER) ? "reserve.bind" : "supply.module");
            case NONE -> throw new IllegalStateException("栽培盆尚未安装插件。");
        };
        String hint;
        if (!state.stopped()) {
            hint = label("plugin.stop");
        } else if (state.status() == Status.COMPLETED && slot.module() == Module.COUNTER) {
            hint = label("mother.replant");
        } else if (state.canRemovePlugin(index)) {
            hint = format("plugin.retrieve", Map.of("plugin", module(slot.module())));
        } else if (slot.module() == Module.RESERVE || slot.supply() == null) {
            hint = label("reserve.clear");
        } else {
            hint = format("supply.clear", Map.of("material", supply(slot.module())));
        }
        var lines = new ArrayList<Component>();
        effect.lines().forEach(line -> lines.add(text(line, WHITE)));
        lines.add(text(hint, YELLOW));
        if (slot.module() == Module.COUNTER && state.canRemovePlugin(index)) {
            lines.add(text(label("plugin.reset"), YELLOW));
        } else if (slot.module() == Module.FERTILIZER && state.waitFertilizer() && state.canRemovePlugin(index)) {
            lines.add(text(label("supply.reset"), YELLOW));
        }
        return FoliaMenuButton.described(slot.plugin().item(1), lines.toArray(Component[]::new));
    }

    /** 完成时显示零余轮，未开始的旧盆和调整目标后按当前整批预告。 */
    String mode() {
        if (!state.batch()) {
            return label("batch.continuous");
        }
        return state.remaining() == 0 && state.status() != Status.COMPLETED
                ? format("batch.set", Map.of("target", state.target()))
                : format("batch.target", Map.of("target", state.target(), "remaining", state.remaining()));
    }

    /** 投种与续养复核共用当前条件，不读取预抽的本轮产量或草级。 */
    String opening() {
        var rack = state.rack();
        var plugins = rack.slots().stream().filter(slot -> slot.plugin() != null)
                .map(slot -> module(slot.module()))
                .reduce((first, second) -> format("plugin.combine", Map.of("first", first, "second", second)))
                .orElseGet(() -> label("plugin.none"));
        String cost;
        if (state.product() != null && state.productCount() == state.product().maxStackSize()) {
            cost = label("product.full");
        } else if (rack.has(Module.FERTILIZER)) {
            if (rack.available(Module.FERTILIZER) > 0) {
                cost = format("supply.open", Map.of("material", supply(Module.FERTILIZER), "amount", 1));
            } else if (state.waitFertilizer()) {
                cost = format("supply.short", Map.of("material", supply(Module.FERTILIZER), "missing", 1));
            } else {
                cost = label("supply.free");
            }
            if (rack.has(Module.WEEDER)) {
                cost = format("supply.both", Map.of("cost", cost, "herbicide", supply(Module.WEEDER)));
            }
        } else if (rack.has(Module.WEEDER)) {
            cost = format("plugin.weed", Map.of("low", 1, "high", 3));
        } else {
            cost = label("plugin.no_input");
        }
        return format("mother.open", Map.of("plugin", plugins, "mode", mode(), "cost", cost));
    }

    /**
     * @param slot 玩家物品栏原索引，前九格是快捷栏
     * @return 玩家看见的行列位置，仅用于投前和比较提示
     */
    String source(int slot) {
        return slot < 9 ? format("source.hotbar", Map.of("slot", slot + 1))
                : format("source.bag", Map.of("row", slot / 9, "column", slot % 9 + 1));
    }

    /** 试装成功后才计算当前余位可开的基础份数，等肥时只报补足后的生长期。 */
    Component openingRound() {
        var next = cycle.preview(state);
        if (next.shares() == 0) {
            return text(label("preview.full"), YELLOW);
        }
        var duration = time(Math.ceilDiv(next.duration(), 1000));
        return next.missing() > 0
                ? text(format("preview.wait", Map.of("missing", next.missing(), "amount", next.shares(),
                        "time", duration)), YELLOW)
                : text(format("preview.round", Map.of("amount", next.shares(), "time", duration)), AQUA);
    }

    /** 两粒种子各自从头计算，原母种的图和品系仍取自本盆。 */
    FoliaMenuButton comparison(int slot, PlanterCycle.Comparison rounds) {
        var hints = new ArrayList<Component>();
        hints.add(text(label("compare.head"), GOLD));
        hints.add(text(label("compare.basis"), WHITE));
        hints.add(text(format(state.mother().changed() ? "compare.damaged_seed" : "compare.mother",
                Map.of("seed", rounds.currentName())), AQUA));
        hints.add(text(comparedStats(cycle.strain(state), rounds.current()), AQUA));
        hints.add(text(format("compare.source", Map.of("source", source(slot),
                "seed", rounds.candidateName())), GREEN));
        hints.add(text(comparedStats(rounds.candidateStrain(), rounds.candidate()), GREEN));
        if (rounds.incompatible()) {
            hints.add(text(label("product.incompatible"), YELLOW));
        }
        return mother(hints.toArray(Component[]::new));
    }

    /** 袋面三维和本袋的试算结果同列，不能把生长特性折算后的数值写回袋面。 */
    private String comparedStats(CropStrain strain, Preview next) {
        var round = format(next.missing() > 0 ? "compare.wait" : "compare.round",
                Map.of("amount", next.shares(), "time", time(Math.ceilDiv(next.duration(), 1000))));
        return format("compare.stats", Map.of("growth", strain.growth(), "yield", strain.yield(),
                "resistance", strain.resistance(), "round", round));
    }

    /**
     * 保留种袋原说明和特性，缺失的属性按本粒品系补齐。
     * @param details 试装或比较的专用读数，常态未选袋时显示下一轮用时
     * @return 没有操作的母种图标
     */
    FoliaMenuButton mother(Component... details) {
        var strain = cycle.strain(state);
        var seed = cycle.seed(state).item(1);
        var hints = new ArrayList<Component>();
        for (var line : details) {
            hints.add(line.decoration(ITALIC, false));
        }
        var attributes = new SeedLines(labels, strain.potential(), strain.growth(), strain.yield(),
                strain.resistance(), GOLD);
        attributes.appendMissing(seed, hints, null);
        hints.add(productLine("mother.keep", state.mother().product().item(1), Map.of()));
        if (details.length == 0) {
            hints.add(text(format("duration.next", Map.of("time", time(Math.ceilDiv(cycle.duration(state), 1000)))), AQUA));
        }
        hints.add(text(format("weed.chance", Map.of("chance", percent(strain.weedChance()))), YELLOW));
        if (strain.weedChance() > 0 && !state.rack().has(Module.WEEDER)) {
            hints.add(text(label("weed.risk"), RED));
        }
        return FoliaMenuButton.described(seed, hints.toArray(Component[]::new));
    }

    /** 只有已核实的异品冲突才向玩家指出需要先取完的旧收成。 */
    Component differentProduct() {
        return productLine("product.different", state.product().item(1), Map.of());
    }

    /** 未收成时只在空仓提示中预告品名，避免首份产品入仓后看起来毫无变化。 */
    FoliaMenuButton product(boolean canTake) {
        if (state.product() == null) {
            if (state.mother() == null) {
                return icon("stock", Material.CHEST, label("product.empty"));
            }
            var expected = state.mother().product().item(1);
            var empty = WorkshopIcons.icon("stock", Material.CHEST, textured);
            if (!empty.editMeta(meta -> {
                meta.itemName(text(label("product.empty"), GOLD));
                meta.lore(List.of(productLine("product.preview", expected, Map.of())));
            })) {
                throw new IllegalStateException("无法写入栽培盆收成预览。");
            }
            return new FoliaMenuButton(empty);
        }
        var stored = state.product().item(state.productCount());
        var stock = productLine("product.stock", stored, Map.of("amount", state.productCount(),
                "limit", state.product().maxStackSize()));
        if (!canTake) {
            return FoliaMenuButton.described(stored, stock);
        }
        if (state.mother() == null) {
            return FoliaMenuButton.described(stored, stock, text(label("product.take"), GREEN),
                    differentProduct());
        }
        return FoliaMenuButton.described(stored, stock, text(label("product.take"), GREEN));
    }

    /** 生长格只读，待药停在半程。收成停机、等待和空盆均不显示虚构的倒计时。 */
    void progress(Map<Integer, FoliaMenuButton> buttons, long now) {
        var round = state.round();
        var rack = state.rack();
        var hints = new ArrayList<Component>();
        String title = switch (state.status()) {
            case IDLE -> label(state.mother() == null ? "state.ready" : "state.stopped");
            case RUNNING -> format("progress", Map.of("progress", state.percent(now),
                    "time", time(state.secondsLeft(now))));
            case FULL -> label("state.full");
            case WAIT_FERTILIZER -> label("state.fertilizer");
            case WAIT_HERBICIDE -> label("state.weed");
            case DEGRADED -> label("state.damaged");
            case COMPLETED -> label("state.finished");
        };
        switch (state.status()) {
            case IDLE -> hints.add(text(label(state.mother() == null ? "ready" : "mother.stopped"), WHITE));
            case WAIT_FERTILIZER -> hints.add(text(format("supply.resume",
                    Map.of("material", supply(Module.FERTILIZER), "amount", 1)), YELLOW));
            case WAIT_HERBICIDE -> {
                var weed = format("weed.level", Map.of("level", state.weedLevel()));
                hints.add(text(format("weed.cost", Map.of("weed", weed, "herbicide", supply(Module.WEEDER),
                        "dose", state.weedLevel())), RED));
                hints.add(text(format("weed.wait", Map.of("herbicide", supply(Module.WEEDER),
                        "missing", state.weedLevel() - rack.available(Module.WEEDER))), YELLOW));
            }
            case DEGRADED -> hints.add(text(label("weed.lost"), RED));
            case COMPLETED -> hints.add(text(label("mother.replant"), YELLOW));
            case RUNNING -> hints.add(text(label("state.growing"), GREEN));
            case FULL -> hints.add(text(label("product.resume"), YELLOW));
        }
        if (state.stopAfterRound()) {
            hints.add(text(label("stopping"), YELLOW));
        }
        if (state.mother() != null) {
            hints.add(text(mode(), GOLD));
            var product = state.mother().product();
            var next = time(Math.ceilDiv(cycle.duration(state), 1000));
            hints.add(text(format("duration", Map.of("current", round == null ? label("duration.none")
                    : time(Math.ceilDiv(round.duration(), 1000)), "next", next)), WHITE));
            int space = product.maxStackSize() - state.productCount();
            double chance = round == null ? cycle.extraYield(state) : round.extraYield();
            if (space > 0) {
                int shares = cycle.shares(state);
                if (round != null && rack.has(Module.JOINT)) {
                    hints.add(text(format("joint.round", Map.of("amount", shares)), GOLD));
                }
                hints.add(productLine("expected", product.item(1), Map.of("low", shares,
                        "high", Math.min(2 * shares, space), "chance", percent(space == shares ? 0 : chance))));
            }
            if (space <= 1) {
                hints.add(text(label(space == 1 ? "product.one_space" : "product.full"), YELLOW));
            }
            if (rack.has(Module.FERTILIZER)) {
                hints.add(text(format("supply.need",
                        Map.of("material", supply(Module.FERTILIZER), "amount", 1)), WHITE));
            }
            if (rack.has(Module.WEEDER)) {
                hints.add(text(format("plugin.weed", Map.of("low", 1, "high", 3)), WHITE));
            }
            if (round != null && round.fertilized()) {
                hints.add(text(format("supply.paid",
                        Map.of("material", supply(Module.FERTILIZER), "amount", 1)), GREEN));
            } else if (round != null && rack.has(Module.FERTILIZER)) {
                hints.add(text(label("supply.free"), WHITE));
            }
            if (round != null && round.checked() && round.risk() > 0) {
                hints.add(text(format("weed.spared", Map.of("material", supply(Module.WEEDER),
                        "amount", round.risk())), GREEN));
            }
        }
        int level = switch (state.status()) {
            case RUNNING -> Math.min(8, 1 + state.percent(now) * 8 / 100);
            case WAIT_HERBICIDE -> 4;
            case FULL, COMPLETED -> 8;
            default -> 0;
        };
        String model = switch (state.status()) {
            case DEGRADED -> "withered";
            case IDLE -> state.mother() == null ? "planter_0" : "paused";
            default -> "planter_" + level;
        };
        Material fallback = switch (state.status()) {
            case IDLE -> state.mother() == null ? Material.FLOWER_POT : Material.RED_DYE;
            case RUNNING -> Material.CLOCK;
            case WAIT_FERTILIZER -> Material.BONE_MEAL;
            case WAIT_HERBICIDE -> Material.DEAD_BUSH;
            case DEGRADED -> Material.WITHER_ROSE;
            case COMPLETED -> Material.EMERALD;
            case FULL -> Material.CHEST;
        };
        var icon = WorkshopIcons.icon(model, fallback, textured);
        if (!icon.editMeta(meta -> {
            meta.itemName(text(title, AQUA));
            meta.lore(hints);
        })) {
            throw new IllegalStateException("无法写入栽培盆进度。");
        }
        buttons.put(22, new FoliaMenuButton(icon));
    }

    private String time(long seconds) {
        return seconds < 60 ? format("seconds", Map.of("seconds", seconds))
                : format("time", Map.of("minutes", seconds / 60, "seconds", seconds % 60));
    }

    private static String percent(double rate) {
        return BigDecimal.valueOf(rate * 100).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
