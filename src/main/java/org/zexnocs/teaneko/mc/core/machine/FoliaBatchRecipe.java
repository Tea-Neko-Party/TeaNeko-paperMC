package org.zexnocs.teaneko.mc.core.machine;

import org.bukkit.Material;

import java.util.Objects;

/**
 * 普通物品的单原料加工配方，数量表示完成一份配方所需的投入与产出。
 *
 * @param input 原料材质
 * @param inputAmount 每份消耗的原料数量
 * @param output 成品材质
 * @param outputAmount 每份产生的成品数量
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaBatchRecipe(Material input, int inputAmount, Material output, int outputAmount) {
    /**
     * 在服务端物品注册表就绪后创建配方。
     *
     * @throws IllegalArgumentException 材质无法存放为物品，或单份投入、产出小于一时抛出
     */
    public FoliaBatchRecipe {
        Objects.requireNonNull(input, "配方原料不能为空");
        Objects.requireNonNull(output, "配方成品不能为空");
        if (input == Material.AIR || output == Material.AIR || !input.isItem() || !output.isItem()) {
            throw new IllegalArgumentException("原料和成品必须是可存放的物品：" + input + " → " + output);
        }
        if (inputAmount < 1 || outputAmount < 1) {
            throw new IllegalArgumentException("配方的原料和成品数量必须为正数");
        }
    }
}
