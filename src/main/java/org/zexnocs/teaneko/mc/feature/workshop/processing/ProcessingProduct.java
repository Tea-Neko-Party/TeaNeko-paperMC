package org.zexnocs.teaneko.mc.feature.workshop.processing;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.io.IOException;
import java.util.Set;

import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.EXTRACTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.GRINDER;

/**
 * 加工机装载与成品交付共用的出口规则。出口可能留有上批成品，只按机型和实存样品核验。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public final class ProcessingProduct {
    /** 在工坊登记加工库存的机型。 */
    public static final Set<NamespacedKey> MACHINES = Set.of(GRINDER, EXTRACTOR);

    private ProcessingProduct() {
    }

    /**
     * 在玩家实体域或交付所在区域还原单件，按现行配方核对完整组件。
     *
     * @param machine 出口所属机型
     * @param sample 出口实物或已选定的成品样品
     * @return 该机型能否产出与样品同品的成品
     * @throws IllegalArgumentException 样品无法还原或堆叠上限已变
     */
    public static boolean matches(NamespacedKey machine, StackSample sample) {
        var product = restore(sample);
        for (var recipe : ProcessingRecipe.values()) {
            if (recipe.machine.equals(machine) && recipe.output == product.getType()) {
                var output = ItemStack.of(recipe.output);
                return sample.maxStackSize() == output.getMaxStackSize() && product.isSimilar(output);
            }
        }
        return false;
    }

    /** 只转换单件解码与压缩数据错误，其他基础设施异常仍向上传播。 */
    static ItemStack restore(StackSample sample) {
        try {
            return sample.item(1);
        } catch (IllegalStateException invalid) {
            throw new IllegalArgumentException("加工机物品堆叠上限或原始数据不符。", invalid);
        } catch (RuntimeException failure) {
            if (failure.getClass() == RuntimeException.class && failure.getCause() instanceof IOException) {
                throw new IllegalArgumentException("加工机物品样品的压缩数据损坏。", failure);
            }
            throw failure;
        }
    }
}
