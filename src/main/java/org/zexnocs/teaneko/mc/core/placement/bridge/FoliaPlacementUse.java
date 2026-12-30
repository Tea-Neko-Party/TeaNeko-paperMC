package org.zexnocs.teaneko.mc.core.placement.bridge;

import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;

import java.util.IdentityHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * 为原生主手选面和插件方块交互提供同一个工具判定。绑定只活到本轮插件关闭，
 * 服务端在真实右键事件分发结束后借用一次回调，工具无需再模拟玩家输入。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.9.0
 * @version MC-1.12.0
 */
@NullMarked
public final class FoliaPlacementUse implements AutoCloseable {
    private static final AtomicReference<FoliaPlacementUse> ACTIVE = new AtomicReference<>();
    private static final ScopedValue<BreakDecision> BREAK = ScopedValue.newInstance();
    private final Predicate<ItemStack> matches;
    private final Consumer<PlayerInteractEvent> action;
    private final BiConsumer<Player, Rejection> rejected;

    private FoliaPlacementUse(Predicate<ItemStack> matches, Consumer<PlayerInteractEvent> action,
                              BiConsumer<Player, Rejection> rejected) {
        this.matches = matches;
        this.action = action;
        this.rejected = rejected;
    }

    /**
     * @param matches 当前注册表对主手实物的身份判定
     * @param action 只在主手点击已通过原生保护后同步调用
     * @param rejected 原事件明确拒绝或两手已变化时仅反馈，不执行工具
     * @return 本轮绑定，关闭后旧回调立即失效
     * @throws IllegalStateException 已有工具接管选面
     */
    public static FoliaPlacementUse bind(Predicate<ItemStack> matches, Consumer<PlayerInteractEvent> action,
                                         BiConsumer<Player, Rejection> rejected) {
        var binding = new FoliaPlacementUse(matches, action, rejected);
        if (!ACTIVE.compareAndSet(null, binding)) {
            throw new IllegalStateException("方块选面入口已经绑定。");
        }
        return binding;
    }

    /**
     * @param stack 当前执行域的主手物品
     * @return 接管该物品的本轮绑定，其余物品保留原有交互
     */
    public static @Nullable FoliaPlacementUse forTool(@Nullable ItemStack stack) {
        var binding = ACTIVE.get();
        return binding != null && stack != null && !stack.isEmpty() && binding.matches.test(stack) ? binding : null;
    }

    /** @param event 原版刚完成分发的真实主手事件 */
    public void dispatch(PlayerInteractEvent event) {
        if (ACTIVE.get() == this) {
            action.accept(event);
        }
    }

    /**
     * @param player 仍在原世界的操作者
     * @param reason 引导在接管默认交互前确认的拒绝原因
     */
    public void reject(Player player, Rejection reason) {
        if (ACTIVE.get() == this) {
            rejected.accept(player, reason);
        }
    }

    /**
     * 主手工具未执行的原因，交互被拒不代表玩家缺少权限。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public enum Rejection {
        INTERACTION_DENIED, CHANGED
    }

    /**
     * 原生分发一次真实破坏事件。普通挖掘受保护方块时，即便后来的监听器反取消也不能取得许可。
     * 持票路径必须由方块监听器明确认领，缺少监听器或目标在分发期间消失均拒绝。
     *
     * @param event 原生即将分发的破坏事件
     * @param removal 本栈的预留，普通挖掘为空
     * @return 事件最终放行，且没有违反拆除限制
     */
    public static boolean dispatchBreak(BlockBreakEvent event, @Nullable IFoliaRemoval removal) {
        var decision = new BreakDecision(event, removal);
        boolean allowed = ScopedValue.where(BREAK, decision).call(event::callEvent);
        if (decision.vetoed || removal != null && !decision.accepted) {
            event.setCancelled(true);
            return false;
        }
        return allowed;
    }

    /**
     * @param event 方块监听器实际收到的事件
     * @param instance 当前实例，身份读取失败时传空以否决
     * @return 当前原生调用持有匹配的专用许可，未经本入口的事件一律不能拆除受保护实物
     */
    public static boolean guardBreak(BlockBreakEvent event, @Nullable UUID instance) {
        if (!BREAK.isBound() || BREAK.get().event != event) {
            return false;
        }
        var decision = BREAK.get();
        if (instance == null || decision.removal == null || decision.accepted || event.isCancelled()
                || !decision.removal.owns(event, instance)) {
            decision.vetoed = true;
            return false;
        }
        decision.accepted = true;
        return true;
    }

    /**
     * 每次原生调用各自独占一份裁定，重入事件不能借用上一次的预留。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.12.0
     * @version MC-1.12.0
     */
    private static final class BreakDecision {
        private final BlockBreakEvent event;
        private final @Nullable IFoliaRemoval removal;
        private boolean accepted;
        private boolean vetoed;

        private BreakDecision(BlockBreakEvent event, @Nullable IFoliaRemoval removal) {
            this.event = event;
            this.removal = removal;
        }
    }

    /**
     * 只在一次有预测序号的主手点击内，把扩展方块请求与实际分发的事件配对。
     * 未挂接同版引导时没有输入作用域，调用方沿用原操作。候选只在原生分发返回时有机会生效。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.9.0
     * @version MC-1.12.0
     */
    public static final class Interaction {
        private static final ScopedValue<Interaction> PACKET = ScopedValue.newInstance();
        private static final ScopedValue<PlayerInteractEvent> EVENT = ScopedValue.newInstance();
        private static final ScopedValue<Consumer<RuntimeException>> FAILURE = ScopedValue.newInstance();
        private @Nullable Map<PlayerInteractEvent, BooleanSupplier> candidates;
        private @Nullable Map<PlayerInteractEvent, IFoliaRemoval> removals;
        private boolean claimed;

        /** @return 仅供引导包围原版游戏模式调用的同步作用域 */
        public ScopedValue.Carrier scope() {
            return ScopedValue.where(PACKET, this);
        }

        /**
         * @param event 当前方块监听器收到的真实事件
         * @param failure 复用方块监听器的错误报告，原生分发返回时已不在其异常捕获范围内
         * @param interaction 原有方块交互
         * @return 是否立即阻止原版使用。等待最终裁定的事件不能提前写入拒绝
         */
        public static boolean dispatch(PlayerInteractEvent event, Consumer<RuntimeException> failure,
                                       BooleanSupplier interaction) {
            if (!PACKET.isBound()) {
                return interaction.getAsBoolean();
            }
            boolean handled = ScopedValue.where(EVENT, event).where(FAILURE, failure).call(interaction::getAsBoolean);
            return handled && !PACKET.get().requested(event);
        }

        /**
         * @param player 正在操作的玩家
         * @param block 实际点中的方块
         * @param operation 最终授权后同步复核并处理现场，返回是否接管本次操作
         * @return 是否已登记候选。没有原包或不是当前点击时不改变原交互
         */
        public static boolean defer(Player player, Block block, BooleanSupplier operation) {
            if (!EVENT.isBound()) {
                return false;
            }
            var event = EVENT.get();
            if (event.getPlayer() != player || event.getClickedBlock() != block) {
                return false;
            }
            var input = PACKET.get();
            if (input.candidates == null) {
                input.candidates = new IdentityHashMap<>();
            }
            var report = FAILURE.get();
            input.candidates.putIfAbsent(event, () -> {
                try {
                    return operation.getAsBoolean();
                } catch (RuntimeException failure) {
                    // 现场可能已经提交，禁止补偿或继续执行同次副手操作。
                    report.accept(failure);
                    return true;
                }
            });
            return true;
        }

        /**
         * @param event 正在分发的真实主手右键
         * @param removal 只可由原始命中认领的拆除操作
         * @return 是否已由独立引导接管候选，缺桥时调用方直接拒绝
         */
        public static boolean deferRemoval(PlayerInteractEvent event, IFoliaRemoval removal) {
            if (!PACKET.isBound() || PACKET.get().claimed) {
                return false;
            }
            var input = PACKET.get();
            if (input.removals == null) {
                input.removals = new IdentityHashMap<>();
            }
            return input.removals.putIfAbsent(event, removal) == null;
        }

        /**
         * @param event 由原生使用路径交回的主手事件
         * @return 精确匹配的拆除请求，连保护拒绝也消费后续预测，不触发副手
         */
        public @Nullable IFoliaRemoval takeRemoval(PlayerInteractEvent event) {
            if (!PACKET.isBound() || PACKET.get() != this || claimed || removals == null) {
                return null;
            }
            var removal = removals.get(event);
            if (removal != null) {
                claimed = true;
                removals = null;
                candidates = null;
            }
            return removal;
        }

        /**
         * @param event 原版实际分发的事件
         * @return 是否登记了候选。嵌套分发的同人同格事件不能顶替它
         */
        public boolean requested(PlayerInteractEvent event) {
            return candidates != null && candidates.containsKey(event) || removals != null && removals.containsKey(event);
        }

        /**
         * @param event 引导已核准的同一主手事件
         * @return 是否已完成一次接管。执行前先移除候选，禁止回调重入
         */
        public boolean commit(PlayerInteractEvent event) {
            if (!PACKET.isBound() || PACKET.get() != this || claimed || candidates == null) {
                return false;
            }
            var operation = candidates.remove(event);
            if (operation == null) {
                return false;
            }
            // 登记过的嵌套事件不再有提交机会，回调重入也看不到旧候选。
            candidates = null;
            claimed = operation.getAsBoolean();
            return claimed;
        }

        /** @return 此次点击的后续预测是否应由引导收掉 */
        public boolean claimed() {
            return claimed;
        }
    }

    /** 旧插件重复关闭时不得撤销新绑定。 */
    @Override
    public void close() {
        ACTIVE.compareAndSet(this, null);
    }
}
