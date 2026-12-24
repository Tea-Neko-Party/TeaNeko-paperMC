package org.zexnocs.teaneko.mc.feature.itembrowser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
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
import java.util.function.Supplier;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/**
 * 物品的配方与用途详情。工作台使用带边框的合成表，机器可分别翻阅配方和原料产物分组。
 * 页面只持有不可变的索引结果和返回动作，不持有玩家或库存。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
record FoliaRecipePages(FoliaMenuService menus, IFoliaItemRegistry items, IFoliaRecipeItem subject, boolean usage,
                        List<FoliaRecipeEntry> entries, FoliaMessages messages, boolean textured,
                        Supplier<Map<Integer, FoliaMenuButton>> listing) {
    static final String PERMISSION = "teaneko.recipe.browse";
    static final FoliaMenuSkin CATALOG =
            new FoliaMenuSkin(new NamespacedKey("teaneko", "recipe_browser"), FoliaMenu.DEFAULT_ROWS);
    private static final FoliaMenuSkin TABLE =
            new FoliaMenuSkin(new NamespacedKey("teaneko", "recipe_detail"), FoliaMenu.DEFAULT_ROWS);
    private static final List<Integer> CRAFTING_FRAME = List.of(
            9, 10, 11, 12, 13,
            18,             22,
            27,             31,
            36,             40,
            45, 46, 47, 48, 49);

    /**
     * 在相同版式内原窗翻页。工作台的底边占据前五格，导航集中在右下角。
     *
     * @param click 当前会话的点击
     * @param index 从零开始的配方序号
     * @param part 当前配方内从零开始的原料与产物页
     * @param fromTable 点击来自工作台版式，决定是否需要切换背景
     * @return 本次窗口更新完成的阶段
     */
    CompletionStage<Void> show(FoliaMenuClick click, int index, int part, boolean fromTable) {
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        String label = messages.text(usage ? "browser.teaneko.uses" : "browser.teaneko.craft");
        if (entries.isEmpty()) {
            buttons.put(4, subjectButton());
            buttons.put(22, FoliaMenuButton.named(Material.BARRIER,
                    text(messages.format("browser.teaneko.none", Map.of("kind", label)), GRAY)));
            buttons.put(47, back(false));
            return menus.update(click.player(), click.sessionId(), buttons);
        }

        var recipe = entries.get(index).recipe();
        int previousSlot;
        int pageSlot;
        int parts;
        boolean table;
        if (recipe instanceof FoliaStationRecipe station
                && (station.station() == Station.SHAPED || station.station() == Station.SHAPELESS)) {
            table = true;
            showCrafting(buttons, station, index);
            buttons.put(50, back(true));
            previousSlot = 51;
            pageSlot = 52;
            parts = 1;
        } else {
            table = false;
            parts = showProcessing(buttons, recipe, index, part);
            buttons.put(47, back(false));
            previousSlot = 45;
            pageSlot = 49;
        }

        if (index > 0) {
            buttons.put(previousSlot, FoliaMenuButton.named(Material.ARROW,
                            text(messages.text("browser.teaneko.previous"), GREEN))
                    .withAction(next -> show(next, index - 1, 0, table)));
        }
        if (index + 1 < entries.size()) {
            buttons.put(53, FoliaMenuButton.named(Material.ARROW, text(messages.text("browser.teaneko.next"), GREEN))
                    .withAction(next -> show(next, index + 1, 0, table)));
        }
        String page = messages.format("browser.teaneko.page",
                Map.of("kind", label, "index", index + 1, "total", entries.size()));
        if (parts > 1) {
            page = messages.format("browser.teaneko.group", Map.of("page", page, "index", part + 1, "total", parts));
        }
        buttons.put(pageSlot, FoliaMenuButton.named(Material.BOOK, text(page, GOLD)));
        return display(click, fromTable, table, buttons);
    }

    /** 从详情返回时重建原有分类和页码，避免积累历史会话及整页图标。 */
    private FoliaMenuButton back(boolean fromTable) {
        return FoliaMenuButton.named(Material.COMPASS, text(messages.text("browser.teaneko.back.items"), YELLOW))
                .withAction(click -> display(click, fromTable, false, listing.get()));
    }

    /** 工作台的木框属于窗口标题。仅当有包且跨越工作台边界时更换窗口，旧会话不能覆盖新窗口。 */
    private CompletionStage<Void> display(FoliaMenuClick click, boolean fromTable, boolean table,
                                          Map<Integer, FoliaMenuButton> buttons) {
        if (!textured || fromTable == table) {
            return menus.update(click.player(), click.sessionId(), buttons);
        }
        var skin = table ? TABLE : CATALOG;
        return menus.replaceForViewer(click, PERMISSION, viewer -> {
            var title = text(messages.text("browser.teaneko.catalog"));
            return new FoliaMenu(skin.title(title, FoliaMenu.DEFAULT_ROWS, menus.hasMenuResources(viewer)), buttons);
        }).thenApply(ignored -> null);
    }

    /** @return 保留物品名称与模型的查询目标，便于在用途页辨认备选原料 */
    private FoliaMenuButton subjectButton() {
        return FoliaMenuButton.described(subject.icon(items), text(subject.key().asString(), DARK_GRAY));
    }

    /**
     * 有包时由工作台背景绘制完整九宫格。无包时共用一个无提示的玻璃框，配方空格保持空白。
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
        if (!textured) {
            var pane = ItemStack.of(Material.WHITE_STAINED_GLASS_PANE);
            if (!pane.editMeta(meta -> meta.setHideTooltip(true))) {
                throw new IllegalStateException("无法隐藏合成表边框的物品提示。");
            }
            var border = new FoliaMenuButton(pane);
            CRAFTING_FRAME.forEach(slot -> buttons.put(slot, border));
        }
        var output = recipe.outputs().getFirst();
        buttons.put(34, stack(output, output.getAmount(), messages.text("browser.teaneko.output"), GREEN));

        if (recipe.station() == Station.SHAPELESS) {
            int count = recipe.inputs().size();
            int width = count <= 4 && !recipe.requiresWorkbench() ? 2 : 3;
            var hint = width == 2 ? "browser.teaneko.shapeless.small" : "browser.teaneko.shapeless.large";
            buttons.put(5, FoliaMenuButton.named(Material.KNOWLEDGE_BOOK,
                    text(messages.text("browser.teaneko.shapeless"), GREEN),
                    List.of(text(messages.text("browser.teaneko.shapeless.hint"), GRAY),
                            text(messages.text(hint), AQUA))));
            for (int i = 0; i < count; i++) {
                int slot = count == 1 ? 29 : grid(19, width, i);
                buttons.put(slot, ingredient(index, i, 0, true));
            }
            return;
        }
        int input = 0;
        for (int row = 0; row < recipe.shape().size(); row++) {
            String line = recipe.shape().get(row);
            for (int column = 0; column < line.length(); column++) {
                if (line.charAt(column) != ' ') {
                    buttons.put(19 + row * 9 + column, ingredient(index, input++, 0, true));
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
        buttons.put(1, FoliaMenuButton.named(Material.CHEST, text(messages.text("browser.teaneko.input"), AQUA)));
        buttons.put(4, subjectButton());
        var product = messages.text("browser.teaneko.output");
        buttons.put(7, FoliaMenuButton.named(Material.HOPPER, text(product, GREEN)));
        buttons.put(22, station(recipe));
        var inputs = recipe.inputs();
        var outputs = recipe.outputs();
        int start = part * 9;
        for (int i = start; i < Math.min(inputs.size(), start + 9); i++) {
            int slot = inputs.size() == 1 ? 19 : grid(9, 3, i - start);
            buttons.put(slot, ingredient(index, i, part, false));
        }
        for (int i = start; i < Math.min(outputs.size(), start + 9); i++) {
            var output = outputs.get(i);
            int slot = outputs.size() == 1 ? 25 : grid(15, 3, i - start);
            buttons.put(slot, stack(output, output.getAmount(), product, GREEN));
        }
        int parts = Math.ceilDiv(Math.max(inputs.size(), outputs.size()), 9);
        if (part > 0) {
            buttons.put(36, FoliaMenuButton.named(Material.ARROW,
                            text(messages.text("browser.teaneko.previous_group"), YELLOW))
                    .withAction(next -> show(next, index, part - 1, false)));
        }
        if (part + 1 < parts) {
            buttons.put(44, FoliaMenuButton.named(Material.ARROW,
                            text(messages.text("browser.teaneko.next_group"), YELLOW))
                    .withAction(next -> show(next, index, part + 1, false)));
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
     * @param table 进入备选页前是否为工作台版式
     * @return 显示用量和消耗规则的原料图标，存在多个候选时可点击查看
     */
    private FoliaMenuButton ingredient(int index, int input, int part, boolean table) {
        var entry = entries.get(index);
        FoliaIngredient requirement = entry.recipe().inputs().get(input);
        var variants = entry.examples(input);
        int amount = requirement.amount();
        String role;
        if (entry.recipe() instanceof FoliaStationRecipe station && station.station() == Station.SMITHING) {
            role = messages.text(List.of("browser.teaneko.smithing.template", "browser.teaneko.smithing.base",
                    "browser.teaneko.smithing.addition").get(input));
        } else {
            role = messages.text(requirement.consumed() ? "browser.teaneko.consumed" : "browser.teaneko.kept");
        }
        var color = requirement.consumed() ? AQUA : YELLOW;
        if (variants.isEmpty()) {
            return FoliaMenuButton.named(Material.PAPER,
                    text(messages.format("browser.teaneko.custom", Map.of("role", role, "count", amount)), color));
        }
        if (variants.size() == 1) {
            return stack(variants.getFirst(), amount, role, color);
        }
        String description = messages.format("browser.teaneko.choices", Map.of("role", role, "count", variants.size()));
        return stack(variants.getFirst(), amount, description, color).withAction(click -> {
            var previous = FoliaMenuButton.named(Material.COMPASS,
                            text(messages.text("browser.teaneko.back.recipe"), YELLOW))
                    .withAction(next -> show(next, index, part, false));
            var pages = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                    text(messages.text("browser.teaneko.choose"), GOLD), variants,
                    (variant, page) -> stack(variant, amount, role, color), previous);
            return display(click, table, false, pages.page(1));
        });
    }

    /** 数量可能跨越多组，图标限制在合法堆叠范围内，说明始终显示实际数量。 */
    private FoliaMenuButton stack(ItemStack stack, int amount, String role, NamedTextColor color) {
        var hints = new ArrayList<Component>();
        items.keyOf(stack).ifPresent(key -> hints.add(text(key.asString(), DARK_GRAY)));
        hints.add(text(messages.format("browser.teaneko.stack", Map.of("role", role, "count", amount)), color));
        return FoliaMenuButton.described(stack.asQuantity(Math.min(amount, stack.getMaxStackSize())),
                hints.toArray(Component[]::new));
    }

    /** @return 显示工作站、加工范围、烧制参数和唯一标识的说明图标 */
    private FoliaMenuButton station(IFoliaRecipe recipe) {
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
                case SHAPED -> messages.text("browser.teaneko.shaped");
                case SHAPELESS -> messages.text("browser.teaneko.shapeless");
                case SMITHING -> messages.text("browser.teaneko.smithing");
                case STONECUTTER -> messages.text("browser.teaneko.stonecutting");
                default -> messages.format("browser.teaneko.cooking",
                        Map.of("ticks", station.ticks(), "xp", station.experience()));
            };
        } else {
            icon = Material.PISTON;
            label = messages.format("browser.teaneko.machine",
                    Map.of("scope", ((FoliaProcessingRecipe) recipe).scope().asString()));
        }
        return FoliaMenuButton.described(ItemStack.of(icon),
                text(label, GOLD), text(recipe.id().asString(), DARK_GRAY));
    }
}
