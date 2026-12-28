package org.zexnocs.teaneko.client.jei;

import mezz.jei.api.gui.builder.IRecipeLayoutBuilder;
import mezz.jei.api.gui.builder.IRecipeSlotBuilder;
import mezz.jei.api.gui.drawable.IDrawable;
import mezz.jei.api.gui.ingredient.IRecipeSlotsView;
import mezz.jei.api.gui.widgets.IRecipeExtrasBuilder;
import mezz.jei.api.helpers.IGuiHelper;
import mezz.jei.api.recipe.IFocusGroup;
import mezz.jei.api.recipe.category.IRecipeCategory;
import mezz.jei.api.recipe.types.IRecipeType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Vanilla;
import org.zexnocs.teaneko.view.RecipeCatalog.Rule;
import org.zexnocs.teaneko.view.RecipeCatalog.Station;

import java.util.List;

import static mezz.jei.api.recipe.RecipeIngredientRole.CRAFTING_STATION;
import static mezz.jei.api.recipe.RecipeIngredientRole.INPUT;
import static mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT;
import static org.zexnocs.teaneko.client.jei.RecipeText.label;

/**
 * 将当前目录中的一条声明绘成 JEI 的只读配方。候选共享一个槽位，机器只作为工作站焦点。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class RecipeCategory implements IRecipeCategory<Rule> {
    private static final List<String> SMITHING_ROLES = List.of("template", "base", "addition");

    private final RecipeIndex index;
    private final IRecipeType<Rule> type;
    private final Component title;
    private final IDrawable icon;
    private final IDrawable cell;

    RecipeCategory(RecipeIndex index, IRecipeType<Rule> type, IGuiHelper gui) {
        this.index = index;
        this.type = type;
        boolean processing = type == RecipeIndex.PROCESSING;
        title = Component.literal(label(processing ? "category.processing" : "category.crafting"));
        icon = gui.createDrawableItemLike(processing ? Items.GRINDSTONE : Items.CRAFTING_TABLE);
        cell = gui.getSlotDrawable();
    }

    @Override
    public IRecipeType<Rule> getRecipeType() {
        return type;
    }

    @Override
    public Component getTitle() {
        return title;
    }

    @Override
    public IDrawable getIcon() {
        return icon;
    }

    @Override
    public int getWidth() {
        return 166;
    }

    @Override
    public int getHeight() {
        return 74;
    }

    /** 整页书签会在撤权后继续绘制已缓存的原版槽，动态目录不提供这种书签。 */
    @Override
    public @Nullable Identifier getIdentifier(Rule rule) {
        return null;
    }

    /** 高级提示和复制来源仍使用当前服的实际声明。 */
    @Override
    public List<Identifier> getSourceRecipeIds(Rule rule) {
        return index.catalogFor(rule) == null ? List.of() : List.of(Identifier.parse(rule.id()));
    }

    /** 背包只有两行两列，未强制工作台的配方也要能实际摆下。 */
    private static int gridSize(Rule rule) {
        if (rule.requiresWorkbench()) {
            return 3;
        }
        return switch (rule.station()) {
            case SHAPED -> rule.shape().size() <= 2 && rule.shape().getFirst().length() <= 2 ? 2 : 3;
            case SHAPELESS -> rule.inputs().size() <= 4 ? 2 : 3;
            default -> 3;
        };
    }

    /** 有序图案逐行扫描，空白留在原位。其他工作站保持服务端给出的独立格序。 */
    @Override
    public void setRecipe(IRecipeLayoutBuilder builder, Rule rule, IFocusGroup focuses) {
        var catalog = index.catalogFor(rule);
        if (catalog == null) {
            return;
        }
        int side = gridSize(rule);
        int inset = side == 2 ? 9 : 0;
        boolean crafting = rule.station() == Station.SHAPED || rule.station() == Station.SHAPELESS;
        // 单料加工、烧制和切石的输入与产出对齐，机器格保留在箭头上方。
        boolean single = !crafting && rule.inputs().size() == 1;
        int position = 0;
        for (int i = 0; i < rule.inputs().size(); i++) {
            var input = rule.inputs().get(i);
            if (rule.station() == Station.SHAPED) {
                while (position % side >= rule.shape().getFirst().length()
                        || rule.shape().get(position / side).charAt(position % side) == ' ') {
                    position++;
                }
            }
            int x = single ? 26 : 8 + inset + 18 * (position % side);
            int y = single ? 36 : 18 + inset + 18 * (position / side);
            var slot = builder.addInputSlot(x, y);
            position++;
            if (!crafting && rule.inputs().size() <= 9) {
                slot.setStandardSlotBackground();
            }
            for (int item : input.alternatives()) {
                add(slot, catalog, item, input.amount());
            }
            int ordinal = i;
            slot.addRichTooltipCallback((view, tooltip) -> {
                if (input.amount() > 1) {
                    tooltip.add(Component.literal(label("amount").replace("{amount}", Integer.toString(input.amount()))));
                }
                if (rule.station() == Station.SMITHING) {
                    tooltip.add(Component.literal(label(SMITHING_ROLES.get(ordinal))));
                }
                if (input.alternatives().size() > 1) {
                    tooltip.add(Component.literal(label("choice")
                            .replace("{count}", Integer.toString(input.alternatives().size()))));
                }
                if (!input.consumed()) {
                    tooltip.add(Component.literal(label("retained")));
                }
            });
        }
        if (!rule.scope().isEmpty()) {
            builder.addSlot(CRAFTING_STATION, 75, 18).setStandardSlotBackground()
                    .add(TeaIngredients.TYPE, index.ingredients.entries.get(rule.scope()))
                    .addRichTooltipCallback((view, tooltip) -> tooltip.add(Component.literal(label("machine"))));
        }
        for (int i = 0; i < rule.outputs().size(); i++) {
            var output = rule.outputs().get(i);
            IRecipeSlotBuilder slot;
            if (rule.outputs().size() == 1) {
                slot = builder.addOutputSlot(124, 36).setOutputSlotBackground();
            } else {
                slot = builder.addOutputSlot(106 + 18 * (i % 3), 18 + 18 * (i / 3));
                if (rule.outputs().size() <= 9) {
                    slot.setStandardSlotBackground();
                }
            }
            add(slot, catalog, output.item(), output.amount());
            if (output.amount() > 1) {
                slot.addRichTooltipCallback((view, tooltip) -> tooltip.add(Component.literal(label("amount")
                        .replace("{amount}", Integer.toString(output.amount())))));
            }
            if (rule.ticks() > 0) {
                slot.addRichTooltipCallback((view, tooltip) -> tooltip.add(Component.literal(label("smelting")
                        .replace("{ticks}", Integer.toString(rule.ticks()))
                        .replace("{experience}", Float.toString(rule.experience())))));
            }
        }
    }

    /** 原版缺项仍占一格并保留用量，不用默认注册表返回的空气或同材质登记物代替。 */
    private static void add(IRecipeSlotBuilder slot, RecipeCatalog catalog, int id, int amount) {
        var item = id == RecipeCatalog.UNKNOWN ? null : catalog.items().get(id);
        if (item instanceof Vanilla vanilla) {
            var material = BuiltInRegistries.ITEM.getOptional(Identifier.parse(vanilla.material()));
            if (material.isPresent() && material.get() != Items.AIR) {
                slot.add(new ItemStack(material.get(), amount));
                return;
            }
        }
        slot.add(TeaIngredients.TYPE, new TeaIngredients.Entry(item, amount));
    }

    /** 加工配方超过九格时使用 JEI 自带的滚动网格，输入与产出分开滚动。 */
    @Override
    public void createRecipeExtras(IRecipeExtrasBuilder builder, Rule rule, IFocusGroup focuses) {
        if (index.catalogFor(rule) == null) {
            return;
        }
        builder.addRecipeArrowWidget().setPosition(71, 38);
        if (rule.inputs().size() > 9) {
            builder.addScrollGridWidget(builder.getRecipeSlots().getSlots(INPUT), 3, 3).setPosition(1, 17);
        }
        if (rule.outputs().size() > 9) {
            builder.addScrollGridWidget(builder.getRecipeSlots().getSlots(OUTPUT), 3, 3).setPosition(99, 17);
        }
    }

    /** 工作站名称取自机器登记名或游戏翻译，合成同时说明摆位和工作台限制。 */
    @Override
    public void draw(Rule rule, IRecipeSlotsView slots, GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
        if (index.catalogFor(rule) == null) {
            return;
        }
        index.displayed = true;
        var font = Minecraft.getInstance().font;
        var name = switch (rule.station()) {
            case SHAPED -> Component.literal(label("shaped"));
            case SHAPELESS -> Component.literal(label("shapeless"));
            case PROCESSING -> Component.literal(rule.scope().isEmpty() ? label("processing")
                    : index.ingredients.getDisplayName(index.ingredients.entries.get(rule.scope())));
            case FURNACE -> Items.FURNACE.getDefaultInstance().getHoverName();
            case BLAST_FURNACE -> Items.BLAST_FURNACE.getDefaultInstance().getHoverName();
            case SMOKER -> Items.SMOKER.getDefaultInstance().getHoverName();
            case CAMPFIRE -> Items.CAMPFIRE.getDefaultInstance().getHoverName();
            case STONECUTTER -> Items.STONECUTTER.getDefaultInstance().getHoverName();
            case SMITHING -> Items.SMITHING_TABLE.getDefaultInstance().getHoverName();
        };
        graphics.text(font, font.plainSubstrByWidth(name.getString(), getWidth() - 4), 2, 3, 0xFF404040, false);
        if (rule.station() == Station.SHAPED || rule.station() == Station.SHAPELESS) {
            int side = gridSize(rule);
            int inset = side == 2 ? 9 : 0;
            for (int y = 0; y < side; y++) {
                for (int x = 0; x < side; x++) {
                    cell.draw(graphics, 7 + inset + x * 18, 17 + inset + y * 18);
                }
            }
            var hint = label(side == 3 ? "workbench" : "inventory");
            graphics.text(font, hint, getWidth() - font.width(hint) - 2, 3, 0xFF285F55, false);
        }
    }
}
