package org.zexnocs.teaneko.mc.core.placement.bridge;

import org.bukkit.event.block.BlockPlaceEvent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.function.IntSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 将单格放置的一件原生消耗移交给持久化待办。只在分发同一原生事件期间接收申请，
 * 全部监听器返回后才借用一次回调。没有申请的事件保持原有裁定。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
@NullMarked
public final class FoliaPlacementCost {
    private static final ScopedValue<FoliaPlacementCost> ACTIVE = ScopedValue.newInstance();
    private static final Logger LOGGER = Logger.getLogger(FoliaPlacementCost.class.getName());
    private final BlockPlaceEvent event;
    private @Nullable IntPredicate reservation;

    private FoliaPlacementCost(BlockPlaceEvent event) {
        this.event = event;
    }

    /**
     * @param event 正在分发的单格放置事件
     * @param reservation 同步预留，参数为原槽（快捷栏 0 至 8 或副手 40），成功才接管一件消耗
     * @return 是否登记成功。失败时调用方须取消放置，不得沿用先挂实物再由原版扣料的流程
     */
    public static boolean reserve(BlockPlaceEvent event, IntPredicate reservation) {
        var cost = ACTIVE.isBound() ? ACTIVE.get() : null;
        if (cost == null || cost.event != event || cost.reservation != null) {
            return false;
        }
        cost.reservation = reservation;
        return true;
    }

    /**
     * @param event 正在分发的事件
     * @return 本事件是否已经登记扣料移交。最终监听器不能再按此刻的手栈或游戏模式走普通挂载
     */
    public static boolean requested(BlockPlaceEvent event) {
        var cost = ACTIVE.isBound() ? ACTIVE.get() : null;
        return cost != null && cost.event == event && cost.reservation != null;
    }

    /**
     * @param event 原生事件工厂创建的唯一事件
     * @param original 原有事件分发以及工具占格核验
     * @param slot 复核原生消耗与原手后返回原槽，负数拒绝交接
     * @param decision 交接结果，成功保留原栈，拒绝时可据此回正原槽预测
     * @return 是否仍允许此次原生放置，失败沿用原版回滚
     */
    public static boolean dispatch(BlockPlaceEvent event, BooleanSupplier original, IntSupplier slot,
                                   Consumer<Boolean> decision) {
        var cost = new FoliaPlacementCost(event);
        boolean permitted = !event.isCancelled() && event.canBuild();
        boolean result = ScopedValue.where(ACTIVE, cost).call(original::getAsBoolean);
        var reservation = cost.reservation;
        if (reservation == null) {
            return result;
        }
        // 此处已离开申请作用域。回调重入不能复用申请，后续监听器也不能再改变许可。
        boolean transferred = false;
        if (permitted && result && !event.isCancelled() && event.canBuild()) {
            try {
                int source = slot.getAsInt();
                transferred = source >= 0 && reservation.test(source);
            } catch (RuntimeException failure) {
                LOGGER.log(Level.SEVERE, "移交原生放置消耗失败，取消本次放置。", failure);
            }
        }
        if (!transferred) {
            event.setCancelled(true);
        }
        decision.accept(transferred);
        return transferred;
    }
}
