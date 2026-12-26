package org.zexnocs.teaneko.client.menu;

import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.MenuHighlights;

/**
 * 在客户端界面提取阶段读取原版已同步的窗口和槽位，不留跨页或跨连接的选择状态。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class MenuSlotHighlights {
    private static final CompoundTag ACTION = new CompoundTag();

    static {
        // Folia 把物品持久字段放在该子项。按子集匹配，避免每帧复制整份物品数据。
        var values = new CompoundTag();
        values.putByte(MenuHighlights.ACTION_KEY, MenuHighlights.ACTION);
        ACTION.put("PublicBukkitValues", values);
    }

    private MenuSlotHighlights() {
    }

    /**
     * @param title 当前窗口的原版标题
     * @param slot 本次绘制的槽位，无悬停目标时为空
     * @return 仅对已标记窗口上半部的空白和静态图标隐藏选择效果
     */
    public static boolean hidden(Component title, @Nullable Slot slot) {
        if (slot == null || slot.container instanceof Inventory
                || !MenuHighlights.TITLE_INSERTION.equals(title.getStyle().getInsertion())) {
            return false;
        }
        var data = slot.getItem().get(DataComponents.CUSTOM_DATA);
        return data == null || !data.matchedBy(ACTION);
    }
}
