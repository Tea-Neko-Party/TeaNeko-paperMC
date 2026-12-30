package org.zexnocs.folia.placement;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.bukkit.event.block.BlockBreakEvent;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.zexnocs.folia.storage.FoliaContainerGuard;
import org.zexnocs.folia.storage.chunk.FoliaChunkStorage;
import org.zexnocs.folia.storage.player.FoliaPlayerStorage;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaRemoval;

import static net.minecraft.network.protocol.game.ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK;

/**
 * 一次真实主手命中在所属区域内同步取得的拆除资格。原生挖掘、破坏事件和移块分别消费自己的入口，
 * 即使监听器以同一玩家、同一格重入也不能借用。原生调用结束后不保留活对象。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.12.0
 * @version MC-1.13.0
 */
@NullMarked
public final class FoliaNativeRemoval {
    private static final ScopedValue<FoliaNativeRemoval> ACTIVE = ScopedValue.newInstance();
    private final FoliaPlacementSequence.Click click;
    private final ServerPlayer player;
    private final ServerLevel level;
    private final BlockPos pos;
    private final BlockState state;
    private final GameType mode;
    private final IFoliaRemoval removal;
    private Stage stage = Stage.RESERVED;
    private boolean permission = true;
    private boolean notified;

    FoliaNativeRemoval(FoliaPlacementSequence.Click click, BlockState state, IFoliaRemoval removal) {
        this.click = click;
        this.player = click.player();
        this.level = player.level();
        this.pos = click.hit().getBlockPos().immutable();
        this.state = state;
        this.mode = player.gameMode();
        this.removal = removal;
    }

    /** @return 当前同步调用的资格，普通挖掘不持有资格 */
    public static @Nullable FoliaNativeRemoval current() {
        return ACTIVE.isBound() ? ACTIVE.get() : null;
    }

    /**
     * 移块触发的物理回调早于持久标记。先按本次原生调用保护原格，随后只认该区块仍未清除的标记。
     * 区块写入口直接检查实际写入对象，其余入口只借用已加载区块。非所属线程不读取持久数据。
     *
     * @param world 原生操作的世界
     * @param target 实际落点
     * @param chunk 直接写入的区块，其他入口传空
     * @return 落点正处于移块或等待取证清标期间，禁止回填
     */
    public static boolean protectedAt(Level world, BlockPos target, @Nullable LevelChunk chunk) {
        return protectedAt(world, target, chunk, false, null);
    }

    /**
     * @param world 原生操作世界
     * @param target 即将破坏或搬离的原格
     * @return 双格标记是否要求在破坏事件、掉落或搬运前拒绝本次操作
     */
    public static boolean protectedAir(Level world, BlockPos target) {
        return protectedAt(world, target, null, true, null);
    }

    /**
     * @param world 原生操作世界
     * @param target 即将写入的位置
     * @param chunk 直接写入的区块，世界入口传空
     * @param state 即将写入的原生状态
     * @return 是否拒绝更换方块，包括双格待办期间写入普通空气
     */
    public static boolean blocksChange(Level world, BlockPos target, @Nullable LevelChunk chunk, BlockState state) {
        return protectedAt(world, target, chunk, state.is(Blocks.AIR), state);
    }

    /** 单格原生移除本身需要写入空气。双格恢复的例外仅限世界和区块写入，不适用于事前判断。 */
    private static boolean protectedAt(Level world, BlockPos target, @Nullable LevelChunk chunk, boolean air,
                                       @Nullable BlockState state) {
        var active = current();
        if (!air && active != null && active.level == world && active.pos.equals(target)
                && (active.stage == Stage.MOVING || active.stage == Stage.REMOVED)) {
            return true;
        }
        if (!(world instanceof ServerLevel level) || !FoliaRefillGuard.registered()
                || !TickThread.isTickThreadFor(level, target)) {
            return false;
        }
        int x = target.getX();
        int z = target.getZ();
        var loaded = chunk != null ? chunk : level.getChunkIfLoadedImmediately(x >> 4, z >> 4);
        return loaded != null && FoliaRefillGuard.protectedAt(loaded.persistentDataContainer, x, target.getY(), z,
                air, state != null && FoliaRefillGuard.replacing() ? state.asBlockData() : null, chunk != null);
    }

    /** 原包已经确认预测序号。这里只调用游戏模式，不再提交动作包或单独确认预测。 */
    void run() {
        if (!valid() || player.gameMode.captureSentBlockEntities || level.getCurrentWorldData().captureDrops != null) {
            removal.denied(false);
            return;
        }
        var region = level.getCurrentWorldData();
        var game = player.gameMode;
        boolean captured = game.capturedBlockEntity;
        if (!removal.begin()) {
            return;
        }
        try {
            ScopedValue.where(ACTIVE, this).run(() -> game.handleBlockBreakAction(pos, START_DESTROY_BLOCK,
                    click.hit().getDirection(), level.getMaxY(), click.sequence()));
        } finally {
            game.capturedBlockEntity = captured;
            // #31 在 playerWillDestroy 前开始捕获，移块失败提前返回和监听器异常都会绕过原版清理点。
            if (stage == Stage.APPROVED || stage == Stage.MOVING || stage == Stage.REMOVED) {
                region.captureDrops = null;
            }
            if (stage != Stage.MOVING && stage != Stage.REMOVED) {
                removal.abort();
                if (!notified) {
                    removal.denied(permission);
                }
            }
        }
    }

    /** @return 玩家、原栈、载体和 #31 动作包要求的已加载邻域仍属于此次操作 */
    private boolean valid() {
        if (!TickThread.isTickThreadFor(player) || player.level() != level || player.gameMode() != mode
                || mode != GameType.SURVIVAL && mode != GameType.CREATIVE
                || player.getAbilities().instabuild != (mode == GameType.CREATIVE)
                || !player.getBukkitEntity().isConnected() || !player.getBukkitEntity().isValid()
                || !player.connection.hasClientLoaded() || player.isImmobile() || player.isChangingDimension()
                || player.gameMode.hasDelayedDestroy || FoliaPlayerStorage.held(player) || !click.unchanged()
                || !TickThread.isTickThreadFor(level, pos.getX() >> 4, pos.getZ() >> 4, 8)
                || !level.isInWorldBounds(pos) || !level.isLoadedAndInBounds(pos)
                || !player.isWithinBlockInteractionRange(pos, 1.0) || FoliaContainerGuard.held(level, pos)
                || state.isAir() || level.getBlockState(pos) != state) {
            return false;
        }
        var region = level.getCurrentWorldData();
        return !region.captureBlockStates && !region.captureTreeGeneration
                && region.capturedBlockStates.isEmpty() && region.capturedTileEntities.isEmpty();
    }

    /**
     * @param actor 游戏模式持有的玩家
     * @param world 动作实际执行的世界
     * @param target 挖掘格
     * @param action 原生动作
     * @param face 命中面
     * @param sequence 原包预测序号
     * @return 是否首次进入原包指定的挖掘
     */
    public boolean start(ServerPlayer actor, ServerLevel world, BlockPos target,
                         ServerboundPlayerActionPacket.Action action, Direction face, int sequence) {
        if (stage != Stage.RESERVED || actor != player || world != level || !pos.equals(target)
                || action != START_DESTROY_BLOCK || face != click.hit().getDirection() || sequence != click.sequence()) {
            return false;
        }
        stage = Stage.DIGGING;
        return true;
    }

    /** @return 真实挖掘已走到原版的瞬破或创造破坏分支 */
    public boolean permit() {
        if (stage != Stage.DIGGING || !valid() || level.getCurrentWorldData().captureDrops != null) {
            permission = false;
            return false;
        }
        stage = Stage.PERMITTED;
        return true;
    }

    /**
     * @param actor 实际破坏玩家
     * @param world 原版破坏世界
     * @param target 实际破坏格
     * @return 是否消费了原版授予的一次破坏入口
     */
    public boolean enter(ServerPlayer actor, ServerLevel world, BlockPos target) {
        if (stage != Stage.PERMITTED || actor != player || world != level || !pos.equals(target)) {
            return false;
        }
        stage = Stage.BREAKING;
        return true;
    }

    /**
     * @param event 原版创建的破坏事件
     * @return 所有监听器都已执行，仍允许原操作者拆除并取得应返物品
     */
    public boolean dispatch(BlockBreakEvent event) {
        boolean restricted = event.isCancelled();
        if (stage != Stage.BREAKING || event.getPlayer() != player.getBukkitEntity()
                || !FoliaPlacementUse.dispatchBreak(event, removal) || restricted
                || event.isCancelled() || !event.isDropItems()) {
            return false;
        }
        permission = false;
        if (!valid() || level.getCurrentWorldData().captureDrops != null) {
            return false;
        }
        event.setExpToDrop(0);
        stage = Stage.APPROVED;
        return true;
    }

    /**
     * 原生移块的唯一调用点。进入移块后出现异常且未能确定结果，保留原票并隔离该区块。
     *
     * @param world 原版实际移块世界
     * @param target 原版实际移块位置
     * @param moving 原生移动标志
     * @return 原生移块成功且身份和标记均已同步交接
     */
    public boolean remove(ServerLevel world, BlockPos target, boolean moving) {
        if (stage != Stage.APPROVED || world != level || !pos.equals(target) || !valid()
                || !FoliaChunkStorage.beginRemoval(level, pos)) {
            return false;
        }
        Throwable uncertain = null;
        try {
            if (!removal.verify()) {
                notified = true;
                return false;
            }
            stage = Stage.MOVING;
            if (!world.removeBlock(target, moving)) {
                if (!world.isLoadedAndInBounds(target) || world.getBlockState(target) != state) {
                    throw new IllegalStateException("原生移块报告失败，但原格状态已变化：" + target);
                }
                stage = Stage.APPROVED;
                return false;
            }
            stage = Stage.REMOVED;
            removal.removed();
            return true;
        } catch (RuntimeException | Error failure) {
            if (stage == Stage.MOVING || stage == Stage.REMOVED) {
                uncertain = failure;
                if (stage == Stage.MOVING) {
                    removal.failed(failure);
                }
            }
            throw failure;
        } finally {
            FoliaChunkStorage.endRemoval(level, pos, uncertain);
        }
    }

    /** @return 是否已实际移块，失败时原版必须在扣耐久之前返回 */
    public boolean removed() {
        return stage == Stage.REMOVED;
    }

    /** @return 原生物理更新完成后仍为命中时的玩家、世界与主手，才能执行本次工具行为 */
    public boolean originalTool() {
        return player.level() == level && player.getBukkitEntity().isConnected() && click.unchanged();
    }

    /**
     * MOVING 和 REMOVED 开始以后，只有明确的原生移块失败能回到可撤销状态。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.12.0
     * @version MC-1.12.0
     */
    private enum Stage {
        RESERVED, DIGGING, PERMITTED, BREAKING, APPROVED, MOVING, REMOVED
    }
}
