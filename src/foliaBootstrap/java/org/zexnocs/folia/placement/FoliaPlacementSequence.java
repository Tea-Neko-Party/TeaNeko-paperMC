package org.zexnocs.folia.placement;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponentPatch;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse.Rejection;

import java.lang.ref.WeakReference;
import java.util.UUID;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;

/**
 * 一条连接内的右键预测序列。客户端可能依次发主手点方块、主手使用、副手点方块和副手使用，
 * 各自占一个连续序号，包可以跨刻。只记录已接管的那次命中，不用冷却猜测松键。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
@NullMarked
public final class FoliaPlacementSequence {
    private static final ScopedValue<Click> CLICK = ScopedValue.newInstance();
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
        if (hand != MAIN_HAND || stack.isEmpty() || CLICK.isBound()) {
            return mode.useItemOn(player, level, stack, hand, hit);
        }
        var actor = player.getBukkitEntity();
        var tool = FoliaPlacementUse.forTool(actor.getInventory().getItemInMainHand());
        var input = new FoliaPlacementUse.Interaction();
        var world = actor.getWorld().getUID();
        var off = tool == null ? null : new Hand(player.getItemInHand(OFF_HAND));
        var click = new Click(player, level, player.getInventory().getSelectedSlot(), new Hand(stack),
                off, hit, tool, input);
        try {
            return input.scope().where(CLICK, click).call(() -> mode.useItemOn(player, level, stack, hand, hit));
        } finally {
            // 普通方块点击保持原版缓存。只有专用工具或已完成的快捷操作才消费后续预测。
            if (tool != null || input.claimed()) {
                pending = new Pending(new WeakReference<>(player), world, hit.getBlockPos().immutable(),
                        hit.getDirection(), sequence + 1, Step.AFTER_CLICK);
                mode.firedInteract = false;
                player.containerMenu.forceHeldSlot(MAIN_HAND);
                player.containerMenu.forceHeldSlot(OFF_HAND);
            }
        }
    }

    /**
     * 在原交互事件已分发、原版尚未保存判定时运行。专用工具始终独占输入，
     * 方块扩展的候选则须等最终授权和现场提交均成功后才能接管。
     *
     * @param player 正在交互的玩家
     * @param hit 游戏模式收取的原始命中对象
     * @param event 原事件及其最终保护判定
     */
    public static void afterInteraction(ServerPlayer player, BlockHitResult hit, PlayerInteractEvent event) {
        if (!CLICK.isBound()) {
            return;
        }
        var click = CLICK.get();
        if (player != click.player() || hit != click.hit() || event.getPlayer() != player.getBukkitEntity()
                || event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        var tool = click.tool();
        if (tool == null && !click.input().requested(event)) {
            return;
        }
        // 接管后两项都要写入 DENY，必须在此之前保留监听器的最终决定。
        boolean denied = event.useInteractedBlock() == Event.Result.DENY || event.useItemInHand() == Event.Result.DENY;
        boolean available = player.level() == click.level() && !FoliaPlayerStorage.held(player)
                && (tool == null || player.getBukkitEntity().isConnected());
        boolean unchanged = available && player.getInventory().getSelectedSlot() == click.slot()
                && click.main().matches(player.getItemInHand(MAIN_HAND))
                && (click.off() == null || click.off().matches(player.getItemInHand(OFF_HAND)));
        if (tool == null) {
            var block = event.getClickedBlock();
            var pos = hit.getBlockPos();
            if (denied || !unchanged || block == null || block.getWorld() != player.getBukkitEntity().getWorld()
                    || block.getX() != pos.getX() || block.getY() != pos.getY() || block.getZ() != pos.getZ()
                    || CraftBlock.blockFaceToNotch(event.getBlockFace()) != hit.getDirection()
                    || !click.input().commit(event)) {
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
     * 仅在同步调用期间借用原始参数，嵌套事件不能替代本次真实命中。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.10.0
     */
    private record Click(ServerPlayer player, Level level, int slot, Hand main, @Nullable Hand off,
                         BlockHitResult hit, @Nullable FoliaPlacementUse tool,
                         FoliaPlacementUse.Interaction input) {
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
