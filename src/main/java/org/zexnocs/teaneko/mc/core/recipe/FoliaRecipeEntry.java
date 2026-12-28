package org.zexnocs.teaneko.mc.core.recipe;

import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 一次编译生成的配方条目。每个原料槽单独保存可用的特殊身份，供机器、工作站和用途索引共用。
 * 样品只在初始化时向扩展请求，后续渲染使用副本。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.11.0
 */
public final class FoliaRecipeEntry {
    private final IFoliaRecipe recipe;
    private final List<List<ItemStack>> examples;
    private final List<Set<IFoliaRecipeItem>> accepted;
    private final IFoliaItemRegistry items;

    /** 编译时验证样品与声明一致，原版配方书要求每个工作站原料至少有一个示例。 */
    FoliaRecipeEntry(IFoliaRecipe recipe, IFoliaItemRegistry items) {
        this.recipe = recipe;
        this.items = items;
        var samples = new ArrayList<List<ItemStack>>();
        var identities = new ArrayList<Set<IFoliaRecipeItem>>();
        for (var input : recipe.inputs()) {
            var matcher = input.matcher();
            matcher.validate(items);
            var variants = matcher.examples(items).stream().map(ItemStack::clone).toList();
            if (variants.isEmpty() && recipe instanceof FoliaStationRecipe) {
                throw new IllegalArgumentException("工作站配方缺少原料样品：" + recipe.id());
            }
            var keys = new LinkedHashSet<IFoliaRecipeItem>();
            for (var sample : variants) {
                if (sample.isEmpty() || !matcher.matches(sample, items)) {
                    throw new IllegalArgumentException("原料样品不满足配方的匹配条件：" + recipe.id());
                }
                keys.add(itemOf(sample));
            }
            samples.add(variants);
            identities.add(Collections.unmodifiableSet(keys));
        }
        this.examples = List.copyOf(samples);
        this.accepted = List.copyOf(identities);
    }

    /** @return 提供器的不可变配方声明 */
    public IFoliaRecipe recipe() {
        return recipe;
    }

    /**
     * @param input 从零开始的原料序号，跳过图案空格
     * @return 该原料所有展示候选的独立副本
     */
    public List<ItemStack> examples(int input) {
        return examples.get(input).stream().map(ItemStack::clone).toList();
    }

    /** 同槽按样品声明顺序保留去重身份。导出不需要重新解析组件或再次请求样品。 */
    Set<IFoliaRecipeItem> alternatives(int input) {
        return accepted.get(input);
    }

    /** 只在编译样品和匹配带有身份的输入时解析标记，损坏的声明必须使编译失败。 */
    IFoliaRecipeItem itemOf(ItemStack stack) {
        return items.keyOf(stack).<IFoliaRecipeItem>map(IFoliaRecipeItem.Registered::new)
                .orElseGet(() -> new IFoliaRecipeItem.Vanilla(stack.getType()));
    }

    /** @return 包括催化剂和备选原料在内的去重检索项 */
    Set<IFoliaRecipeItem> ingredients() {
        var keys = new HashSet<IFoliaRecipeItem>();
        accepted.forEach(keys::addAll);
        return keys;
    }

    /**
     * 先限制本槽允许的物品身份，再检查实际组件。宽泛的材料条件不能意外消费带标记的物品。
     *
     * @param input 从零开始的原料序号
     * @param stack 当前执行域的物品，空槽不匹配
     * @return 本槽能否使用该物品，身份损坏或版本不符视为不匹配
     */
    public boolean matches(int input, @Nullable ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return false;
        }
        if (items.hasIdentity(stack)) {
            var allowed = accepted.get(input);
            if (allowed.isEmpty()) {
                return false;
            }
            try {
                var item = itemOf(stack);
                if (!(item instanceof IFoliaRecipeItem.Registered) || !allowed.contains(item)) {
                    return false;
                }
            } catch (IllegalArgumentException invalidIdentity) {
                return false;
            }
        }
        return recipe.inputs().get(input).matcher().matches(stack, items);
    }
}
