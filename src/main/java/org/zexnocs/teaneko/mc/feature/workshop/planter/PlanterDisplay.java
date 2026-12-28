package org.zexnocs.teaneko.mc.feature.workshop.planter;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.breeding.CropLabels.SeedLines;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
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
 * 从同一次生产快照绘制基础盆的数值与提示。只在玩家实体域创建图标，不保存图标或背包引用。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
record PlanterDisplay(PlanterCycle cycle, IFoliaItemRegistry items, FoliaMessages labels, State state, boolean textured) {
    private static final String PREFIX = "planter.teaneko.";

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

    String module() {
        return switch (state.module()) {
            case FERTILIZER -> item("planter_fertilizer");
            case GLEANER -> item("planter_gleaner");
            case WEEDER -> item("planter_weeder");
            case COUNTER -> item("planter_counter");
            case NONE -> throw new IllegalStateException("栽培盆尚未安装插件。");
        };
    }

    String supply() {
        return item(state.module() == Module.FERTILIZER ? "nitrophosphate" : "herbicide");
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
        String cost;
        if (state.product() != null && state.productCount() == state.product().maxStackSize()) {
            cost = label("product.full");
        } else if (state.module() == Module.FERTILIZER && state.supplyCount() > 0) {
            cost = format("supply.open", Map.of("material", supply(), "amount", 1));
        } else if (state.waitFertilizer()) {
            cost = format("supply.short", Map.of("material", supply(), "missing", 1));
        } else if (state.module() == Module.WEEDER) {
            cost = format("plugin.weed", Map.of("low", 1, "high", 3));
        } else {
            cost = label(state.module() == Module.FERTILIZER ? "supply.free" : "plugin.no_input");
        }
        return format("mother.open", Map.of("plugin", state.module() == Module.NONE ? label("plugin.none") : module(),
                "mode", mode(), "cost", cost));
    }

    /** 保留种袋原说明和特性。未退化的旧母种沿用原样品，缺失的属性按本粒品系补齐。 */
    FoliaMenuButton mother(Component... details) {
        var strain = cycle.strain(state);
        var seed = cycle.seed(state).item(1);
        var hints = new ArrayList<>(Arrays.asList(details));
        var attributes = new SeedLines(labels, strain.potential(), strain.growth(), strain.yield(),
                strain.resistance(), GOLD);
        attributes.appendMissing(seed, hints, null);
        hints.add(productLine("mother.keep", state.mother().product().item(1), Map.of()));
        hints.add(text(format("duration.next", Map.of("time", time(Math.ceilDiv(cycle.duration(state), 1000)))), AQUA));
        hints.add(text(format("weed.chance", Map.of("chance", percent(strain.weedChance()))), YELLOW));
        if (strain.weedChance() > 0 && state.module() != Module.WEEDER) {
            hints.add(text(label("weed.risk"), RED));
        }
        return FoliaMenuButton.described(seed, hints.toArray(Component[]::new));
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
                    productLine("product.different", stored, Map.of()));
        }
        return FoliaMenuButton.described(stored, stock, text(label("product.take"), GREEN));
    }

    /** 生长格只读，待药停在半程。收成停机、等待和空盆均不显示虚构的倒计时。 */
    void progress(Map<Integer, FoliaMenuButton> buttons, long now) {
        var round = state.round();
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
                    Map.of("material", supply(), "amount", 1)), YELLOW));
            case WAIT_HERBICIDE -> {
                var weed = format("weed.level", Map.of("level", state.weedLevel()));
                hints.add(text(format("weed.cost", Map.of("weed", weed, "herbicide", supply(),
                        "dose", state.weedLevel())), RED));
                hints.add(text(format("weed.wait", Map.of("herbicide", supply(),
                        "missing", state.weedLevel() - state.supplyCount())), YELLOW));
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
                hints.add(productLine("expected", product.item(1), Map.of("low", 1, "high", Math.min(2, space),
                        "chance", percent(space == 1 ? 0 : chance))));
            }
            if (space <= 1) {
                hints.add(text(label(space == 1 ? "product.one_space" : "product.full"), YELLOW));
            }
            if (state.module() == Module.FERTILIZER) {
                hints.add(text(format("supply.need", Map.of("material", supply(), "amount", 1)), WHITE));
            } else if (state.module() == Module.WEEDER) {
                hints.add(text(format("plugin.weed", Map.of("low", 1, "high", 3)), WHITE));
            }
            if (round != null && round.fertilized()) {
                hints.add(text(format("supply.paid", Map.of("material", supply(), "amount", 1)), GREEN));
            } else if (round != null && state.module() == Module.FERTILIZER) {
                hints.add(text(label("supply.free"), WHITE));
            }
            if (round != null && round.checked() && round.risk() > 0) {
                hints.add(text(format("weed.spared", Map.of("material", supply(), "amount", round.risk())), GREEN));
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
