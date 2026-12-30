package org.zexnocs.teaneko.mc.core.block.api;

import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

/**
 * 需要先持久化预留、再凭原生单次许可从原槽扣件的方块定义。创造放置仍走普通免扣入口。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
public interface IFoliaPaidPlacement extends IFoliaBlockDefinition {
    /** @return 原槽扣件尚未就绪时的拒绝说明。创造模式不询问扣件资格 */
    @Nullable String paymentProblem();

    /**
     * 原生最终许可通过、载体和身份已就位时，在当前持区同步建立不可用预留。
     * 返回即由定义独占扣件责任，拒绝必须在发布预留前抛出异常，由平台和原生共同回退。
     *
     * @param event 仅本次回调可借用的真实放置事件
     * @param instance 新登记的目标实例
     * @param slot 原主手快捷栏位置或副手 40
     * @param stack 放置前原槽完整物品叠副本
     */
    void reserve(BlockPlaceEvent event, FoliaBlockInstance instance, int slot, ItemStack stack);
}
