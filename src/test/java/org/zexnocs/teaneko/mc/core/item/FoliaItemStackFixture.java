package org.zexnocs.teaneko.mc.core.item;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static org.mockito.Mockito.*;

/**
 * 在无服务端的测试中模拟物品副本、相似性和持久字段，使物品服务与原生配方共用真实身份判定。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.7.0
 */
public final class FoliaItemStackFixture {
    private final Map<ItemStack, Map<NamespacedKey, Object>> itemData = new IdentityHashMap<>();
    private final List<ItemStack> snapshots = new ArrayList<>();

    /** @return 菜单按钮已保存的独立图标副本 */
    public ItemStack restore(byte[] bytes) {
        return snapshots.get(ByteBuffer.wrap(bytes).getInt()).clone();
    }

    /**
     * @param material 原型材料
     * @param initialAmount 初始数量
     * @param values 当前物品独有的可写持久字段
     * @return 支持独立复制和修改的物品
     */
    public ItemStack stack(Material material, int initialAmount, Map<NamespacedKey, Object> values) {
        return stack(material, initialAmount, values, null);
    }

    /** 副本保留真实物品的自定义名称、内置名称、模型和说明，便于验证刷新后的合堆语义。 */
    private ItemStack stack(Material material, int initialAmount, Map<NamespacedKey, Object> values,
                            @Nullable ItemMeta original) {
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
        var name = new AtomicReference<Component>(original == null ? null : original.itemName());
        var custom = new AtomicReference<Component>(original == null ? null : original.displayName());
        var lore = new AtomicReference<List<Component>>(original == null ? null : original.lore());
        var model = new AtomicReference<NamespacedKey>(original == null ? null : original.getItemModel());
        var numbers = new AtomicReference<>(original != null && original.hasCustomModelDataComponent()
                ? original.getCustomModelDataComponent().getFloats() : List.<Float>of());
        when(meta.hasCustomModelDataComponent()).thenAnswer(call -> !numbers.get().isEmpty());
        when(meta.getCustomModelDataComponent()).thenAnswer(call -> {
            // 取得的是快照，未交还给元数据之前不能改变已保存的物品和其他菜单的副本。
            var snapshot = mock(CustomModelDataComponent.class);
            var floats = new AtomicReference<>(numbers.get());
            when(snapshot.getFloats()).thenAnswer(read -> floats.get());
            doAnswer(write -> {
                List<Float> valuesToSet = write.getArgument(0);
                floats.set(List.copyOf(valuesToSet));
                return null;
            }).when(snapshot).setFloats(anyList());
            return snapshot;
        });
        doAnswer(call -> {
            var snapshot = call.getArgument(0, CustomModelDataComponent.class);
            numbers.set(snapshot == null ? List.of() : List.copyOf(snapshot.getFloats()));
            return null;
        }).when(meta).setCustomModelDataComponent(nullable(CustomModelDataComponent.class));
        var hidden = new AtomicBoolean(original != null && original.isHideTooltip());
        when(meta.isHideTooltip()).thenAnswer(call -> hidden.get());
        doAnswer(call -> hidden.getAndSet(call.getArgument(0))).when(meta).setHideTooltip(anyBoolean());
        when(meta.itemName()).thenAnswer(call -> name.get());
        when(meta.displayName()).thenAnswer(call -> custom.get());
        when(meta.lore()).thenAnswer(call -> lore.get());
        when(meta.getItemModel()).thenAnswer(call -> model.get());
        when(meta.hasItemModel()).thenAnswer(call -> model.get() != null);
        doAnswer(call -> name.getAndSet(call.getArgument(0))).when(meta).itemName(any());
        doAnswer(call -> custom.getAndSet(call.getArgument(0))).when(meta).displayName(any());
        doAnswer(call -> lore.getAndSet(call.getArgument(0))).when(meta).lore(any());
        doAnswer(call -> model.getAndSet(call.getArgument(0))).when(meta).setItemModel(any());
        when(stack.getItemMeta()).thenReturn(meta);
        when(stack.editMeta(any())).thenAnswer(call -> {
            Consumer<ItemMeta> editor = call.getArgument(0);
            editor.accept(meta);
            return true;
        });
        when(stack.serializeAsBytes()).thenAnswer(call -> {
            snapshots.add(stack.clone());
            return ByteBuffer.allocate(Integer.BYTES).putInt(snapshots.size() - 1).array();
        });
        when(stack.isSimilar(any())).thenAnswer(call -> {
            ItemStack other = call.getArgument(0);
            var otherValues = itemData.get(other);
            return otherValues != null && other.getType() == material && values.keySet().equals(otherValues.keySet())
                    && meta.isHideTooltip() == other.getItemMeta().isHideTooltip()
                    && Objects.equals(meta.itemName(), other.getItemMeta().itemName())
                    && Objects.equals(meta.displayName(), other.getItemMeta().displayName())
                    && Objects.equals(meta.lore(), other.getItemMeta().lore())
                    && Objects.equals(meta.getItemModel(), other.getItemMeta().getItemModel())
                    && meta.hasCustomModelDataComponent() == other.getItemMeta().hasCustomModelDataComponent()
                    && (!meta.hasCustomModelDataComponent()
                            || numbers.get().equals(other.getItemMeta().getCustomModelDataComponent().getFloats()))
                    && values.entrySet().stream().allMatch(entry ->
                    Objects.deepEquals(entry.getValue(), otherValues.get(entry.getKey())));
        });
        when(stack.clone()).thenAnswer(call -> stack(material, amount.get(), new HashMap<>(values), meta));
        when(stack.asQuantity(anyInt()))
                .thenAnswer(call -> stack(material, call.getArgument(0), new HashMap<>(values), meta));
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
