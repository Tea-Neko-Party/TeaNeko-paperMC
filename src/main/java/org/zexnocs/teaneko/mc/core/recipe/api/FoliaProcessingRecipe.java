package org.zexnocs.teaneko.mc.core.recipe.api;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;

import java.util.List;
import java.util.Objects;

/**
 * 扩展声明的多原料、多产物加工规则。标识与工作站范围由扩展定义，
 * 成品及返还物共同声明在输出列表中，容纳检查覆盖整个列表。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public final class FoliaProcessingRecipe implements IFoliaRecipe {
    private final NamespacedKey id;
    private final NamespacedKey scope;
    private final List<FoliaIngredient> inputs;
    private final List<ItemStack> outputs;

    /**
     * @param id 全局唯一的配方标识
     * @param scope 调用方使用的加工范围
     * @param inputs 每项输入及催化剂需求
     * @param outputs 每次加工的全部产物，构造时复制
     * @throws IllegalArgumentException 产物为空或含空物品时抛出
     */
    public FoliaProcessingRecipe(NamespacedKey id, NamespacedKey scope,
                                 List<FoliaIngredient> inputs, List<ItemStack> outputs) {
        this.id = Objects.requireNonNull(id, "配方标识不能为空。");
        this.scope = Objects.requireNonNull(scope, "配方范围不能为空。");
        this.inputs = List.copyOf(inputs);
        if (outputs.isEmpty() || outputs.stream().anyMatch(stack -> stack == null || stack.isEmpty())) {
            throw new IllegalArgumentException("配方必须声明非空的产物。");
        }
        this.outputs = outputs.stream().map(ItemStack::clone).toList();
    }

    /** @return 配方标识 */
    @Override
    public NamespacedKey id() {
        return id;
    }

    /** @return 加工范围 */
    public NamespacedKey scope() {
        return scope;
    }

    /** @return 不可变的输入需求列表 */
    @Override
    public List<FoliaIngredient> inputs() {
        return inputs;
    }

    /** @return 产物的独立副本列表 */
    @Override
    public List<ItemStack> outputs() {
        return outputs.stream().map(ItemStack::clone).toList();
    }
}
