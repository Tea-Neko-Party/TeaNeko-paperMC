package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;

import java.util.List;
import java.util.Objects;

/**
 * 内置原料条件的创建和组合入口。实现只依赖匹配契约，各区域可以复用注册时的条件。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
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
        Objects.requireNonNull(material, "原料材料不能为空。");
        if (!material.isItem()) {
            throw new IllegalArgumentException("原料材料必须能创建物品。");
        }
        ItemStack prototype = ItemStack.of(material);
        if (prototype.isEmpty()) {
            throw new IllegalArgumentException("原料材料必须能创建物品。");
        }
        return (stack, items) -> !items.hasIdentity(stack) && prototype.isSimilar(stack);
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
        return (stack, items) -> copy.isSimilar(stack);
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
            public void validate(IFoliaItemRegistry items) {
                choices.forEach(choice -> choice.validate(items));
            }
        };
    }
}
