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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.mockito.Mockito.*;

/**
 * 在无服务端的测试中模拟物品副本、相似性和持久字段，使物品服务与原生配方共用真实身份判定。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
public final class FoliaItemStackFixture {
    // 模拟物品按引用比较。相似性查询只需要仍被调用方持有的物品，不让夹具强持有每一次复制。
    private final Map<ItemStack, Map<NamespacedKey, Object>> itemData = new WeakHashMap<>();
    private final List<Supplier<ItemStack>> snapshots = new ArrayList<>();

    /** @return 菜单按钮已保存的独立图标副本 */
    public ItemStack restore(byte[] bytes) {
        return snapshots.get(ByteBuffer.wrap(bytes).getInt()).get();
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
                            @Nullable Appearance original) {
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
        var name = new AtomicReference<Component>(original == null ? null : original.name());
        var custom = new AtomicReference<Component>(original == null ? null : original.custom());
        var lore = new AtomicReference<List<Component>>(original == null ? null : original.lore());
        var model = new AtomicReference<NamespacedKey>(original == null ? null : original.model());
        var numbers = new AtomicReference<>(original == null ? List.<Float>of() : original.numbers());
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
        var hidden = new AtomicBoolean(original != null && original.hidden());
        when(meta.isHideTooltip()).thenAnswer(call -> hidden.get());
        doAnswer(call -> hidden.getAndSet(call.getArgument(0))).when(meta).setHideTooltip(anyBoolean());
        when(meta.itemName()).thenAnswer(call -> name.get());
        when(meta.displayName()).thenAnswer(call -> custom.get());
        when(meta.lore()).thenAnswer(call -> lore.get());
        when(meta.getItemModel()).thenAnswer(call -> model.get());
        when(meta.hasItemModel()).thenAnswer(call -> model.get() != null);
        doAnswer(call -> name.getAndSet(call.getArgument(0))).when(meta).itemName(any());
        doAnswer(call -> custom.getAndSet(call.getArgument(0))).when(meta).displayName(any());
        doAnswer(call -> {
            List<Component> lines = call.getArgument(0);
            lore.set(lines == null ? null : List.copyOf(lines));
            return null;
        }).when(meta).lore(any());
        doAnswer(call -> model.getAndSet(call.getArgument(0))).when(meta).setItemModel(any());
        when(stack.getItemMeta()).thenReturn(meta);
        when(stack.hasItemMeta()).thenAnswer(call -> name.get() != null || custom.get() != null
                || lore.get() != null || model.get() != null || !values.isEmpty()
                || hidden.get() || !numbers.get().isEmpty());
        when(stack.editMeta(any())).thenAnswer(call -> {
            Consumer<ItemMeta> editor = call.getArgument(0);
            editor.accept(meta);
            return true;
        });
        Supplier<Appearance> appearance = () -> new Appearance(name.get(), custom.get(), lore.get(),
                model.get(), numbers.get(), hidden.get());
        when(stack.serializeAsBytes()).thenAnswer(call -> {
            // 保存普通值，读取图标时才创建副本。为每个序列化结果再建一套模拟对象会占满测试堆。
            int count = amount.get();
            var fields = new HashMap<>(values);
            var picture = appearance.get();
            snapshots.add(() -> stack(material, count, new HashMap<>(fields), picture));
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
        when(stack.clone()).thenAnswer(call -> stack(material, amount.get(), new HashMap<>(values), appearance.get()));
        when(stack.asQuantity(anyInt()))
                .thenAnswer(call -> stack(material, call.getArgument(0), new HashMap<>(values), appearance.get()));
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

    /**
     * 单次复制时的外观值，不引用模拟物品、元数据或其调用历史。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Appearance(@Nullable Component name, @Nullable Component custom, @Nullable List<Component> lore,
                              @Nullable NamespacedKey model, List<Float> numbers, boolean hidden) {
    }
}
