package org.zexnocs.teaneko.mc.feature.workshop.processing;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopIcons;

import java.util.List;
import java.util.Map;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.Component.translatable;
import static net.kyori.adventure.text.format.NamedTextColor.GOLD;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.SECONDS;

/**
 * 仅在玩家域构造按钮副本。原版物品名交由客户端翻译，收成名称沿用育种语言表。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.11.0
 */
record ProcessingDisplay(FoliaMessages labels, boolean textured) {
    static final String PREFIX = "processing.teaneko.";

    Component hint(String key) {
        return text(labels.text(PREFIX + key), WHITE).decoration(ITALIC, false);
    }

    /** 复用现有工坊图标，没有配套资源包时仍有原版材料和相同文字。 */
    FoliaMenuButton icon(String model, Material fallback, String title, Component... lines) {
        var item = WorkshopIcons.icon(model, fallback, textured);
        if (!item.editMeta(meta -> {
            meta.itemName(text(labels.text(PREFIX + title), GOLD));
            meta.lore(List.of(lines));
        })) {
            throw new IllegalStateException("无法创建加工机菜单图标：" + model);
        }
        return new FoliaMenuButton(item);
    }

    /** 零份展示单份配方，正数预估指定原料的总产量。 */
    Component recipe(ProcessingRecipe recipe, int batch) {
        var line = batch == 0 ? labels.format(PREFIX + "recipe", Map.of(
                "input", "{input}", "output", "{output}", "amount", recipe.amount))
                : labels.format(PREFIX + "preview", Map.of("input", "{input}", "output", "{output}",
                        "batch", batch, "amount", batch * recipe.amount));
        Component input = recipe.vanilla == null
                ? text(labels.text("item.teaneko." + recipe.ingredient.getKey() + ".name"))
                : translatable(recipe.vanilla);
        return text(line, WHITE).decoration(ITALIC, false)
                .replaceText(rule -> rule.matchLiteral("{output}").replacement(translatable(recipe.output)))
                .replaceText(rule -> rule.matchLiteral("{input}").replacement(input));
    }

    /** 运行时机芯至少亮一段，旧批不把闲料计入工时。堵塞时停在空档，不预计完成时间。 */
    FoliaMenuButton progress(ProcessingStock stock, long now) {
        var recipe = stock.feed().recipe();
        String model = recipe.machine.getKey() + "_";
        boolean legacy = stock.legacyInput();
        int portions = legacy ? stock.remaining() : stock.inputCount();
        var queue = legacy ? text(labels.format(PREFIX + "legacy.active", Map.of("remaining", portions)), WHITE)
                .decoration(ITALIC, false) : hint("input.queue");
        if (stock.blocked()) {
            return icon(model + 0, Material.CHEST, "blocked", recipe(recipe, 0), queue);
        }
        long millis = stock.nextAt() - now;
        int seconds = Math.clamp(Math.ceilDiv(millis, 1000L), 0, SECONDS);
        int frame = Math.clamp(SECONDS - Math.floorDiv(millis, 1000L), 1, SECONDS);
        var progress = legacy ? labels.format(PREFIX + "progress", Map.of("done", stock.batch() - portions,
                "total", stock.batch(), "elapsed", SECONDS - seconds, "seconds", SECONDS))
                : labels.format(PREFIX + "current", Map.of("elapsed", SECONDS - seconds, "seconds", SECONDS));
        var remaining = labels.format(PREFIX + "remaining", Map.of("seconds", (portions - 1) * SECONDS + seconds));
        return icon(model + frame, Material.CLOCK, "running", recipe(recipe, 0), queue,
                text(progress, WHITE).decoration(ITALIC, false), text(remaining, WHITE).decoration(ITALIC, false));
    }
}
