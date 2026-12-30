package org.zexnocs.folia.placement;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.GameMasterBlockItem;
import net.minecraft.world.item.HangingSignItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PlaceOnWaterBlockItem;
import net.minecraft.world.item.ScaffoldingBlockItem;
import net.minecraft.world.item.SolidBucketItem;
import net.minecraft.world.item.StandingAndWallBlockItem;
import net.minecraft.world.item.component.BlockItemStateProperties;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.level.block.ConcretePowderBlock;
import net.minecraft.world.level.block.CoralBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.GrowingPlantBlock;
import net.minecraft.world.level.block.MossyCarpetBlock;
import net.minecraft.world.level.block.PathBlock;
import net.minecraft.world.level.block.PitcherCropBlock;
import net.minecraft.world.level.block.ScaffoldingBlock;
import net.minecraft.world.level.block.WallHangingSignBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.craftbukkit.block.CraftBlock;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.util.Vector;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.FoliaContainerGuard;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementEvents;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;

import java.util.IdentityHashMap;
import java.util.List;

/**
 * Folia 26.3 的副手放置入口。按原生命中规则预判，原生栈负责事件、撤回和未移交的消耗。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
@NullMarked
public final class FoliaBlockPlacement implements IFoliaBlockPlacement {
    // 事件分发前区域捕获标志已撤下，仍须阻止监听器同步重入，且不能干扰其他区域。
    private static final ScopedValue<Attempt> PLACING = ScopedValue.newInstance();

    /** {@inheritDoc} */
    @Override
    public boolean supports(Player player) {
        return !PLACING.isBound() && eligiblePlayer(player) != null;
    }

    /** {@inheritDoc} */
    @Override
    public @Nullable Prediction preview(Player player, Block support, BlockFace face, Vector hit) {
        var placement = prepare(player, support, face, hit);
        return placement == null ? null : placement.prediction();
    }

    /** {@inheritDoc} */
    @Override
    public boolean place(Player player, Block support, BlockFace face, Vector hit, Prediction expected) {
        var placement = prepare(player, support, face, hit);
        if (placement == null || placement.prediction().extension() != expected.extension()
                || placement.prediction().replacesSupport() != expected.replacesSupport()) {
            return false;
        }
        var attempt = new Attempt(placement);
        return ScopedValue.where(PLACING, attempt).call(() -> attempt.bucket
                ? FoliaPlacementEvents.defer(attempt::use) : attempt.use());
    }

    /**
     * @param context 原生物品即将执行其他使用行为的上下文
     * @return 是否属于只允许放置的本次调用
     */
    public static boolean owns(UseOnContext context) {
        return PLACING.isBound() && PLACING.get().placement.context() == context;
    }

    /**
     * @param context 真实使用的上下文
     * @param placement 由本次使用创建的放置上下文
     */
    public static void bindPlacement(UseOnContext context, BlockPlaceContext placement) {
        if (owns(context) && PLACING.get().bucket) {
            PLACING.get().bucketContext = placement;
        }
    }

    /**
     * @param context 进入原生事件工厂的外层原栈上下文，或粉雪桶内层的放置上下文
     */
    public static void expectEvent(UseOnContext context) {
        if (PLACING.isBound()) {
            var attempt = PLACING.get();
            attempt.pending = context == attempt.placement.context() || context == attempt.bucketContext;
        }
    }

    /**
     * @param context 真实使用的上下文
     * @param item 原生决定的桶或创造模式原样品
     * @return 此次换手是否推迟至原生放置最终成功后
     */
    public static boolean deferBucket(UseOnContext context, ItemStack item) {
        if (!owns(context) || !PLACING.get().bucket) {
            return false;
        }
        PLACING.get().bucketResult = item;
        return true;
    }

    /**
     * 仅检查本次副手的原生事件。先否决越界占格，使监听器能看见拒绝，再保留所有最终否决。
     *
     * @param event 即将由原生工厂分发的事件
     * @return 分发后是否未被取消
     */
    public static boolean dispatch(BlockPlaceEvent event) {
        if (!PLACING.isBound() || !PLACING.get().pending) {
            return FoliaPlacementSequence.dispatch(event, event::callEvent);
        }
        var attempt = PLACING.get();
        // 先消费绑定。即使同人同手同格，监听器中的下一次放置也必须凭自己的上下文进入。
        attempt.pending = false;
        if (event.getHand() != EquipmentSlot.OFF_HAND || event.getPlayer() != attempt.placement.player()) {
            return event.callEvent();
        }
        boolean accepted = FoliaPlacementSequence.dispatch(event,
                () -> FoliaPlacementEvents.dispatch(event, () -> attempt.allows(event)));
        if (!accepted && attempt.bucket && !(event instanceof BlockMultiPlaceEvent)) {
            // #31 只撤回细雪主格，失败返回会丢弃其余捕获格的通知。只登记位置，原生广播时再读最终状态。
            var level = (ServerLevel) attempt.placement.context().getLevel();
            for (var pos : level.getCurrentWorldData().capturedBlockStates.keySet()) {
                if (!pos.equals(attempt.placement.target()) && TickThread.isTickThreadFor(level, pos)
                        && level.isLoadedAndInBounds(pos)) {
                    level.getChunkSource().blockChanged(pos);
                }
            }
        }
        return accepted;
    }

    /**
     * 水面物品的 useOn 只返回 PASS，实际使用需要独立射线，不能按本次命中使用。
     *
     * @param player 当前玩家
     * @return 当前可用的玩家，不满足原生放置条件时返回空值
     */
    private static @Nullable ServerPlayer eligiblePlayer(Player player) {
        if (!(player instanceof CraftPlayer craft)) {
            return null;
        }
        var handle = craft.getHandle();
        if (!TickThread.isTickThreadFor(handle) || !craft.isValid() || !craft.isConnected()
                || handle.isImmobile() || handle.isChangingDimension() || handle.isUsingItem()
                || !handle.mayBuild() || FoliaPlayerStorage.held(handle)) {
            return null;
        }
        var mode = handle.gameMode();
        if (mode != GameType.SURVIVAL && mode != GameType.CREATIVE) {
            return null;
        }
        var stack = handle.getItemInHand(InteractionHand.OFF_HAND);
        var features = handle.level().enabledFeatures();
        if (stack.isEmpty() || !(stack.getItem() instanceof BlockItem item)
                || item instanceof PlaceOnWaterBlockItem
                || (item instanceof GameMasterBlockItem && !handle.canUseGameMasterBlocks())
                || !stack.isItemEnabled(features) || !item.getBlock().isEnabled(features)
                || handle.getCooldowns().isOnCooldown(stack)
                || (!PLACING.isBound() && handle.getCooldowns().isOnCooldown(handle.getMainHandItem()))) {
            return null;
        }
        return handle;
    }

    /**
     * 先核对原生交互所需的区域归属和更新邻域的加载情况，再读取世界。
     * 只重现 #31 的只读判断，BlockItem.getPlacementState 会分发事件，留给实际使用执行。
     *
     * @param player 当前玩家
     * @param support 真实支撑方块
     * @param face 命中的面
     * @param hit 支撑方块内的相对命中点
     * @return 本次同步调用内可用的命中上下文和占格，无法放置时返回空值
     */
    private static @Nullable Placement prepare(Player player, Block support, BlockFace face, Vector hit) {
        if (PLACING.isBound()) {
            return null;
        }
        var handle = eligiblePlayer(player);
        if (handle == null || support.getWorld() != handle.level().getWorld()) {
            return null;
        }
        var direction = CraftBlock.blockFaceToNotch(face);
        // 与 #31 的原包检查一致。围栏等碰撞面可高出格顶，正向比较也排除非有限坐标。
        if (direction == null || !(Math.abs(hit.getX() - 0.5) < 1.0000001
                && Math.abs(hit.getY() - 0.5) < 1.0000001 && Math.abs(hit.getZ() - 0.5) < 1.0000001)) {
            return null;
        }
        var level = handle.level();
        var base = new BlockPos(support.getX(), support.getY(), support.getZ());
        if (!TickThread.isTickThreadFor(level, base.getX() >> 4, base.getZ() >> 4, 8)
                || !level.isInWorldBounds(base) || !level.isLoadedAndInBounds(base)
                || !handle.mayInteract(level, base) || FoliaContainerGuard.held(level, base)) {
            return null;
        }
        var region = level.getCurrentWorldData();
        if (region.captureBlockStates || region.captureTreeGeneration || region.captureDrops != null
                || !region.capturedBlockStates.isEmpty() || !region.capturedTileEntities.isEmpty()) {
            return null;
        }
        var point = Vec3.atLowerCornerOf(base).add(hit.getX(), hit.getY(), hit.getZ());
        var result = new BlockHitResult(point, direction, base, false);
        var context = new UseOnContext(handle, InteractionHand.OFF_HAND, result);
        var stack = context.getItemInHand();
        var item = (BlockItem) stack.getItem();
        var block = item.getBlock();
        var placement = new BlockPlaceContext(context);
        var target = placement.getClickedPos();
        if (!accessible(handle, level, base, target, null) || !placement.canPlace()
                || !handle.mayUseItemAt(target, direction, stack)) {
            return null;
        }
        if (item instanceof ScaffoldingBlockItem) {
            // 原生延伸分支可能沿脚手架向外查找并发送高度提示，只接受不走延伸分支的放置。
            if (level.getBlockState(target).is(block) || ScaffoldingBlock.getDistance(level, target) == 7) {
                return null;
            }
        } else {
            placement = item.updatePlacementContext(placement);
            if (placement == null || !target.equals(placement.getClickedPos())) {
                return null;
            }
        }
        // 混凝土粉末会触发成型事件，珊瑚会安排更新，土径可能推动实体，生长植株会消耗世界随机数。
        boolean uncertain = block instanceof ConcretePowderBlock || block instanceof GrowingPlantBlock
                || block instanceof PathBlock;
        BlockState state;
        if (uncertain || block instanceof CoralBlock) {
            state = block.defaultBlockState();
        } else if (item instanceof StandingAndWallBlockItem dual) {
            state = attachedState(dual, placement);
        } else {
            state = block.getStateForPlacement(placement);
        }
        if (state == null || (!uncertain && !state.canSurvive(level, target))) {
            return null;
        }
        var properties = stack.getOrDefault(DataComponents.BLOCK_STATE, BlockItemStateProperties.EMPTY);
        state = properties.apply(state);
        var collision = CollisionContext.placementContext(handle);
        if (!level.checkEntityCollision(state, handle, collision, target, true)) {
            return null;
        }
        Direction extension = null;
        BlockState extraState = null;
        if (block instanceof AbstractBedBlock) {
            extension = state.getValue(AbstractBedBlock.FACING);
            extraState = state.setValue(AbstractBedBlock.PART, BedPart.HEAD);
        } else if (block instanceof DoorBlock
                || (block instanceof DoublePlantBlock && !(block instanceof PitcherCropBlock))) {
            extension = Direction.UP;
            extraState = state.setValue(BlockStateProperties.DOUBLE_BLOCK_HALF, DoubleBlockHalf.UPPER);
            extraState = DoublePlantBlock.copyWaterloggedFrom(level, target.above(), extraState);
        } else if (block instanceof MossyCarpetBlock && level.getBlockState(target.above()).canBeReplaced()) {
            // 苔藓上层由实放时随机生成，预留占格但不伪造外形。
            extension = Direction.UP;
        }
        var extra = extension == null ? null : target.relative(extension);
        if (extra != null && (extra.equals(base) || !accessible(handle, level, base, target, extra)
                || !level.getBlockState(extra).canBeReplaced(placement)
                || (extraState != null && !level.checkEntityCollision(extraState, handle, collision, extra, true)))) {
            return null;
        }
        var prediction = new Prediction(uncertain ? null : state.asBlockData(),
                extension == null ? null : CraftBlock.notchToBlockFace(extension),
                extraState == null ? null : extraState.asBlockData(), target.equals(base));
        return new Placement(player, handle, context, target, extra, prediction, handle.gameMode());
    }

    /**
     * 复用物品的双形态注册关系与原生视线顺序，避免调用会发出可建造事件的物品方法。
     *
     * @return 第一种能附着的状态，无支撑时为空
     */
    private static @Nullable BlockState attachedState(StandingAndWallBlockItem item, BlockPlaceContext context) {
        var forms = new IdentityHashMap<net.minecraft.world.level.block.Block, Item>();
        item.registerBlocks(forms, item);
        forms.remove(item.getBlock());
        var wall = forms.keySet().iterator().next().getStateForPlacement(context);
        var vertical = item instanceof HangingSignItem ? Direction.UP : Direction.DOWN;
        var level = context.getLevel();
        var target = context.getClickedPos();
        for (var side : context.getNearestLookingDirections()) {
            if (side == vertical.getOpposite()) {
                continue;
            }
            var candidate = side == vertical ? item.getBlock().getStateForPlacement(context) : wall;
            if (candidate != null && candidate.canSurvive(level, target)
                    && (!(candidate.getBlock() instanceof WallHangingSignBlock sign)
                    || sign.canPlace(candidate, level, target))) {
                return candidate;
            }
        }
        return null;
    }

    /** #31 的交互半径单位为区块。加载检查覆盖主落点、支撑、附格及各自邻格。 */
    private static boolean accessible(ServerPlayer player, ServerLevel level, BlockPos base, BlockPos target,
                                      @Nullable BlockPos extra) {
        int chunkX = base.getX() >> 4;
        int chunkZ = base.getZ() >> 4;
        int x = target.getX();
        int z = target.getZ();
        boolean crossesChunk = (x >> 4) != chunkX || (z >> 4) != chunkZ;
        if (!TickThread.isTickThreadFor(level, chunkX, chunkZ, 8)
                || (crossesChunk && !TickThread.isTickThreadFor(level, x >> 4, z >> 4, 8))
                || !level.isInWorldBounds(base) || !level.isInWorldBounds(target)
                || !level.hasChunksAt(x - 2, z - 2, x + 2, z + 2)
                || !player.mayInteract(level, base) || !player.mayInteract(level, target)
                || FoliaContainerGuard.held(level, base) || FoliaContainerGuard.held(level, target)) {
            return false;
        }
        return extra == null || (TickThread.isTickThreadFor(level, extra.getX() >> 4, extra.getZ() >> 4, 8)
                && level.isInWorldBounds(extra) && player.mayInteract(level, extra)
                && !FoliaContainerGuard.held(level, extra));
    }

    /**
     * 本次同步调用的副手上下文和预期占格。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Placement(Player player, ServerPlayer handle, UseOnContext context, BlockPos target,
                             @Nullable BlockPos extra, Prediction prediction, GameType mode) {
    }

    /**
     * 保存进入 useOn 时的两手原栈和独立副本，仅用于比对。#31 在放置事件返回时只为组件补丁和
     * 数量仍相同的原栈提交扣料，所以即使是原地改名也必须在事件仍可撤回时拒绝。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.9.0
     * @version MC-1.13.0
     */
    private static final class Attempt {
        private final Placement placement;
        private final int slot;
        private final ItemStack main;
        private final ItemStack mainBefore;
        private final ItemStack offBefore;
        private final boolean bucket;
        private @Nullable BlockPlaceContext bucketContext;
        private @Nullable ItemStack bucketResult;
        private boolean pending;

        private Attempt(Placement placement) {
            this.placement = placement;
            slot = placement.handle().getInventory().getSelectedSlot();
            main = placement.handle().getMainHandItem();
            mainBefore = main.copy();
            offBefore = placement.context().getItemInHand().copy();
            bucket = offBefore.getItem() instanceof SolidBucketItem;
        }

        /** 外层原栈成功后才交付原生余物。不能覆盖回调已替换的副手。 */
        private boolean use() {
            var context = placement.context();
            var off = context.getItemInHand();
            var result = FoliaPlacementSequence.useStack(off, context, null);
            if (!(result instanceof InteractionResult.Success success) || !success.wasItemInteraction()
                    || !placement.target().equals(success.paperSuccessContext().placedPos())) {
                return false;
            }
            var replacement = bucket ? bucketResult : success.heldItemTransformedTo();
            var handle = placement.handle();
            if (replacement != null && replacement != off && placement.mode() == GameType.SURVIVAL
                    && handle.getItemInHand(InteractionHand.OFF_HAND) == off) {
                handle.setItemInHand(InteractionHand.OFF_HAND, replacement);
            }
            return true;
        }

        /** 双高物品可能先捕获上格，必须按完整位置集合核对。 */
        private boolean allows(BlockPlaceEvent event) {
            var handle = eligiblePlayer(placement.player());
            var context = placement.context();
            var off = context.getItemInHand();
            var target = placement.target();
            var extra = placement.extra();
            if (handle == null || handle != placement.handle() || handle.level() != context.getLevel()
                    || handle.gameMode() != placement.mode() || handle.getInventory().getItem(slot) != main
                    || handle.getItemInHand(InteractionHand.OFF_HAND) != off
                    || !ItemStack.matches(main, mainBefore) || !ItemStack.matches(off, offBefore)
                    || !main.getComponentsPatch().equals(mainBefore.getComponentsPatch())
                    || !off.getComponentsPatch().equals(offBefore.getComponentsPatch())
                    || !accessible(handle, handle.level(), context.getClickedPos(), target, extra)) {
                return false;
            }
            if (bucket) {
                // 首次工厂调用在原栈捕获结束之前，若监听器追加了邻格，由内层原生逻辑只撤回细雪。
                var captured = handle.level().getCurrentWorldData().capturedBlockStates;
                if (captured.size() != 1 || !captured.containsKey(target)) {
                    return false;
                }
            }
            var replaced = event instanceof BlockMultiPlaceEvent multi
                    ? multi.getReplacedBlockStates() : List.of(event.getBlockReplacedState());
            boolean foundTarget = false;
            boolean foundExtra = false;
            for (var old : replaced) {
                if (old.getWorld() != handle.level().getWorld()) {
                    return false;
                }
                var position = new BlockPos(old.getX(), old.getY(), old.getZ());
                if (target.equals(position) && !foundTarget) {
                    foundTarget = true;
                } else if (position.equals(extra) && !foundExtra) {
                    foundExtra = true;
                } else {
                    return false;
                }
            }
            return foundTarget && (extra == null || foundExtra || placement.prediction().extraState() == null);
        }
    }
}
