package org.zexnocs.teaneko.mc.core.placement;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.NullMarked;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.BooleanSupplier;

/**
 * 一批副手放置中当前格的付款信息。一次同步原生调用只交接一个完成阶段，
 * 后续格必须重新读取工具整叠，不能把上一格的资格带入新的事件。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
@NullMarked
public final class FoliaPlacementBatch {
    private static final ScopedValue<FoliaPlacementBatch> ACTIVE = ScopedValue.newInstance();
    private final FoliaBlockPosition anchor;
    private final UUID owner;
    private final int toolSlot;
    private final ItemStack tool;
    private final boolean first;
    private final BooleanSupplier active;
    private @Nullable CompletionStage<Boolean> committed;

    /**
     * @param anchor 本批原始点击的底格
     * @param player 本格玩家，仅在实体域借用以取身份、快捷栏槽和主手全叠
     * @param first 是否仍需在成交时一并消耗一件工具
     * @param active 检查原批次尚未因换窗、切槽、离线等事件失效，不持有玩家活对象
     */
    public FoliaPlacementBatch(FoliaBlockPosition anchor, Player player, boolean first, BooleanSupplier active) {
        this.anchor = anchor;
        owner = player.getUniqueId();
        var inventory = player.getInventory();
        toolSlot = inventory.getHeldItemSlot();
        tool = inventory.getItemInMainHand().clone();
        this.first = first;
        this.active = active;
    }

    /** @return 本格原生放置调用的同步作用域 */
    public ScopedValue.Carrier scope() {
        return ScopedValue.where(ACTIVE, this);
    }

    /** @return 正在放置的本格信息，普通放置为空 */
    public static @Nullable FoliaPlacementBatch current() {
        return ACTIVE.isBound() ? ACTIVE.get() : null;
    }

    /** @return 原始点击的底格，整批按这一格复验触距 */
    public FoliaBlockPosition anchor() {
        return anchor;
    }

    /** @return 本批原主手的槽号 */
    public int toolSlot() {
        return toolSlot;
    }

    /** @return 本格主手全叠副本，前格耗尽后为空叠 */
    public ItemStack tool() {
        return tool.clone();
    }

    /** @return 本格成交时是否需要同时扣除工具 */
    public boolean first() {
        return first;
    }

    /**
     * @param player 原连接实体域的当前玩家
     * @return 批次未被中断且仍是同玩家、同世界、同一选槽。原手品样与权限由扣件请求另行核对
     */
    public boolean valid(Player player) {
        return active.getAsBoolean() && owner.equals(player.getUniqueId())
                && anchor.worldId().equals(player.getWorld().getUID())
                && toolSlot == player.getInventory().getHeldItemSlot();
    }

    /**
     * @param committed 仅当原票成交且本格激活后才返回真，失败或结果不明停止余下位置
     * @throws IllegalStateException 重复交接或已离开本格
     */
    public void defer(CompletionStage<Boolean> committed) {
        if (current() != this || this.committed != null) {
            throw new IllegalStateException("批量放置的本格已交接或不在放置作用域内。");
        }
        this.committed = Objects.requireNonNull(committed, "放置交接缺少完成阶段。");
    }

    /** @return 已交接的完成阶段，尚未预留时为空 */
    public @Nullable CompletionStage<Boolean> committed() {
        return committed;
    }
}
