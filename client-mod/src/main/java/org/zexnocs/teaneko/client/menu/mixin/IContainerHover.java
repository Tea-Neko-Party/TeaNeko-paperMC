package org.zexnocs.teaneko.client.menu.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * 只读原版容器实际选中的槽位和绘制原点。配方查询不能从矩形推测被遮挡或未激活的槽位。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
@Mixin(value = AbstractContainerScreen.class, remap = false)
public interface IContainerHover {
    /** @return 原版选中的槽位，未悬停物品格时为空 */
    @Accessor("hoveredSlot")
    @Nullable Slot teaneko$hoveredSlot();

    /** @return 容器左侧的屏幕坐标 */
    @Accessor("leftPos")
    int teaneko$left();

    /** @return 容器顶部的屏幕坐标 */
    @Accessor("topPos")
    int teaneko$top();
}
