package org.zexnocs.teaneko.client.menu;

import net.minecraft.SharedConstants;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.MenuHighlights;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 直接使用当前编译版本的原版物品组件与槽位，验证空格、提示和可操作按钮之间的切换。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class MenuSlotHighlightsTest {
    @BeforeAll
    static void initializeItems() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void onlyMarkedWindowsFollowTheCurrentActionFlag() {
        var ordinary = Component.literal(MenuHighlights.TITLE_INSERTION);
        var menu = ordinary.copy().withStyle(style -> style.withInsertion(MenuHighlights.TITLE_INSERTION));
        var contents = new SimpleContainer(1);
        var slot = new Slot(contents, 0, 0, 0);
        assertFalse(MenuSlotHighlights.hidden(menu, null));
        assertFalse(MenuSlotHighlights.hidden(ordinary, slot));
        assertTrue(MenuSlotHighlights.hidden(menu, slot));
        // 离线客户端没有服务器下发的物品组件表，单独给样品提供堆叠上限。
        var defaults = DataComponentMap.builder().set(DataComponents.MAX_STACK_SIZE, 64).build();
        var sample = new ItemStack(Holder.direct(Items.WHEAT, defaults), 1);
        contents.setItem(0, sample);
        assertFalse(MenuSlotHighlights.hidden(ordinary, slot));
        assertTrue(MenuSlotHighlights.hidden(menu, slot));
        var fields = new CompoundTag();
        fields.putString("teaneko:item", "sample");
        fields.putByte(MenuHighlights.ACTION_KEY, MenuHighlights.ACTION);
        var tag = new CompoundTag();
        tag.put("PublicBukkitValues", fields);
        var button = sample.copy();
        button.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        contents.setItem(0, button);
        assertFalse(MenuSlotHighlights.hidden(menu, slot));
        contents.setItem(0, sample);
        assertTrue(MenuSlotHighlights.hidden(menu, slot));
        assertFalse(MenuSlotHighlights.hidden(ordinary, slot));
    }
}
