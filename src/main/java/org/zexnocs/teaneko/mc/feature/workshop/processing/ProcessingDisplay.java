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
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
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

    /** 只列本机实际可用的单份配方，投料后按已选份数计算整批产量。 */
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

    /** 秒数向上取整。等待腾空时本份未开工，剩余加工时间固定。 */
    FoliaMenuButton progress(ProcessingStock stock, long now) {
        boolean blocked = stock.nextAt() == Long.MAX_VALUE;
        int seconds = blocked ? SECONDS : Math.clamp(Math.ceilDiv(stock.nextAt() - now, 1000L), 0, SECONDS);
        var progress = labels.format(PREFIX + "progress", Map.of("done", stock.batch() - stock.remaining(),
                "total", stock.batch(), "elapsed", SECONDS - seconds, "seconds", SECONDS));
        var remaining = labels.format(PREFIX + "remaining",
                Map.of("seconds", (stock.remaining() - 1) * SECONDS + seconds));
        return icon(blocked ? "product_full" : "running", blocked ? Material.CHEST : Material.CLOCK,
                blocked ? "blocked" : "running", text(progress, WHITE).decoration(ITALIC, false),
                text(remaining, WHITE).decoration(ITALIC, false));
    }
}
