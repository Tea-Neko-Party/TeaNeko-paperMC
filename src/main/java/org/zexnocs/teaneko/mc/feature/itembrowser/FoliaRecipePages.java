package org.zexnocs.teaneko.mc.feature.itembrowser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeEntry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredient;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.Station;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/**
 * 物品的配方与用途详情。工作台使用带边框的合成表，机器可分别翻阅配方和原料产物分组。
 * 页面只持有不可变的索引结果和返回动作，不持有玩家或库存。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.3.1
 */
record FoliaRecipePages(FoliaMenuService menus, IFoliaItemRegistry items, IFoliaRecipeItem subject, boolean usage,
                        List<FoliaRecipeEntry> entries, FoliaMenuButton back) {
    private static final List<Integer> CRAFTING_FRAME = List.of(
            9, 10, 11, 12, 13,
            18,             22,
            27,             31,
            36,             40,
            45, 46, 47, 48, 49);

    /**
     * 在同一会话显示一条配方，空结果保留返回入口。工作台的底边占据前五格，导航集中在右下角。
     *
     * @param click 当前会话的点击
     * @param index 从零开始的配方序号
     * @param part 当前配方内从零开始的原料与产物页
     * @return 本次窗口更新完成的阶段
     */
    CompletionStage<Void> show(FoliaMenuClick click, int index, int part) {
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        String label = usage ? "用途" : "合成方式";
        if (entries.isEmpty()) {
            buttons.put(4, subjectButton());
            buttons.put(22, FoliaMenuButton.named(Material.BARRIER, text("尚未登记此物品的" + label, GRAY)));
            buttons.put(47, back);
            return menus.update(click.player(), click.sessionId(), buttons);
        }

        var recipe = entries.get(index).recipe();
        int previousSlot;
        int pageSlot;
        int parts;
        if (recipe instanceof FoliaStationRecipe station
                && (station.station() == Station.SHAPED || station.station() == Station.SHAPELESS)) {
            showCrafting(buttons, station, index);
            buttons.put(50, back);
            previousSlot = 51;
            pageSlot = 52;
            parts = 1;
        } else {
            parts = showProcessing(buttons, recipe, index, part);
            buttons.put(47, back);
            previousSlot = 45;
            pageSlot = 49;
        }

        if (index > 0) {
            buttons.put(previousSlot, FoliaMenuButton.named(Material.ARROW, text("上一条配方", GREEN))
                    .withAction(next -> show(next, index - 1, 0)));
        }
        if (index + 1 < entries.size()) {
            buttons.put(53, FoliaMenuButton.named(Material.ARROW, text("下一条配方", GREEN))
                    .withAction(next -> show(next, index + 1, 0)));
        }
        String group = parts > 1 ? " · 第 " + (part + 1) + " / " + parts + " 组" : "";
        buttons.put(pageSlot, FoliaMenuButton.named(Material.BOOK,
                text(label + " · " + (index + 1) + " / " + entries.size() + group, GOLD)));
        return menus.update(click.player(), click.sessionId(), buttons);
    }

    /** @return 保留物品名称与模型的查询目标，便于在用途页辨认备选原料 */
    private FoliaMenuButton subjectButton() {
        return FoliaMenuButton.described(subject.icon(items), text(subject.key().asString(), DARK_GRAY));
    }

    /**
     * 玻璃框共用一个无提示的按钮快照。图案空位保持空白，无序配方按可容纳它的合成栏示范摆放。
     *
     * @param buttons 当前会话的布局
     * @param recipe 单次产出一堆物品的工作台配方
     * @param index 当前配方序号，供备选原料页返回
     * @throws IllegalStateException 无法隐藏玻璃板提示
     */
    private void showCrafting(Map<Integer, FoliaMenuButton> buttons, FoliaStationRecipe recipe, int index) {
        if (usage) {
            buttons.put(0, subjectButton());
        }
        buttons.put(4, station(recipe));
        var pane = ItemStack.of(Material.WHITE_STAINED_GLASS_PANE);
        if (!pane.editMeta(meta -> meta.setHideTooltip(true))) {
            throw new IllegalStateException("无法隐藏合成表边框的物品提示。");
        }
        var border = new FoliaMenuButton(pane);
        CRAFTING_FRAME.forEach(slot -> buttons.put(slot, border));
        var output = recipe.outputs().getFirst();
        buttons.put(34, stack(output, output.getAmount(), "产物", GREEN));

        if (recipe.station() == Station.SHAPELESS) {
            int count = recipe.inputs().size();
            int width = count <= 4 ? 2 : 3;
            buttons.put(5, FoliaMenuButton.named(Material.KNOWLEDGE_BOOK, text("无序合成", GREEN), List.of(
                    text("每份材料各占一格，位置不限。", GRAY),
                    text(width == 2 ? "背包的 2×2 合成栏也能制作。" : "需要工作台的 3×3 合成栏。", AQUA))));
            for (int i = 0; i < count; i++) {
                int slot = count == 1 ? 29 : grid(19, width, i);
                buttons.put(slot, ingredient(index, i, 0));
            }
            return;
        }
        int input = 0;
        for (int row = 0; row < recipe.shape().size(); row++) {
            String line = recipe.shape().get(row);
            for (int column = 0; column < line.length(); column++) {
                if (line.charAt(column) != ' ') {
                    buttons.put(19 + row * 9 + column, ingredient(index, input++, 0));
                }
            }
        }
    }

    /**
     * 其他工作站与机器按左右两组九宫格展示，原料和产物同时切换到同一组。
     *
     * @param buttons 当前会话的布局
     * @param recipe 当前加工配方
     * @param index 当前配方序号
     * @param part 当前分组序号
     * @return 原料与产物所需的总组数
     */
    private int showProcessing(Map<Integer, FoliaMenuButton> buttons, IFoliaRecipe recipe, int index, int part) {
        buttons.put(1, FoliaMenuButton.named(Material.CHEST, text("原料", AQUA)));
        buttons.put(4, subjectButton());
        buttons.put(7, FoliaMenuButton.named(Material.HOPPER, text("产物", GREEN)));
        buttons.put(22, station(recipe));
        var inputs = recipe.inputs();
        var outputs = recipe.outputs();
        int start = part * 9;
        for (int i = start; i < Math.min(inputs.size(), start + 9); i++) {
            int slot = inputs.size() == 1 ? 19 : grid(9, 3, i - start);
            buttons.put(slot, ingredient(index, i, part));
        }
        for (int i = start; i < Math.min(outputs.size(), start + 9); i++) {
            var output = outputs.get(i);
            int slot = outputs.size() == 1 ? 25 : grid(15, 3, i - start);
            buttons.put(slot, stack(output, output.getAmount(), "产物", GREEN));
        }
        int parts = Math.ceilDiv(Math.max(inputs.size(), outputs.size()), 9);
        if (part > 0) {
            buttons.put(36, FoliaMenuButton.named(Material.ARROW, text("上一组原料与产物", YELLOW))
                    .withAction(next -> show(next, index, part - 1)));
        }
        if (part + 1 < parts) {
            buttons.put(44, FoliaMenuButton.named(Material.ARROW, text("下一组原料与产物", YELLOW))
                    .withAction(next -> show(next, index, part + 1)));
        }
        return parts;
    }

    /** @return 从指定左上角开始，按给定列数换行的箱子槽位 */
    private static int grid(int origin, int width, int index) {
        return origin + index / width * 9 + index % width;
    }

    /**
     * 备选原料独立翻页，返回时保留来源配方和当前组。
     *
     * @param index 当前配方序号
     * @param input 跳过图案空格后的原料序号
     * @param part 当前分组序号
     * @return 显示用量和消耗规则的原料图标，存在多个候选时可点击查看
     */
    private FoliaMenuButton ingredient(int index, int input, int part) {
        var entry = entries.get(index);
        FoliaIngredient requirement = entry.recipe().inputs().get(input);
        var variants = entry.examples(input);
        int amount = requirement.amount();
        String role;
        if (entry.recipe() instanceof FoliaStationRecipe station && station.station() == Station.SMITHING) {
            role = List.of("模板", "装备", "添加材料").get(input);
        } else {
            role = requirement.consumed() ? "消耗" : "催化剂 · 保留";
        }
        var color = requirement.consumed() ? AQUA : YELLOW;
        if (variants.isEmpty()) {
            return FoliaMenuButton.named(Material.PAPER, text(role + " × " + amount + " · 自定义条件", color));
        }
        if (variants.size() == 1) {
            return stack(variants.getFirst(), amount, role, color);
        }
        String description = role + " · 点击查看 " + variants.size() + " 种备选";
        return stack(variants.getFirst(), amount, description, color).withAction(click -> {
            var previous = FoliaMenuButton.named(Material.COMPASS, text("返回配方", YELLOW))
                    .withAction(next -> show(next, index, part));
            var pages = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS, text("任选一种", GOLD), variants,
                    (variant, page) -> stack(variant, amount, role, color), previous);
            return pages.show(click, 1);
        });
    }

    /** 数量可能跨越多组，图标限制在合法堆叠范围内，说明始终显示实际数量。 */
    private FoliaMenuButton stack(ItemStack stack, int amount, String role, NamedTextColor color) {
        var hints = new ArrayList<Component>();
        items.keyOf(stack).ifPresent(key -> hints.add(text(key.asString(), DARK_GRAY)));
        hints.add(text(role + " × " + amount, color));
        return FoliaMenuButton.described(stack.asQuantity(Math.min(amount, stack.getMaxStackSize())),
                hints.toArray(Component[]::new));
    }

    /** @return 显示工作站、加工范围、烧制参数和唯一标识的说明图标 */
    private static FoliaMenuButton station(IFoliaRecipe recipe) {
        Material icon;
        String label;
        if (recipe instanceof FoliaStationRecipe station) {
            icon = switch (station.station()) {
                case SHAPED, SHAPELESS -> Material.CRAFTING_TABLE;
                case FURNACE -> Material.FURNACE;
                case BLAST_FURNACE -> Material.BLAST_FURNACE;
                case SMOKER -> Material.SMOKER;
                case CAMPFIRE -> Material.CAMPFIRE;
                case STONECUTTER -> Material.STONECUTTER;
                case SMITHING -> Material.SMITHING_TABLE;
            };
            label = switch (station.station()) {
                case SHAPED -> "有序合成";
                case SHAPELESS -> "无序合成";
                case SMITHING -> "锻造";
                case STONECUTTER -> "切石";
                default -> "烧制 · " + station.ticks() + " 刻 · " + station.experience() + " 经验";
            };
        } else {
            icon = Material.PISTON;
            label = "机器加工 · " + ((FoliaProcessingRecipe) recipe).scope().asString();
        }
        return FoliaMenuButton.described(ItemStack.of(icon),
                text(label, GOLD), text(recipe.id().asString(), DARK_GRAY));
    }
}
