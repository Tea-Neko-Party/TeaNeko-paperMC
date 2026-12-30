package org.zexnocs.teaneko.mc.feature.itembrowser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaLargeChestMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuClick;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuSession;
import org.zexnocs.teaneko.mc.core.menu.FoliaPagedMenu;
import org.zexnocs.teaneko.mc.core.menu.api.FoliaMenuSkin;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeEntry;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredient;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.Station;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem.Registered;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.*;

/**
 * 物品的配方与用途详情。工作台使用带边框的合成表，机器可分别翻阅配方和原料产物分组。
 * 追查制作方式时只记录来源位置，按需重建详情和备选，不保留历史窗口、图标或玩家。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.1.0
 * @version MC-1.14.0
 */
record FoliaRecipePages(FoliaMenuService menus, IFoliaItemRegistry items, FoliaRecipeService recipes,
                        FoliaMessages messages, boolean textured,
                        FoliaLargeChestMenu<NamespacedKey> listing, int sourcePage) {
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
     * @param page 要恢复的查询和页内位置
     * @param fromTable 点击来自工作台版式，决定是否需要切换背景
     * @return 本次窗口更新完成的阶段
     */
    CompletionStage<Void> show(FoliaMenuClick click, Page page, boolean fromTable) {
        var buttons = new HashMap<Integer, FoliaMenuButton>();
        var listing = recipes.browse(page.subject);
        var entries = page.usage ? listing.using() : listing.producing();
        String label = messages.text(page.usage ? "browser.teaneko.uses" : "browser.teaneko.craft");
        if (entries.isEmpty()) {
            buttons.put(4, subjectButton(page, false));
            buttons.put(22, FoliaMenuButton.named(Material.BARRIER,
                    text(messages.format("browser.teaneko.none", Map.of("kind", label)), GRAY)));
            buttons.put(47, back(page, false));
            return display(click, fromTable, false, buttons);
        }

        var entry = entries.get(page.index);
        if (page.choices != null) {
            return showChoices(click, page, entry, page.choices, fromTable);
        }
        var recipe = entry.recipe();
        int previousSlot;
        int pageSlot;
        int parts;
        boolean table;
        if (recipe instanceof FoliaStationRecipe station
                && (station.station() == Station.SHAPED || station.station() == Station.SHAPELESS)) {
            table = true;
            showCrafting(buttons, station, entry, page);
            buttons.put(50, back(page, true));
            previousSlot = 51;
            pageSlot = 52;
            parts = 1;
        } else {
            table = false;
            parts = showProcessing(buttons, entry, page);
            buttons.put(47, back(page, false));
            previousSlot = 45;
            pageSlot = 49;
        }

        if (page.index > 0) {
            buttons.put(previousSlot, FoliaMenuButton.named(Material.ARROW,
                            text(messages.text("browser.teaneko.previous"), GREEN))
                    .withAction(next -> show(next, page.move(page.index - 1, 0), table)));
        }
        if (page.index + 1 < entries.size()) {
            buttons.put(53, FoliaMenuButton.named(Material.ARROW, text(messages.text("browser.teaneko.next"), GREEN))
                    .withAction(next -> show(next, page.move(page.index + 1, 0), table)));
        }
        String indicator = messages.format("browser.teaneko.page",
                Map.of("kind", label, "index", page.index + 1, "total", entries.size()));
        if (parts > 1) {
            indicator = messages.format("browser.teaneko.group",
                    Map.of("page", indicator, "index", page.part + 1, "total", parts));
        }
        buttons.put(pageSlot, FoliaMenuButton.named(Material.BOOK, text(indicator, GOLD)));
        return display(click, fromTable, table, buttons);
    }

    /** 先恢复最近一次追查的入口，只有最初的查询才返回物品列表。 */
    private FoliaMenuButton back(Page page, boolean fromTable) {
        var previous = page.previous;
        if (previous == null) {
            return FoliaMenuButton.named(Material.COMPASS, text(messages.text("browser.teaneko.back.items"), YELLOW))
                    .withAction(click -> {
                        if (textured && fromTable) {
                            return replace(click, CATALOG, Map.of())
                                    .thenCompose(session -> listing.show(session, sourcePage));
                        }
                        return listing.show(click, sourcePage);
                    });
        }
        String label = previous.choices != null ? "browser.teaneko.back.choices"
                : previous.usage ? "browser.teaneko.back.uses" : "browser.teaneko.back.recipe";
        return FoliaMenuButton.named(Material.COMPASS, text(messages.text(label), YELLOW))
                .withAction(click -> show(click, previous, fromTable));
    }

    /** 工作台的木框属于窗口标题。仅当有包且跨越工作台边界时更换窗口，旧会话不能覆盖新窗口。 */
    private CompletionStage<Void> display(FoliaMenuClick click, boolean fromTable, boolean table,
                                          Map<Integer, FoliaMenuButton> buttons) {
        if (!textured || fromTable == table) {
            return menus.update(click.player(), click.sessionId(), buttons);
        }
        return replace(click, table ? TABLE : CATALOG, buttons).thenApply(ignored -> null);
    }

    /** 更换底图后由新会话接管，列表需等窗口建立后才能重新协商增强显示。 */
    private CompletionStage<FoliaMenuSession> replace(FoliaMenuClick click, FoliaMenuSkin skin,
                                                       Map<Integer, FoliaMenuButton> buttons) {
        return menus.replaceForViewer(click, PERMISSION, viewer -> {
            var title = text(messages.text("browser.teaneko.catalog"));
            return new FoliaMenu(skin.title(title, FoliaMenu.DEFAULT_ROWS, menus.hasMenuResources(viewer)), buttons);
        });
    }

    /** @return 保留物品名称与模型的查询目标，便于在用途页辨认备选原料 */
    private FoliaMenuButton subjectButton(Page page, boolean table) {
        return icon(page.subject.icon(items), page.subject.key(), page, table);
    }

    /**
     * 有包时由工作台背景绘制完整九宫格。无包时共用一个无提示的玻璃框，配方空格保持空白。
     *
     * @param buttons 当前会话的布局
     * @param recipe 单次产出一堆物品的工作台配方
     * @param entry 包含已验证的原料样品的索引条目
     * @param page 进入材料或产物详情前的位置
     * @throws IllegalStateException 无法隐藏玻璃板提示
     */
    private void showCrafting(Map<Integer, FoliaMenuButton> buttons, FoliaStationRecipe recipe, FoliaRecipeEntry entry,
                              Page page) {
        if (page.usage) {
            buttons.put(0, subjectButton(page, true));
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
        buttons.put(34, stack(output, output.getAmount(), messages.text("browser.teaneko.output"), GREEN, page, true));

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
                buttons.put(slot, ingredient(entry, i, page, true));
            }
            return;
        }
        int input = 0;
        for (int row = 0; row < recipe.shape().size(); row++) {
            String line = recipe.shape().get(row);
            for (int column = 0; column < line.length(); column++) {
                if (line.charAt(column) != ' ') {
                    buttons.put(19 + row * 9 + column, ingredient(entry, input++, page, true));
                }
            }
        }
    }

    /**
     * 其他工作站与机器按左右两组九宫格展示，原料和产物同时切换到同一组。
     *
     * @param buttons 当前会话的布局
     * @param entry 当前加工配方和已验证的原料样品
     * @param page 进入材料或产物详情前的位置
     * @return 原料与产物所需的总组数
     */
    private int showProcessing(Map<Integer, FoliaMenuButton> buttons, FoliaRecipeEntry entry, Page page) {
        var recipe = entry.recipe();
        buttons.put(1, FoliaMenuButton.named(Material.CHEST, text(messages.text("browser.teaneko.input"), AQUA)));
        buttons.put(4, subjectButton(page, false));
        var product = messages.text("browser.teaneko.output");
        buttons.put(7, FoliaMenuButton.named(Material.HOPPER, text(product, GREEN)));
        buttons.put(22, station(recipe));
        var inputs = recipe.inputs();
        var outputs = recipe.outputs();
        int start = page.part * 9;
        for (int i = start; i < Math.min(inputs.size(), start + 9); i++) {
            int slot = inputs.size() == 1 ? 19 : grid(9, 3, i - start);
            buttons.put(slot, ingredient(entry, i, page, false));
        }
        for (int i = start; i < Math.min(outputs.size(), start + 9); i++) {
            var output = outputs.get(i);
            int slot = outputs.size() == 1 ? 25 : grid(15, 3, i - start);
            buttons.put(slot, stack(output, output.getAmount(), product, GREEN, page, false));
        }
        int parts = Math.ceilDiv(Math.max(inputs.size(), outputs.size()), 9);
        if (page.part > 0) {
            buttons.put(36, FoliaMenuButton.named(Material.ARROW,
                            text(messages.text("browser.teaneko.previous_group"), YELLOW))
                    .withAction(next -> show(next, page.move(page.index, page.part - 1), false)));
        }
        if (page.part + 1 < parts) {
            buttons.put(44, FoliaMenuButton.named(Material.ARROW,
                            text(messages.text("browser.teaneko.next_group"), YELLOW))
                    .withAction(next -> show(next, page.move(page.index, page.part + 1), false)));
        }
        return parts;
    }

    /** @return 从指定左上角开始，按给定列数换行的箱子槽位 */
    private static int grid(int origin, int width, int index) {
        return origin + index / width * 9 + index % width;
    }

    /** 备选原料沿用配方中的消耗规则与锻造位置。 */
    private String role(FoliaRecipeEntry entry, int input, FoliaIngredient requirement) {
        if (entry.recipe() instanceof FoliaStationRecipe station && station.station() == Station.SMITHING) {
            return messages.text(List.of("browser.teaneko.smithing.template", "browser.teaneko.smithing.base",
                    "browser.teaneko.smithing.addition").get(input));
        }
        return messages.text(requirement.consumed() ? "browser.teaneko.consumed" : "browser.teaneko.kept");
    }

    /** 多种原料先看候选清单，不能将第一个示例误作唯一的查询目标。 */
    private FoliaMenuButton ingredient(FoliaRecipeEntry entry, int input, Page page, boolean table) {
        var requirement = entry.recipe().inputs().get(input);
        var variants = entry.examples(input);
        int amount = requirement.amount();
        String role = role(entry, input, requirement);
        var color = requirement.consumed() ? AQUA : YELLOW;
        if (variants.isEmpty()) {
            return FoliaMenuButton.named(Material.PAPER,
                    text(messages.format("browser.teaneko.custom", Map.of("role", role, "count", amount)), color));
        }
        if (variants.size() == 1) {
            return stack(variants.getFirst(), amount, role, color, page, table);
        }
        String description = messages.format("browser.teaneko.choices", Map.of("role", role, "count", variants.size()));
        return stack(variants.getFirst(), amount, description, color, null, table)
                .withAction(click -> show(click, page.choose(input, 1), table));
    }

    /** 恢复备选所在页，翻页时替换位置，指南针始终回到打开该组候选的配方。 */
    private CompletionStage<Void> showChoices(FoliaMenuClick click, Page page, FoliaRecipeEntry entry,
                                              Choices choices, boolean fromTable) {
        var requirement = entry.recipe().inputs().get(choices.input);
        var role = role(entry, choices.input, requirement);
        var color = requirement.consumed() ? AQUA : YELLOW;
        var previous = FoliaMenuButton.named(Material.COMPASS, text(messages.text(
                        page.usage ? "browser.teaneko.back.uses" : "browser.teaneko.back.recipe"), YELLOW))
                .withAction(next -> show(next, page.move(page.index, page.part), false));
        var pages = new FoliaPagedMenu<>(menus, FoliaMenu.DEFAULT_ROWS,
                text(messages.text("browser.teaneko.choose"), GOLD), entry.examples(choices.input),
                (variant, number) -> stack(variant, requirement.amount(), role, color, page, false), previous);
        return display(click, fromTable, false, pages.page(choices.number,
                (next, number) -> show(next, page.choose(choices.input, number), false)));
    }

    /** 从真实样品取身份，再限制图标数量。说明保留可能跨越多组的实际用量。 */
    private FoliaMenuButton stack(ItemStack stack, int amount, String role, NamedTextColor color,
                                  @Nullable Page source, boolean table) {
        var key = items.keyOf(stack).orElse(null);
        var hint = text(messages.format("browser.teaneko.stack", Map.of("role", role, "count", amount)), color);
        return icon(stack.asQuantity(Math.min(amount, stack.getMaxStackSize())), key, source, table, hint);
    }

    /**
     * 只允许公开图鉴身份继续查制作。非公开样品保留槽位与用量，隐藏模型、名称及注册键。
     *
     * @param item 当前图标副本
     * @param key 登记项或原样品身份，普通材料为空
     * @param source 查询来源，须先选定候选时为空
     * @param table 当前是否使用工作台版式
     * @param details 原料或产物的用量说明
     * @return 只读图标或追查制作的入口
     */
    private FoliaMenuButton icon(ItemStack item, @Nullable NamespacedKey key, @Nullable Page source, boolean table,
                                 Component... details) {
        if (key == null) {
            return FoliaMenuButton.described(item, details);
        }
        if (!items.recipeCategories().containsKey(key)) {
            return FoliaMenuButton.named(Material.PAPER, text(messages.text("browser.teaneko.unlisted"), GRAY),
                    List.of(details));
        }
        var hints = new ArrayList<Component>();
        hints.add(text(key.asString(), DARK_GRAY));
        hints.addAll(List.of(details));
        if (source == null || !source.canFollow(key)) {
            return FoliaMenuButton.described(item, hints.toArray(Component[]::new));
        }
        hints.add(text(messages.text("browser.teaneko.follow"), GREEN));
        return FoliaMenuButton.described(item, hints.toArray(Component[]::new))
                .withAction(click -> show(click, new Page(new Registered(key), false, source), table));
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
            var scope = ((FoliaProcessingRecipe) recipe).scope();
            var name = items.recipeNames().get(scope);
            var id = text(recipe.id().asString(), DARK_GRAY);
            if (!"machines".equals(items.recipeCategories().get(scope)) || !items.keys().contains(scope)
                    || name == null || name.isBlank() || scope.asString().equals(name)) {
                return FoliaMenuButton.named(Material.PISTON,
                        text(messages.text("browser.teaneko.machine.generic"), GOLD), List.of(id));
            }
            // 只替换设备样品的标题和说明，菜单仍按实物身份选择有包或无包模型。
            var machine = new Registered(scope).icon(items);
            var title = messages.format("browser.teaneko.machine", Map.of("scope", name));
            if (!machine.editMeta(meta -> {
                meta.itemName(text(title, GOLD));
                meta.lore(List.of(id));
            })) {
                throw new IllegalStateException("无法写入加工设备图鉴说明：" + scope);
            }
            return new FoliaMenuButton(machine);
        }
        return FoliaMenuButton.described(ItemStack.of(icon),
                text(label, GOLD), text(recipe.id().asString(), DARK_GRAY));
    }

    /**
     * 一次查询的只读位置。配方和分组从零开始，翻页及进入备选均不增加查询深度。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Page(Registered subject, boolean usage, int index, int part, @Nullable Page previous,
                @Nullable Choices choices) {
        private static final int MAX_DEPTH = 16;

        Page(Registered subject, boolean usage, @Nullable Page previous) {
            this(subject, usage, 0, 0, previous, null);
        }

        private Page move(int index, int part) {
            return new Page(subject, usage, index, part, previous, null);
        }

        private Page choose(int input, int number) {
            return new Page(subject, usage, index, part, previous, new Choices(input, number));
        }

        /** 同一物品允许从用途转到制作。已经在链上的制作目标和超过上限的入口只展示说明。 */
        private boolean canFollow(NamespacedKey key) {
            int depth = 0;
            for (Page page = this; page != null; page = page.previous) {
                if (++depth >= MAX_DEPTH || (!page.usage && page.subject.key().equals(key))) {
                    return false;
                }
            }
            return true;
        }
    }

    /**
     * 备选清单位置，原料序号跳过图案空格，候选页码从一开始。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Choices(int input, int number) {
    }
}
