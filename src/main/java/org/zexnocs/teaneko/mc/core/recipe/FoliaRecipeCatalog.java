package org.zexnocs.teaneko.mc.core.recipe;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry.RecipeIcon;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem.Registered;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalog.Input;
import org.zexnocs.teaneko.view.RecipeCatalog.Output;
import org.zexnocs.teaneko.view.RecipeCatalog.Rule;
import org.zexnocs.teaneko.view.RecipeCatalog.Station;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;

/**
 * 与图鉴索引同次编译的公开配方投影。只保留登记身份和展示字段，不持有库存、样品或匹配器。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class FoliaRecipeCatalog {
    private final List<RecipeCatalog.IItem> dictionary = new ArrayList<>();
    private final List<Rule> rules = new ArrayList<>();
    private final Map<IFoliaRecipeItem, Integer> indices = new HashMap<>();
    private final Set<NamespacedKey> registered;

    /** 先按稳定键放入全部公开登记物品。普通材料随后按有序配方中的首次出现顺序加入。 */
    FoliaRecipeCatalog(Map<NamespacedKey, RecipeIcon> icons, Set<NamespacedKey> registered) {
        this.registered = registered;
        icons.keySet().stream().sorted(Comparator.comparing(NamespacedKey::asString)).forEach(key -> {
            var icon = icons.get(key);
            indices.put(new Registered(key), dictionary.size());
            dictionary.add(new RecipeCatalog.IItem.Registered(key.asString(), icon.version(),
                    icon.material().asString(), icon.name(), optional(icon.model()), optional(icon.fallback())));
        });
    }

    /**
     * 仅公开物品的做法和用途会进入目录。机器作为制作地点参与反查，不占原料格。
     *
     * @return 此声明是否已纳入公开目录，游戏内图鉴使用相同的判定结果
     */
    boolean collect(FoliaRecipeEntry entry, Set<IFoliaRecipeItem> uses, List<IFoliaRecipeItem> products,
                    List<ItemStack> results) {
        var recipe = entry.recipe();
        if (Stream.concat(uses.stream(), products.stream())
                .noneMatch(key -> key instanceof Registered && indices.containsKey(key))) {
            return false;
        }
        // 内部物品有时与配方共用同一键。这种情况连配方标识都不能借公开原料泄漏。
        if (isPrivate(recipe.id())
                || recipe instanceof FoliaProcessingRecipe processing && isPrivate(processing.scope())) {
            return false;
        }
        var inputs = new ArrayList<Input>();
        for (int i = 0; i < recipe.inputs().size(); i++) {
            var input = recipe.inputs().get(i);
            var alternatives = entry.alternatives(i).stream().map(this::index).distinct().toList();
            inputs.add(new Input(input.amount(), input.consumed(),
                    alternatives.isEmpty() ? List.of(RecipeCatalog.UNKNOWN) : alternatives));
        }
        var outputs = new ArrayList<Output>();
        for (int i = 0; i < products.size(); i++) {
            outputs.add(new Output(index(products.get(i)), results.get(i).getAmount()));
        }
        String id = recipe.id().asString();
        if (recipe instanceof FoliaStationRecipe station) {
            rules.add(new Rule(id, Station.valueOf(station.station().name()), "", station.shape(),
                    station.requiresWorkbench(), inputs, outputs, station.ticks(), station.experience()));
        } else {
            var scope = ((FoliaProcessingRecipe) recipe).scope();
            String machine = indices.containsKey(new Registered(scope)) ? scope.asString() : "";
            rules.add(new Rule(id, Station.PROCESSING, machine, List.of(), false, inputs, outputs, 0, 0));
        }
        return true;
    }

    /** 未绑定物品的普通声明与注册过但不公开的机器必须区分。 */
    private boolean isPrivate(NamespacedKey key) {
        return registered.contains(key) && !indices.containsKey(new Registered(key));
    }

    /** 隐藏的登记物品只能显示匿名占位，绝不降格为可反查的原版载体。 */
    private int index(IFoliaRecipeItem item) {
        if (item instanceof Registered) {
            return indices.getOrDefault(item, RecipeCatalog.UNKNOWN);
        }
        return indices.computeIfAbsent(item, vanilla -> {
            dictionary.add(new RecipeCatalog.IItem.Vanilla(vanilla.key().asString()));
            return dictionary.size() - 1;
        });
    }

    private static String optional(@Nullable NamespacedKey key) {
        return key == null ? "" : key.asString();
    }

    /** 结束本轮编译并与所有可变容器脱离。 */
    RecipeCatalog snapshot() {
        return new RecipeCatalog(dictionary, rules);
    }
}
