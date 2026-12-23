package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.List;
import java.util.Objects;
import java.util.function.BiPredicate;

/**
 * 内置原料条件的创建和组合入口。实现只依赖匹配契约，各区域可以复用注册时的条件。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public final class FoliaIngredientMatchers {
    private FoliaIngredientMatchers() {
    }

    /**
     * 匹配完整组件等同于原版默认物品的输入。
     *
     * @param material 原版物品材料
     * @return 排除自定义身份与改名等数据的匹配器
     * @throws IllegalArgumentException 材料不能创建非空物品时抛出
     */
    public static IFoliaIngredientMatcher plain(Material material) {
        ItemStack prototype = sample(material);
        return illustrated(prototype, (stack, items) -> !items.hasIdentity(stack) && prototype.isSimilar(stack));
    }

    /**
     * 按原版材料匹配，允许改名等普通组件差异，排除所有平台身份。
     *
     * @param material 原版材料
     * @return 可用于工作站和机器的原料条件
     * @throws IllegalArgumentException 材料不能创建非空物品
     */
    public static IFoliaIngredientMatcher material(Material material) {
        return illustrated(sample(material), (stack, items) -> stack.getType() == material && !items.hasIdentity(stack));
    }

    /** 建立有效的材料样品，防止非物品方块或空气进入配方与图鉴。 */
    private static ItemStack sample(Material material) {
        Objects.requireNonNull(material, "原料材料不能为空。");
        if (!material.isItem()) {
            throw new IllegalArgumentException("原料材料必须能创建物品。");
        }
        ItemStack prototype = ItemStack.of(material);
        if (prototype.isEmpty()) {
            throw new IllegalArgumentException("原料材料必须能创建物品。");
        }
        return prototype;
    }

    /**
     * @param prototype 以完整组件匹配的物品样本，数量不参与匹配
     * @return 持有样本独立副本的匹配器
     */
    public static IFoliaIngredientMatcher exact(ItemStack prototype) {
        Objects.requireNonNull(prototype, "原料样本不能为空。");
        if (prototype.isEmpty()) {
            throw new IllegalArgumentException("原料样本不能为空物品。");
        }
        ItemStack copy = prototype.clone();
        return illustrated(copy, (stack, items) -> copy.isSimilar(stack));
    }

    /** 将静态样品与同一条匹配逻辑一起交给配方编译器，不向调用方暴露内部样品。 */
    private static IFoliaIngredientMatcher illustrated(ItemStack example,
                                                       BiPredicate<ItemStack, IFoliaItemRegistry> test) {
        return new IFoliaIngredientMatcher() {
            @Override
            public boolean matches(ItemStack stack, IFoliaItemRegistry items) {
                return test.test(stack, items);
            }

            @Override
            public List<ItemStack> examples(IFoliaItemRegistry items) {
                return List.of(example.clone());
            }
        };
    }

    /**
     * @param key 已注册的自定义物品标识
     * @return 按身份匹配的匹配器
     */
    public static IFoliaIngredientMatcher custom(NamespacedKey key) {
        Objects.requireNonNull(key, "自定义原料标识不能为空。");
        return new IFoliaIngredientMatcher() {
            @Override
            public boolean matches(ItemStack stack, IFoliaItemRegistry items) {
                return items.keyOf(stack).filter(key::equals).isPresent();
            }

            @Override
            public List<ItemStack> examples(IFoliaItemRegistry items) {
                return List.of(items.create(key, 1));
            }

            @Override
            public void validate(IFoliaItemRegistry items) {
                items.definitionVersion(key);
            }
        };
    }

    /**
     * @param alternatives 至少一个可接受的原料条件
     * @return 任一条件满足即可接受的匹配器
     */
    public static IFoliaIngredientMatcher anyOf(IFoliaIngredientMatcher... alternatives) {
        List<IFoliaIngredientMatcher> choices = List.of(alternatives);
        if (choices.isEmpty()) {
            throw new IllegalArgumentException("原料候选条件不能为空。");
        }
        return new IFoliaIngredientMatcher() {
            @Override
            public boolean matches(ItemStack stack, IFoliaItemRegistry items) {
                return choices.stream().anyMatch(choice -> choice.matches(stack, items));
            }

            @Override
            public List<ItemStack> examples(IFoliaItemRegistry items) {
                return choices.stream().flatMap(choice -> choice.examples(items).stream()).toList();
            }

            @Override
            public void validate(IFoliaItemRegistry items) {
                choices.forEach(choice -> choice.validate(items));
            }
        };
    }
}
