package org.zexnocs.teaneko.mc.core.placement.bridge;

import org.bukkit.event.block.BlockPlaceEvent;
import org.jspecify.annotations.NullMarked;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 把项目的方块身份与容器封签提交延至本次原生副手事件的最终裁定。事件只经原生工厂分发一次，
 * 只在同一同步调用栈内借用引用。普通放置和其他嵌套事件仍按各自的 MONITOR 顺序执行。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@NullMarked
public final class FoliaPlacementEvents {
    private static final Logger LOGGER = Logger.getLogger(FoliaPlacementEvents.class.getName());
    private static final ScopedValue<FoliaPlacementEvents> ACTIVE = ScopedValue.newInstance();
    private static final ScopedValue<List<FoliaPlacementEvents>> DEFERRED = ScopedValue.newInstance();
    private final BlockPlaceEvent event;
    private final List<Consumer<BlockPlaceEvent>> completions = new ArrayList<>(2);

    private FoliaPlacementEvents(BlockPlaceEvent event) {
        this.event = event;
    }

    /**
     * 固体桶的首次事件在原生捕获结束前返回，还可能追加一次多格裁定。
     * 只暂存进入本次放置桥的事件，待原生使用真正返回后统一提交或释放。
     *
     * @param use 原生使用及其最终成功判断
     * @return 是否真正完成本次放置
     */
    public static boolean defer(BooleanSupplier use) {
        var decisions = new ArrayList<FoliaPlacementEvents>(2);
        boolean success = false;
        try {
            success = ScopedValue.where(DEFERRED, decisions).call(use::getAsBoolean);
            return success;
        } finally {
            for (var decision : decisions) {
                if (!success) {
                    decision.event.setCancelled(true);
                }
                decision.complete();
            }
        }
    }

    /**
     * 在原版事件工厂的 callEvent 调用点执行。可预知的拒绝先让监听器看见，
     * 全部监听器返回后再核验实际手栈、占格和原生保护。失败也必须收尾并把取消交回原版。
     *
     * @param event 与原生放置上下文绑定的那一个事件
     * @param allowed 现场占格与两手仍允许本次放置
     * @return 最终是否准予放置
     */
    public static boolean dispatch(BlockPlaceEvent event, BooleanSupplier allowed) {
        var decision = new FoliaPlacementEvents(event);
        boolean accepted = false;
        try {
            boolean valid = !event.isCancelled() && event.canBuild() && allowed.getAsBoolean();
            if (!valid) {
                event.setCancelled(true);
            }
            boolean granted = ScopedValue.where(ACTIVE, decision).call(event::callEvent);
            accepted = valid && granted && !event.isCancelled() && event.canBuild() && allowed.getAsBoolean();
        } catch (RuntimeException failure) {
            LOGGER.log(Level.SEVERE, "原生放置事件校验失败，取消本次放置。", failure);
        } finally {
            if (!accepted) {
                event.setCancelled(true);
            }
            if (DEFERRED.isBound()) {
                DEFERRED.get().add(decision);
            } else {
                decision.complete();
            }
        }
        return accepted;
    }

    /** 与 Bukkit 分发监听器的异常隔离一致，不能丢掉其余释放或打断原版回滚。 */
    private void complete() {
        for (var completion : completions) {
            try {
                completion.accept(event);
            } catch (RuntimeException failure) {
                LOGGER.log(Level.SEVERE, "处理原生放置最终结果失败。", failure);
            }
        }
    }

    /**
     * @param event 正在处理的真实放置事件
     * @param completion 同步提交或释放动作，按最终的取消状态和建造权限执行
     */
    public static void after(BlockPlaceEvent event, Consumer<BlockPlaceEvent> completion) {
        if (ACTIVE.isBound() && ACTIVE.get().event == event) {
            ACTIVE.get().completions.add(completion);
        } else {
            completion.accept(event);
        }
    }
}
