package org.zexnocs.teaneko.mc.core.machine;

import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.mockito.MockedStatic;

import static org.mockito.Mockito.*;

/**
 * 用可读写的普通储物槽和有堆叠上限的物品替身测试加工过程。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
abstract class FoliaInventoryTestSupport {
    private MockedStatic<ItemStack> itemFactory;

    @BeforeEach
    void prepareItems() {
        itemFactory = mockStatic(ItemStack.class);
        itemFactory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stack(call.getArgument(0), 1, false));
    }

    @AfterEach
    void releaseItems() {
        itemFactory.close();
    }

    static Inventory inventory(int limit, ItemStack... slots) {
        var inventory = mock(Inventory.class);
        when(inventory.getStorageContents()).thenAnswer(call -> slots.clone());
        when(inventory.getSize()).thenReturn(slots.length);
        when(inventory.getMaxStackSize()).thenReturn(limit);
        when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.getArgument(0, Integer.class)]);
        doAnswer(call -> {
            slots[call.getArgument(0, Integer.class)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), any());
        return inventory;
    }

    static Material item(String name, int stackLimit) {
        var material = mock(Material.class, name);
        when(material.isItem()).thenReturn(true);
        when(material.getMaxStackSize()).thenReturn(stackLimit);
        return material;
    }

    static ItemStack stack(Material type, int amount, boolean custom) {
        var stack = mock(ItemStack.class);
        int stackLimit = type.getMaxStackSize();
        when(stack.getType()).thenReturn(type);
        when(stack.getAmount()).thenReturn(amount);
        when(stack.getMaxStackSize()).thenReturn(stackLimit);
        when(stack.hasItemMeta()).thenReturn(custom);
        when(stack.isSimilar(any(ItemStack.class))).thenAnswer(call -> {
            ItemStack other = call.getArgument(0);
            return other.getType() == type && other.hasItemMeta() == custom;
        });
        when(stack.asQuantity(anyInt())).thenAnswer(call -> stack(type, call.getArgument(0), custom));
        return stack;
    }
}
