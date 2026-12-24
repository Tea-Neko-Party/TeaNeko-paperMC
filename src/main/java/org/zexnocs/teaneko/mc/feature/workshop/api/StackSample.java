package org.zexnocs.teaneko.mc.feature.workshop.api;

import org.bukkit.inventory.ItemStack;

import java.util.Base64;

/**
 * 保留物品全部组件和持久身份的单件样品。数量由库存另记，编码不参与合堆判定。
 *
 * @param format 样品格式版本
 * @param encoded 单件的服务端物品数据
 * @param maxStackSize 记录时物品自身的堆叠上限
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public record StackSample(int format, String encoded, int maxStackSize) {
    /** @throws IllegalArgumentException 不能安全识别样品时抛出 */
    public StackSample {
        if (format != 1 || encoded.isBlank() || maxStackSize < 1) {
            throw new IllegalArgumentException("工坊物品样品格式或堆叠上限异常。");
        }
    }

    /**
     * 在物品所属域复制并编码，原堆不变。
     *
     * @param item 非空物品
     * @return 可持久化的独立样品
     */
    public static StackSample of(ItemStack item) {
        if (item.isEmpty()) {
            throw new IllegalArgumentException("空物品不能用作工坊样品。");
        }
        var single = item.clone();
        single.setAmount(1);
        return new StackSample(1, Base64.getEncoder().encodeToString(single.serializeAsBytes()),
                single.getMaxStackSize());
    }

    /**
     * 仅在拥有物品操作的域还原，重载后若上限变化则停止交付。
     *
     * @param amount 本次实物数量
     * @return 新的物品堆
     * @throws IllegalStateException 样品失效或堆叠上限已变
     */
    public ItemStack item(int amount) {
        if (amount < 1 || amount > maxStackSize) {
            throw new IllegalArgumentException("还原数量不在样品的堆叠范围内。");
        }
        var stack = ItemStack.deserializeBytes(Base64.getDecoder().decode(encoded));
        if (stack.isEmpty() || stack.getAmount() != 1 || stack.getMaxStackSize() != maxStackSize) {
            throw new IllegalStateException("工坊物品已失效或堆叠上限已改变，需核对库存。");
        }
        stack.setAmount(amount);
        return stack;
    }

    /**
     * 在同一物品操作域按服务端完整组件判定。
     *
     * @param other 待比较样品
     * @return 是否可按同品合堆
     */
    public boolean similar(StackSample other) {
        return maxStackSize == other.maxStackSize && item(1).isSimilar(other.item(1));
    }
}
