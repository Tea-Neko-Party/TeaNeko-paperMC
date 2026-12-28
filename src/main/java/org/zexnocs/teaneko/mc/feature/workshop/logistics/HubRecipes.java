package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeEntry;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.HubPatterns.Pattern;
import org.zexnocs.teaneko.view.RecipeCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 在玩家实体域交叉核对公开目录与工作站原声明。仅向样板和库存操作交出不可变的单件样品。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
@Service
final class HubRecipes {
    private final FoliaRecipeService recipes;

    HubRecipes(FoliaRecipeService recipes) {
        this.recipes = recipes;
    }

    /** @return 按公开目录和原料示例的顺序列出每种具体做法，一次只展开一个可替代格 */
    List<Pattern> choices() {
        var catalog = recipes.catalog();
        var entries = recipes.entries();
        var choices = new ArrayList<Pattern>();
        for (var rule : catalog.rules()) {
            var source = resolve(rule, entries);
            if (source == null) {
                continue;
            }
            var output = StackSample.of(source.output());
            var inputs = source.inputs().stream()
                    .map(slot -> slot.stream().map(StackSample::of).toList()).toList();
            for (int i = 0; i < source.variants(); i++) {
                var selected = new ArrayList<StackSample>(inputs.size());
                for (var slot : inputs) {
                    selected.add(slot.size() == 1 ? slot.getFirst() : slot.get(i));
                }
                choices.add(new Pattern(rule.id(), source.version(), selected, output, source.output().getAmount()));
            }
        }
        // 两个索引由同一快照发布；读取期间重载时不能把旧公开资格交给同名的新声明。
        return recipes.catalog() == catalog ? List.copyOf(choices) : List.of();
    }

    /**
     * @param pattern 原登记的具体做法
     * @param actualInputs 按原格顺序还原的实仓样品，仅查有效性时使用登记样品
     * @return 许可、版本和产物仍相同，且每格实物符合原条件并与登记选择可合堆
     */
    boolean permits(Pattern pattern, List<StackSample> actualInputs) {
        if (actualInputs.size() != pattern.inputs().size()) {
            return false;
        }
        var catalog = recipes.catalog();
        for (var rule : catalog.rules()) {
            if (!rule.id().equals(pattern.recipeId())) {
                continue;
            }
            var source = resolve(rule, recipes.entries());
            if (source == null || source.version() != pattern.version() || source.inputs().size() != actualInputs.size()
                    || source.output().getAmount() != pattern.amount()
                    || !same(source.output(), restore(pattern.output()))) {
                return false;
            }
            for (int i = 0; i < actualInputs.size(); i++) {
                var sample = actualInputs.get(i);
                var actual = restore(sample);
                var selected = pattern.inputs().get(i);
                if (actual == null || (sample != selected && !same(actual, restore(selected)))
                        || source.inputs().get(i).stream().noneMatch(example -> same(actual, example))
                        || !source.entry().matches(i, actual)) {
                    return false;
                }
            }
            return recipes.catalog() == catalog;
        }
        return false;
    }

    /** 样品解码会检查存档上限是否仍然有效，完整组件另按服务端的合堆规则比较。 */
    private static boolean same(ItemStack item, @Nullable ItemStack other) {
        return other != null && item.getMaxStackSize() == other.getMaxStackSize() && item.isSimilar(other);
    }

    /** 旧物品数据可能已无法被当前服务端解码。仅将该样板判为失效，保留按登记号撤销的入口。 */
    private static @Nullable ItemStack restore(StackSample sample) {
        try {
            return sample.item(1);
        } catch (RuntimeException unreadable) {
            return null;
        }
    }

    /** 匿名占位即使只是一种备选也拒绝整条做法，避免通过原图泄漏未公开物品。 */
    private static @Nullable Source resolve(RecipeCatalog.Rule rule, Map<NamespacedKey, FoliaRecipeEntry> entries) {
        if (rule.station() != RecipeCatalog.Station.SHAPELESS || rule.requiresWorkbench()
                || rule.outputs().size() != 1 || rule.outputs().getFirst().item() == RecipeCatalog.UNKNOWN
                || rule.inputs().stream().anyMatch(input -> !input.consumed() || input.amount() != 1
                        || input.alternatives().contains(RecipeCatalog.UNKNOWN))) {
            return null;
        }
        var entry = entries.get(NamespacedKey.fromString(rule.id()));
        if (entry == null || !(entry.recipe() instanceof FoliaStationRecipe station)
                || station.station() != FoliaStationRecipe.Station.SHAPELESS || station.requiresWorkbench()
                || station.patternVersion() < 1) {
            return null;
        }
        var output = station.outputs().getFirst();
        if (output.getMaxStackSize() < 2) {
            return null;
        }
        var inputs = new ArrayList<List<ItemStack>>();
        int variants = 1;
        for (int i = 0; i < station.inputs().size(); i++) {
            var examples = entry.examples(i);
            if (examples.size() > 1 && variants > 1
                    || examples.stream().anyMatch(item -> item.getMaxStackSize() < 2)) {
                return null;
            }
            variants = Math.max(variants, examples.size());
            inputs.add(examples);
        }
        return new Source(entry, station.patternVersion(), List.copyOf(inputs), output, variants);
    }

    /**
     * 当前实体域内一次查询的原料和产物副本，查询结束即丢弃。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Source(FoliaRecipeEntry entry, int version, List<List<ItemStack>> inputs,
                          ItemStack output, int variants) {
    }
}
