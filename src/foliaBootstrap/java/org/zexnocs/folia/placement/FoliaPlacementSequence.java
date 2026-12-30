package org.zexnocs.folia.placement;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementCost;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse.Rejection;

import java.lang.ref.WeakReference;
import java.util.UUID;
import java.util.function.BooleanSupplier;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/**
 * 一条连接内的右键预测序列。客户端可能依次发主手点方块、主手使用、副手点方块和副手使用，
 * 各自占一个连续序号，包可以跨刻。只记录已接管的那次命中，不用冷却猜测松键。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
@NullMarked
public final class FoliaPlacementSequence {
    private static final ScopedValue<Prediction> PREDICTION = ScopedValue.newInstance();
    private static final ScopedValue<Debit> DEBIT = ScopedValue.newInstance();
    private @Nullable Pending pending;

    /** 选槽、切手或独立动作使之前的后续匹配失效。 */
    public void reset() {
        pending = null;
    }

    /**
     * 只包围原版已完成限流、距离、边界、交互权限检查的那一次调用。
     * 实际游戏模式在原位置执行一次，原事件返回时再决定是否执行工具。
     *
     * @param mode 原版游戏模式
     * @param player 当前连接的真实玩家
     * @param level 当前世界
     * @param stack 该手的原栈
     * @param hand 真实操作的手
     * @param hit 原包命中
     * @param sequence 客户端本动作的预测序号
     * @return 原版游戏模式的交互结果
     */
    public InteractionResult useItemOn(ServerPlayerGameMode mode, ServerPlayer player, Level level, ItemStack stack,
                                       InteractionHand hand, BlockHitResult hit, int sequence) {
        // 空主手也能请求方块操作，须等同一原生事件最终许可。空副手和重入调用仍走原版。
        if (PREDICTION.isBound() || hand == OFF_HAND && stack.isEmpty()) {
            return mode.useItemOn(player, level, stack, hand, hit);
        }
        var connection = player.connection;
        int slot = player.getInventory().getSelectedSlot();
        var prediction = new Prediction(player, level, hand, hit, slot, new Hand(stack));
        ScopedValue.Carrier scope;
        UUID world = null;
        if (hand == MAIN_HAND) {
            var actor = player.getBukkitEntity();
            world = actor.getWorld().getUID();
            var tool = stack.isEmpty() ? null : FoliaPlacementUse.forTool(actor.getInventory().getItemInMainHand());
            var input = new FoliaPlacementUse.Interaction();
            var off = tool == null ? null : new Hand(player.getItemInHand(OFF_HAND));
            prediction.click = new Click(player, level, slot, prediction.held, off, hit, sequence, tool, input);
            scope = input.scope().where(PREDICTION, prediction);
        } else {
            // 副手可以有自己的普通放置预测，但不能获得主手工具或拆机资格。
            scope = ScopedValue.where(PREDICTION, prediction);
        }
        InteractionResult result;
        try {
            result = scope.call(() -> mode.useItemOn(player, level, stack, hand, hit));
        } finally {
            // 普通方块点击保持原版缓存。只有专用工具或已完成的快捷操作才消费后续预测。
            var click = prediction.click;
            if (click != null && world != null && (click.tool() != null || click.input().claimed())) {
                pending = new Pending(new WeakReference<>(player), world, hit.getBlockPos().immutable(),
                        hit.getDirection(), sequence + 1, Step.AFTER_CLICK);
                mode.firedInteract = false;
                player.containerMenu.forceHeldSlot(MAIN_HAND);
                player.containerMenu.forceHeldSlot(OFF_HAND);
            }
        }
        if (prediction.target != null && connection != null && player.connection == connection
                && player.level() == level && player.getBukkitEntity().isConnected() && !FoliaPlayerStorage.held(player)) {
            // #31 取消时才强制回槽。提前拒放和移交扣料均无库存差量，须在原生返回后读实槽。
            var inventory = player.getInventory();
            if (hand == MAIN_HAND && inventory.getSelectedSlot() != slot && player.containerMenu instanceof InventoryMenu) {
                player.containerMenu.forceSlot(inventory, slot);
            } else {
                player.containerMenu.forceHeldSlot(hand);
            }
            prediction.correctBlock(prediction.target);
            if (prediction.extra != null) {
                prediction.correctBlock(prediction.extra);
            }
        }
        return result;
    }

    /**
     * 只包围 #31 通过游戏模式检查后的有限材料分支或工具本格的真实使用。
     * 监听器同步调用另一原生栈时不继承扣料资格。
     *
     * @param stack 游戏模式或工具实际使用的原栈
     * @param context 本次使用的原始上下文
     * @param hit 原包命中，工具逐格自有上下文传空
     * @return 原版使用结果
     */
    public static InteractionResult useStack(ItemStack stack, UseOnContext context, @Nullable BlockHitResult hit) {
        if (DEBIT.isBound() || !(context.getPlayer() instanceof ServerPlayer player)
                || player.gameMode() != GameType.SURVIVAL || context.getItemInHand() != stack) {
            return stack.useOn(context);
        }
        var prediction = PREDICTION.isBound() ? PREDICTION.get() : null;
        Hand held;
        int slot;
        if (hit == null) {
            if (!FoliaBlockPlacement.owns(context)) {
                return stack.useOn(context);
            }
            held = new Hand(stack);
            slot = player.getInventory().getSelectedSlot();
        } else {
            if (prediction == null || prediction.hit != hit || prediction.player != player
                    || prediction.hand != context.getHand() || prediction.level != context.getLevel()
                    || prediction.mode != GameType.SURVIVAL || !prediction.held.matches(stack)) {
                return stack.useOn(context);
            }
            held = prediction.held;
            slot = prediction.slot;
        }
        var debit = new Debit(player, context, held, slot, hit == null ? null : prediction);
        return ScopedValue.where(DEBIT, debit).call(() -> stack.useOn(context));
    }

    /**
     * #31 在此已还原原栈。只认原版确实要扣一件、没有换物也不改变组件的单格放置。
     *
     * @param context 当前原生使用
     * @param count 原生暂扣后的数量
     * @param patch 原生暂扣后的组件
     * @param success 真实放置结果
     */
    public static void expectCost(UseOnContext context, int count, DataComponentPatch patch,
                                  InteractionResult.Success success) {
        var debit = DEBIT.isBound() ? DEBIT.get() : null;
        if (debit != null && debit.context == context && !debit.dispatched
                && debit.held.count() == count + 1 && debit.held.components().equals(patch)
                && success.heldItemTransformedTo() == null) {
            debit.target = success.paperSuccessContext().placedPos();
        }
    }

    /** 先消费上下文再交给监听器，同玩家、同手、同格的嵌套事件也不能替代外层事件。 */
    static boolean dispatch(BlockPlaceEvent event, BooleanSupplier original) {
        var debit = DEBIT.isBound() ? DEBIT.get() : null;
        if (debit == null || debit.target == null || debit.dispatched) {
            return original.getAsBoolean();
        }
        debit.dispatched = true;
        return FoliaPlacementCost.dispatch(event, original, () -> debit.source(event), transferred -> {
            debit.transferred = transferred;
            // #31 取消时回发的是当前选槽。监听器切槽后还须回正本包原来预测扣料的槽。
            if (debit.prediction != null && (transferred || debit.context.getHand() == MAIN_HAND
                    && debit.player.getInventory().getSelectedSlot() != debit.slot)) {
                debit.prediction.target = debit.target;
            }
        });
    }

    /**
     * @param stack 原生即将回写的栈
     * @param context 此次原生使用
     * @param count 原版成功分支准备提交的数量
     */
    public static void commitCount(ItemStack stack, UseOnContext context, int count) {
        var debit = DEBIT.isBound() ? DEBIT.get() : null;
        if (debit != null && debit.context == context && debit.held.stack() == stack && debit.transferred) {
            debit.transferred = false;
            return;
        }
        stack.setCount(count);
    }

    /**
     * 仅在实际移除保护否决原生物品操作时记录占格。独立试算、发射器和工具嵌套调用没有本包的原始命中。
     *
     * @param original 物品改向前的使用上下文
     * @param target 最终落点
     * @param extra 可能同时预测的附格
     */
    public static void refusedRefill(UseOnContext original, BlockPos target, @Nullable BlockPos extra) {
        if (!PREDICTION.isBound()) {
            return;
        }
        var prediction = PREDICTION.get();
        // #31 将同一个 BlockHitResult 传给 UseOnContext 和最初的 BlockPlaceContext。
        if (original.getPlayer() != prediction.player || original.getLevel() != prediction.level
                || original.getHand() != prediction.hand || original.getClickLocation() != prediction.hit.getLocation()
                || prediction.click != null && (prediction.click.tool() != null || prediction.click.input().claimed())) {
            return;
        }
        prediction.target = target.immutable();
        prediction.extra = extra == null ? null : extra.immutable();
    }

    /**
     * 在原交互事件已分发、原版尚未保存判定时运行。专用工具始终独占输入，
     * 方块扩展的候选则须等最终授权和现场提交均成功后才能接管。
     *
     * @param player 正在交互的玩家
     * @param hit 游戏模式收取的原始命中对象
     * @param event 原事件及其最终保护判定
     * @param state 右键事件分派前的原格状态
     * @param destroying 是否已有普通挖掘正在进行
     */
    public static void afterInteraction(ServerPlayer player, BlockHitResult hit, PlayerInteractEvent event,
                                        BlockState state, boolean destroying) {
        if (!PREDICTION.isBound()) {
            return;
        }
        var click = PREDICTION.get().click;
        if (click == null || player != click.player() || hit != click.hit() || event.getPlayer() != player.getBukkitEntity()
                || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        var tool = click.tool();
        var removal = click.input().takeRemoval(event);
        if (removal == null && tool == null && !click.input().requested(event)) {
            return;
        }
        // 接管后两项都要写入 DENY，必须在此之前保留监听器的最终决定。
        boolean denied = event.useInteractedBlock() == Event.Result.DENY || event.useItemInHand() == Event.Result.DENY;
        boolean available = player.level() == click.level() && !FoliaPlayerStorage.held(player)
                && (tool == null || player.getBukkitEntity().isConnected());
        boolean unchanged = available && click.unchanged();
        if (tool == null) {
            var block = event.getClickedBlock();
            var pos = hit.getBlockPos();
            boolean matched = unchanged && block != null && block.getWorld() == player.getBukkitEntity().getWorld()
                    && block.getX() == pos.getX() && block.getY() == pos.getY() && block.getZ() == pos.getZ()
                    && CraftBlock.blockFaceToNotch(event.getBlockFace()) == hit.getDirection();
            if (removal != null) {
                // 先消费这次使用。原版挖掘中产生的嵌套事件不得再取得候选，拒拆也不回落副手。
                event.setUseInteractedBlock(Event.Result.DENY);
                event.setUseItemInHand(Event.Result.DENY);
                if (!matched || denied || destroying || FoliaNativeRemoval.current() != null) {
                    removal.denied(matched && denied);
                } else {
                    new FoliaNativeRemoval(click, state, removal).run();
                }
                return;
            }
            if (denied || !matched || !click.input().commit(event)) {
                return;
            }
        }
        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);
        if (tool != null && available) {
            if (!unchanged || denied) {
                tool.reject(event.getPlayer(), unchanged ? Rejection.INTERACTION_DENIED : Rejection.CHANGED);
            } else {
                tool.dispatch(event);
            }
        }
    }

    /**
     * @param player 已进入实体域的连接玩家
     * @param packet 已确认预测序号的方块使用包
     * @return 是否为刚才主手点击衍生的副手方块预测
     */
    public boolean follows(ServerPlayer player, ServerboundUseItemOnPacket packet) {
        var previous = pending;
        pending = null;
        if (previous == null || packet.hand() != OFF_HAND || previous.step() == Step.AFTER_OFF_HAND
                || !previous.matches(player, packet.sequence())) {
            return false;
        }
        var hit = packet.hitResult();
        if (!previous.position().equals(hit.getBlockPos()) || previous.face() != hit.getDirection()) {
            return false;
        }
        pending = previous.next(Step.AFTER_OFF_HAND);
        return true;
    }

    /**
     * @param player 已进入实体域的连接玩家
     * @param packet 已确认预测序号的直接使用包
     * @return 是否为同一次点击中的直接使用尝试
     */
    public boolean follows(ServerPlayer player, ServerboundUseItemPacket packet) {
        var previous = pending;
        pending = null;
        if (previous == null || !previous.matches(player, packet.sequence())) {
            return false;
        }
        if (packet.hand() == MAIN_HAND && previous.step() == Step.AFTER_CLICK) {
            pending = previous.next(Step.AFTER_MAIN_USE);
            return true;
        }
        return packet.hand() == OFF_HAND && previous.step() == Step.AFTER_OFF_HAND;
    }

    /**
     * 一个真实使用包的同步作用域。主手才持有交互资格，普通拒放不占用后续序号。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.12.0
     * @version MC-1.13.0
     */
    private static final class Prediction {
        private final ServerPlayer player;
        private final Level level;
        private final InteractionHand hand;
        private final BlockHitResult hit;
        private final int slot;
        private final Hand held;
        private final GameType mode;
        private @Nullable Click click;
        private @Nullable BlockPos target;
        private @Nullable BlockPos extra;

        private Prediction(ServerPlayer player, Level level, InteractionHand hand, BlockHitResult hit, int slot,
                           Hand held) {
            this.player = player;
            this.level = level;
            this.hand = hand;
            this.hit = hit;
            this.slot = slot;
            this.held = held;
            this.mode = player.gameMode();
        }

        /** 原包已回发命中格和相邻格。只补真实附格或改向后的落点，不加载区块。 */
        private void correctBlock(BlockPos pos) {
            var base = hit.getBlockPos();
            if (!base.equals(pos) && !base.relative(hit.getDirection()).equals(pos)
                    && TickThread.isTickThreadFor(player.level(), pos) && level.isLoadedAndInBounds(pos)) {
                player.connection.send(new ClientboundBlockUpdatePacket(level, pos));
            }
        }
    }

    /**
     * 从单次 useOn 入口保留到原版成功回写的扣料凭据。游戏模式、连接和原槽均须未变。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    private static final class Debit {
        private final ServerPlayer player;
        private final @Nullable ServerGamePacketListenerImpl connection;
        private final UseOnContext context;
        private final Hand held;
        private final int slot;
        private final @Nullable Prediction prediction;
        private @Nullable BlockPos target;
        private boolean dispatched;
        private boolean transferred;

        private Debit(ServerPlayer player, UseOnContext context, Hand held, int slot, @Nullable Prediction prediction) {
            this.player = player;
            this.connection = player.connection;
            this.context = context;
            this.held = held;
            this.slot = slot;
            this.prediction = prediction;
        }

        /** 仅在扩展有申请且最终许可成立时触碰玩家、原槽和目标位置。 */
        private int source(BlockPlaceEvent event) {
            var hand = context.getHand();
            var block = event.getBlockPlaced();
            if (connection == null || player.connection != connection || player.level() != context.getLevel()
                    || player.gameMode() != GameType.SURVIVAL || event.getPlayer() != player.getBukkitEntity()
                    || !event.getPlayer().isConnected() || FoliaPlayerStorage.held(player)
                    || event.getHand() != (hand == MAIN_HAND ? EquipmentSlot.HAND : EquipmentSlot.OFF_HAND)
                    || player.getInventory().getSelectedSlot() != slot || !held.matches(player.getItemInHand(hand))
                    || block.getWorld() != player.level().getWorld() || target == null
                    || target.getX() != block.getX() || target.getY() != block.getY() || target.getZ() != block.getZ()) {
                return -1;
            }
            return hand == MAIN_HAND ? slot : Inventory.SLOT_OFFHAND;
        }
    }

    /**
     * 仅在同步调用期间借用原始参数，嵌套事件不能替代本次真实命中。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.9.0
     * @version MC-1.12.0
     */
    record Click(ServerPlayer player, Level level, int slot, Hand main, @Nullable Hand off,
                 BlockHitResult hit, int sequence, @Nullable FoliaPlacementUse tool,
                 FoliaPlacementUse.Interaction input) {
        /** @return 当前选槽和两只手中原栈均未被替换或改写 */
        boolean unchanged() {
            return player.getInventory().getSelectedSlot() == slot && main.matches(player.getItemInHand(MAIN_HAND))
                    && (off == null || off.matches(player.getItemInHand(OFF_HAND)));
        }
    }

    /**
     * 原生事件分发前的手持栈。原栈引用识别等值替换，独立字段识别原地改动。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private record Hand(ItemStack stack, Item item, int count, DataComponentPatch components) {
        Hand(ItemStack stack) {
            this(stack, stack.getItem(), stack.getCount(), stack.getComponentsPatch());
        }

        boolean matches(ItemStack current) {
            return current == stack && current.getItem() == item && current.getCount() == count
                    && current.getComponentsPatch().equals(components);
        }
    }

    /**
     * 双手各自可跟随一次空气使用。副手方块尝试完成后不再接收第二次方块尝试。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private enum Step {
        AFTER_CLICK, AFTER_MAIN_USE, AFTER_OFF_HAND
    }

    /**
     * 不强持有旧实体。显式换槽包会重置匹配，监听器代换槽不会放行客户端已经发出的副手尝试。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Pending(WeakReference<ServerPlayer> actor, UUID world, BlockPos position,
                           Direction face, int expected, Step step) {
        boolean matches(ServerPlayer player, int sequence) {
            return sequence == expected && actor.get() == player
                    && world.equals(player.getBukkitEntity().getWorld().getUID());
        }

        Pending next(Step next) {
            return new Pending(actor, world, position, face, expected + 1, next);
        }
    }
}
