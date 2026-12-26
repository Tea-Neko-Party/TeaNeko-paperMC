package org.zexnocs.teaneko.mc.feature.workshop.planter;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;

/**
 * 从同一次生产快照绘制基础盆的数值与提示。只在玩家实体域创建图标，不保存图标或背包引用。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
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

    /** 状态与出货各占一格，待药时才显示真实草级和差额。 */
    FoliaMenuButton status() {
        return switch (state.status()) {
            case IDLE -> state.mother() != null && state.rounds() > 0
                    ? icon("stopped", Material.RED_DYE, label("state.stopped"), label("start"))
                    : icon("idle", Material.CLOCK, label("state.ready"),
                            label(state.mother() == null ? "ready" : "start.confirm"));
            case FULL -> icon("product_full", Material.CHEST, label("state.full"), label("product.full"));
            case RUNNING -> icon("running", Material.LIME_DYE, label("state.growing"),
                    state.stopAfterRound() ? label("stopping") : label("stop_after"));
            case WAIT_FERTILIZER -> icon("supply_low", Material.BONE_MEAL, label("state.fertilizer"),
                    format("supply.resume", Map.of("material", supply(), "amount", 1)));
            case WAIT_HERBICIDE -> icon("untreated", Material.DEAD_BUSH, label("state.weed"),
                    format("weed.cost", Map.of("weed", format("weed.level", Map.of("level", state.weedLevel())),
                            "herbicide", supply(), "dose", state.weedLevel())),
                    format("weed.wait", Map.of("herbicide", supply(), "missing", state.weedLevel() - state.supplyCount())),
                    label("weed.resolve"));
            case DEGRADED -> icon("withered", Material.WITHER_ROSE, label("state.damaged"), label("weed.lost"));
            case COMPLETED -> icon("quota_done", Material.EMERALD, label("state.finished"),
                    format("batch.restart", Map.of("target", state.target())));
        };
    }

    /** 种子原有说明含本粒特性与潜力，只追加盆内产物、时长和风险。 */
    FoliaMenuButton mother() {
        var strain = cycle.strain(state);
        var seed = cycle.seed(state).item(1);
        var hints = new ArrayList<Component>();
        var crop = labels.text("species.teaneko." + strain.species().getKey());
        hints.add(text(format("mother.info", Map.of("crop", crop, "growth", strain.growth(), "yield", strain.yield(),
                "resistance", strain.resistance())), GOLD));
        hints.add(productLine("mother.keep", state.mother().product().item(1), Map.of()));
        hints.add(text(format("duration.next", Map.of("time", time(Math.ceilDiv(cycle.duration(state), 1000)))), AQUA));
        hints.add(text(format("weed.chance", Map.of("chance", percent(strain.weedChance()))), YELLOW));
        if (strain.weedChance() > 0 && state.module() != Module.WEEDER) {
            hints.add(text(label("weed.risk"), RED));
        }
        return FoliaMenuButton.described(seed, hints.toArray(Component[]::new));
    }

    /** 一组实存与下一轮预览共用同一个格子，预览不会提供取出动作。 */
    FoliaMenuButton product() {
        if (state.product() == null) {
            if (state.mother() == null) {
                return icon("stock", Material.CHEST, label("product.empty"));
            }
            var expected = state.mother().product().item(1);
            return FoliaMenuButton.described(expected, productLine("product.preview", expected, Map.of()));
        }
        var stored = state.product().item(state.productCount());
        var stock = productLine("product.stock", stored, Map.of("amount", state.productCount(),
                "limit", state.product().maxStackSize()));
        if (state.mother() == null) {
            return FoliaMenuButton.described(stored, stock, text(label("product.take"), GREEN),
                    productLine("product.different", stored, Map.of()));
        }
        return FoliaMenuButton.described(stored, stock, text(label("product.take"), GREEN));
    }

    /** 直接按毫秒分配十二格刻度，避免先取百分比造成跨刻度延迟。 */
    void progress(Map<Integer, FoliaMenuButton> buttons, long now) {
        int bars = 0;
        var round = state.round();
        if (round != null) {
            long elapsed = Math.clamp(Math.max(now, state.at()) - round.start(), 0L, round.duration());
            bars = state.status() == Status.WAIT_HERBICIDE ? 6 : (int) (elapsed * 12 / round.duration());
        }
        String title = round == null ? label("duration.none")
                : format("progress", Map.of("progress", state.percent(now), "time", time(state.secondsLeft(now))));
        var hints = new ArrayList<Component>();
        if (state.mother() != null) {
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
        for (int column = 0; column < 3; column++) {
            int level = Math.clamp(bars - column * 4, 0, 4);
            var icon = WorkshopIcons.icon("gauge_" + level,
                    level == 0 ? Material.GRAY_STAINED_GLASS_PANE : Material.LIME_STAINED_GLASS_PANE, textured);
            if (!icon.editMeta(meta -> {
                meta.itemName(text(title, AQUA));
                meta.lore(hints);
            })) {
                throw new IllegalStateException("无法写入栽培盆进度。");
            }
            buttons.put(12 + column, new FoliaMenuButton(icon));
        }
    }

    private String time(long seconds) {
        return seconds < 60 ? format("seconds", Map.of("seconds", seconds))
                : format("time", Map.of("minutes", seconds / 60, "seconds", seconds % 60));
    }

    private static String percent(double rate) {
        return BigDecimal.valueOf(rate * 100).setScale(3, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
}
