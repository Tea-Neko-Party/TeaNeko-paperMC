package org.zexnocs.teaneko.client.jei;

import mezz.jei.api.constants.VanillaTypes;
import mezz.jei.api.gui.builder.IClickableIngredientFactory;
import mezz.jei.api.gui.handlers.IGuiContainerHandler;
import mezz.jei.api.recipe.IFocus;
import mezz.jei.api.recipe.RecipeIngredientRole;
import mezz.jei.api.recipe.advanced.IRecipeManagerPlugin;
import mezz.jei.api.recipe.types.IRecipeType;
import mezz.jei.api.runtime.IClickableIngredient;
import mezz.jei.api.runtime.IJeiRuntime;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.client.jei.TeaIngredients.Entry;
import org.zexnocs.teaneko.client.menu.mixin.IContainerHover;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Registered;
import org.zexnocs.teaneko.view.RecipeCatalog.IItem.Vanilla;
import org.zexnocs.teaneko.view.RecipeCatalog.Rule;
import org.zexnocs.teaneko.view.RecipeCatalog.Station;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static mezz.jei.api.recipe.RecipeIngredientRole.CRAFTING_STATION;
import static mezz.jei.api.recipe.RecipeIngredientRole.INPUT;
import static mezz.jei.api.recipe.RecipeIngredientRole.OUTPUT;

/**
 * JEI 的动态配方查询。注册时不等网络，切换目录时一次替换索引，不向 JEI 永久追加旧配方。
 * 查询和容器悬停都只读当前授权的同一批物品。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class RecipeIndex implements IRecipeManagerPlugin, IGuiContainerHandler<AbstractContainerScreen<?>> {
    static final IRecipeType<Rule> CRAFTING = IRecipeType.create("teaneko", "crafting", Rule.class);
    static final IRecipeType<Rule> PROCESSING = IRecipeType.create("teaneko", "processing", Rule.class);
    private Map<Focus, Map<IRecipeType<?>, List<Rule>>> byFocus = Map.of();
    private Map<IRecipeType<?>, List<Rule>> all = Map.of();
    private Map<String, Rule> rules = Map.of();
    private @Nullable RecipeCatalog catalog;
    final TeaIngredients ingredients = new TeaIngredients();
    boolean displayed;

    /**
     * 先撤去旧查询和侧栏，再一次性发布新目录。JEI 可能复用同键的旧搜索节点，
     * 重新添加后要同步刷新名称、提示与其持有的原料对象。
     *
     * @param runtime 仍在运行的 JEI 实例
     * @param next 已完整校验的目录，撤权或断开时为空
     */
    void replace(IJeiRuntime runtime, @Nullable RecipeCatalog next) {
        var recipes = runtime.getRecipeManager();
        var items = runtime.getIngredientManager();
        clear();
        try {
            recipes.hideRecipeCategory(CRAFTING);
            recipes.hideRecipeCategory(PROCESSING);
        } finally {
            ingredients.withdraw(items);
        }
        if (next == null) {
            return;
        }
        var entries = new LinkedHashMap<String, Entry>();
        for (var item : next.items()) {
            if (item instanceof Registered custom) {
                entries.put(custom.key(), new Entry(custom, 1));
            }
        }
        ingredients.entries = Collections.unmodifiableMap(entries);
        if (!entries.isEmpty()) {
            items.addIngredientsAtRuntime(TeaIngredients.TYPE, ingredients.entries.values());
            items.refreshIngredientsAtRuntime(TeaIngredients.TYPE, ingredients.entries.values());
        }
        publish(next);
        for (var category : all.entrySet()) {
            if (!category.getValue().isEmpty()) {
                recipes.unhideRecipeCategory(category.getKey());
            }
        }
    }

    /**
     * 重复格和同格候选保留原布局，每个焦点只索引一次同一规则。
     * 先准备完整的新映射，最后才让查询和布局使用这份字典。
     */
    private void publish(RecipeCatalog next) {
        var matches = new HashMap<Focus, Map<IRecipeType<?>, List<Rule>>>();
        var declarations = new HashMap<String, Rule>();
        var crafting = new ArrayList<Rule>();
        var processing = new ArrayList<Rule>();
        for (var rule : next.rules()) {
            declarations.put(rule.id(), rule);
            boolean machine = rule.station() == Station.PROCESSING;
            var type = machine ? PROCESSING : CRAFTING;
            (machine ? processing : crafting).add(rule);
            var focuses = new LinkedHashSet<Focus>();
            for (var input : rule.inputs()) {
                for (int item : input.alternatives()) {
                    if (item != RecipeCatalog.UNKNOWN) {
                        focuses.add(new Focus(INPUT, next.items().get(item)));
                    }
                }
            }
            for (var output : rule.outputs()) {
                if (output.item() != RecipeCatalog.UNKNOWN) {
                    focuses.add(new Focus(OUTPUT, next.items().get(output.item())));
                }
            }
            if (!rule.scope().isEmpty()) {
                focuses.add(new Focus(CRAFTING_STATION, ingredients.entries.get(rule.scope()).item()));
            }
            for (var focus : focuses) {
                matches.computeIfAbsent(focus, ignored -> new LinkedHashMap<>())
                        .computeIfAbsent(type, ignored -> new ArrayList<>()).add(rule);
            }
        }
        byFocus = matches;
        rules = declarations;
        all = Map.of(CRAFTING, List.copyOf(crafting), PROCESSING, List.copyOf(processing));
        catalog = next;
    }

    /** 在撤去原料之前使旧焦点和旧布局全部失效。 */
    private void clear() {
        displayed = false;
        catalog = null;
        byFocus = Map.of();
        all = Map.of();
        rules = Map.of();
    }

    /** @return 旧页即使和新服的配方同名，也不能引用新服的字典下标 */
    @Nullable RecipeCatalog catalogFor(Rule rule) {
        return rules.get(rule.id()) == rule ? catalog : null;
    }

    @Override
    public <V> List<IRecipeType<?>> getRecipeTypes(IFocus<V> focus) {
        return List.copyOf(matches(focus).keySet());
    }

    @Override
    public <T, V> List<T> getRecipes(IRecipeType<T> type, IFocus<V> focus) {
        if (type != CRAFTING && type != PROCESSING) {
            return List.of();
        }
        return matches(focus).getOrDefault(type, List.of()).stream().<T>map(type.getRecipeClass()::cast).toList();
    }

    @Override
    public <T> List<T> getRecipes(IRecipeType<T> type) {
        if (type != CRAFTING && type != PROCESSING) {
            return List.of();
        }
        return all.getOrDefault(type, List.of()).stream().<T>map(type.getRecipeClass()::cast).toList();
    }

    /** 历史引用只查当前字典。失效的实时焦点与带项目身份的实物都不能回退到原版载体。 */
    private Map<IRecipeType<?>, List<Rule>> matches(IFocus<?> focus) {
        if (catalog == null) {
            return Map.of();
        }
        var typed = focus.getTypedValue();
        IItem item;
        if (typed.getType() == TeaIngredients.TYPE && typed.getIngredient() instanceof Entry entry) {
            item = ingredients.resolve(entry);
            if (item == null) {
                return Map.of();
            }
        } else if (typed.getType() == VanillaTypes.ITEM_STACK && typed.getIngredient() instanceof ItemStack stack
                && ingredients.identify(stack) instanceof Vanilla vanilla) {
            item = vanilla;
        } else {
            return Map.of();
        }
        return byFocus.getOrDefault(new Focus(focus.getRole(), item), Map.of());
    }

    /** 只给原版当前悬停的实物提供专属焦点，其他物品继续由 JEI 处理。 */
    @Override
    public Optional<? extends IClickableIngredient<?>> getClickableIngredientUnderMouse(
            IClickableIngredientFactory factory, AbstractContainerScreen<?> screen, double mouseX, double mouseY) {
        if (catalog == null || !(screen instanceof IContainerHover hover)) {
            return Optional.empty();
        }
        var slot = hover.teaneko$hoveredSlot();
        if (slot == null || !slot.isActive()) {
            return Optional.empty();
        }
        int x = hover.teaneko$left() + slot.x;
        int y = hover.teaneko$top() + slot.y;
        if (mouseX < x || mouseX >= x + 16 || mouseY < y || mouseY >= y + 16) {
            return Optional.empty();
        }
        if (!(ingredients.identify(slot.getItem()) instanceof Registered item)) {
            return Optional.empty();
        }
        var entry = ingredients.entries.get(item.key());
        return factory.createBuilder(TeaIngredients.TYPE, entry).buildWithArea(x, y, 16, 16);
    }

    /**
     * 输入、产物与工作站分别查询，同一物品可以有不同角色。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Focus(RecipeIngredientRole role, IItem item) {
    }
}
