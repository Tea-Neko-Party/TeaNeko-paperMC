package org.zexnocs.teaneko.mc.core.item;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

import static org.mockito.Mockito.*;

/**
 * 在无服务端的测试中模拟物品副本、相似性和持久字段，使物品服务与原生配方共用真实身份判定。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
public final class FoliaItemStackFixture {
    private final Map<ItemStack, Map<NamespacedKey, Object>> itemData = new IdentityHashMap<>();

    /**
     * @param material 原型材料
     * @param initialAmount 初始数量
     * @param values 当前物品独有的可写持久字段
     * @return 支持独立复制和修改的物品
     */
    public ItemStack stack(Material material, int initialAmount, Map<NamespacedKey, Object> values) {
        var data = mock(PersistentDataContainer.class);
        when(data.has(any(NamespacedKey.class)))
                .thenAnswer(call -> values.containsKey(call.getArgument(0, NamespacedKey.class)));
        when(data.get(any(), any())).thenAnswer(call -> {
            PersistentDataType<?, ?> type = call.getArgument(1);
            Object value = values.get(call.getArgument(0, NamespacedKey.class));
            if (value != null && !type.getComplexType().isInstance(value)) {
                throw new IllegalArgumentException("物品字段的持久化类型不兼容。");
            }
            return value;
        });
        doAnswer(call -> {
            values.put(call.getArgument(0), call.getArgument(2));
            return null;
        }).when(data).set(any(), any(), any());
        var amount = new AtomicInteger(initialAmount);
        var stack = mock(ItemStack.class);
        itemData.put(stack, values);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenAnswer(call -> amount.get());
        when(stack.isEmpty()).thenAnswer(call -> amount.get() <= 0);
        when(stack.getMaxStackSize()).thenReturn(64);
        when(stack.getPersistentDataContainer()).thenReturn(data);
        var meta = mock(ItemMeta.class);
        when(meta.getPersistentDataContainer()).thenReturn(data);
        when(stack.getItemMeta()).thenReturn(meta);
        when(stack.editMeta(any())).thenAnswer(call -> {
            Consumer<ItemMeta> editor = call.getArgument(0);
            editor.accept(meta);
            return true;
        });
        when(stack.serializeAsBytes()).thenReturn(new byte[]{1});
        when(stack.isSimilar(any())).thenAnswer(call -> {
            ItemStack other = call.getArgument(0);
            var otherValues = itemData.get(other);
            return otherValues != null && other.getType() == material && values.keySet().equals(otherValues.keySet())
                    && values.entrySet().stream().allMatch(entry ->
                    Objects.deepEquals(entry.getValue(), otherValues.get(entry.getKey())));
        });
        when(stack.clone()).thenAnswer(call -> stack(material, amount.get(), new HashMap<>(values)));
        when(stack.asQuantity(anyInt()))
                .thenAnswer(call -> stack(material, call.getArgument(0), new HashMap<>(values)));
        doAnswer(call -> {
            amount.set(call.getArgument(0));
            return null;
        }).when(stack).setAmount(anyInt());
        when(stack.editPersistentDataContainer(any())).thenAnswer(call -> {
            Consumer<PersistentDataContainer> editor = call.getArgument(0);
            editor.accept(data);
            return true;
        });
        return stack;
    }
}
