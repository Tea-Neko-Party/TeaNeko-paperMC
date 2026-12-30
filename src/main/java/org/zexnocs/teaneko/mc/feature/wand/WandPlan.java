package org.zexnocs.teaneko.mc.feature.wand;

import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.keys.tags.ItemTypeTagKeys;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.placement.FoliaPlacementBatch;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement.Prediction;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.view.PlaneSelection;

import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * 一次手杖选面的有序落点与结算快照。只在当前玩家实体域的同步调用栈中借用世界和方块，
 * 预览与右键各自重新选面，需逐格等候的批次另存位置和品样。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
final class WandPlan {
    private final UUID owner;
    private final World world;
    private final GameMode mode;
    private final int slot;
    private final ItemStack wand;
    private final ItemStack material;
    private final boolean sign;
    private final BlockFace face;
    private final Vector hit;
    private List<Cell> cells = List.of();
    private boolean shortOfMaterial;
    private boolean handChanged;

    private WandPlan(Player player, BlockFace face, Vector hit) {
        owner = player.getUniqueId();
        world = player.getWorld();
        mode = player.getGameMode();
        var inventory = player.getInventory();
        slot = inventory.getHeldItemSlot();
        wand = inventory.getItemInMainHand().clone();
        material = inventory.getItemInOffHand().clone();
        // 告示牌编辑不切换背包视图。普通与悬挂告示牌均只预览第一处，首次成功即交还输入。
        var item = TypedKey.create(RegistryKey.ITEM, material.getType().getKey());
        sign = Registry.ITEM.getTag(ItemTypeTagKeys.SIGNS).contains(item)
                || Registry.ITEM.getTag(ItemTypeTagKeys.HANGING_SIGNS).contains(item);
        this.face = face;
        this.hit = hit.clone();
    }

    /**
     * 仅从同材质且可以向外放置的底格继续广搜。材料不足时多确认一个有效格即可判定短缺。
     *
     * @param player 已核验游戏模式、两手物品身份和材料能力的玩家
     * @param anchor 已核验命中与触距的底块
     * @param face 点击的六向面
     * @param hit 相对底块的局部命中点
     * @param limit 本批配置上限
     * @param placement 只读预判与实际放置共用的原生入口
     * @return 仅包含本批有材料尝试的位置，无落点时返回空计划
     */
    static WandPlan plan(Player player, Block anchor, BlockFace face, Vector hit, int limit,
                         IFoliaBlockPlacement placement) {
        var plan = new WandPlan(player, face, hit);
        var origin = FoliaBlockPosition.capture(anchor);
        if (anchor.getWorld() != plan.world || !accessible(plan.world, origin, null)) {
            return plan;
        }
        var type = anchor.getType();
        int available = plan.mode == GameMode.CREATIVE ? limit : plan.material.getAmount();
        var selected = PlaneSelection.collect(PlaneSelection.Face.valueOf(face.name()), limit, available, offset -> {
            var pos = new FoliaBlockPosition(origin.worldId(), origin.x() + offset.dx(), origin.y() + offset.dy(),
                    origin.z() + offset.dz());
            Block support = anchor;
            if (!pos.equals(origin)) {
                if (!accessible(plan.world, pos, null)) {
                    return null;
                }
                support = plan.world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (support.getType() != type) {
                    return null;
                }
            }
            var expected = placement.preview(player, support, face, plan.hit);
            if (expected == null) {
                return null;
            }
            var target = expected.replacesSupport() ? pos : relative(pos, face);
            var extension = expected.extension();
            var extra = extension == null ? null : relative(target, extension);
            if (!accessible(plan.world, target, pos) || extra != null && !accessible(plan.world, extra, target)) {
                return null;
            }
            // 冻结预算内的每个底格。先前的床若被拒绝，床头位置仍可作为下一张床的落点。
            var block = expected.replacesSupport() ? support : support.getRelative(face);
            var second = extra == null || extension == null ? null : new Landing(extra, block.getRelative(extension));
            return new Cell(pos, support, type, new Landing(target, block), second, expected);
        });
        plan.cells = selected.cells();
        plan.shortOfMaterial = selected.shortOfMaterial();
        return plan;
    }

    /** @return 可确定外观的主格与附格，按尝试顺序排列。无可画状态时仍可实际放置 */
    Map<Block, BlockData> targets() {
        var targets = new LinkedHashMap<Block, BlockData>();
        var occupied = new HashSet<FoliaBlockPosition>();
        for (var cell : cells) {
            if (cell.overlaps(occupied)) {
                continue;
            }
            cell.occupy(occupied);
            var state = cell.expected().state();
            if (state != null) {
                targets.put(cell.target().block(), state.clone());
            }
            var extraState = cell.expected().extraState();
            if (cell.extra() != null && extraState != null) {
                targets.put(cell.extra().block(), extraState.clone());
            }
            if (sign) {
                break;
            }
        }
        return Collections.unmodifiableMap(targets);
    }

    /**
     * 只按冻结的顺序尝试。事件可以改变下一格、玩家或库存，拒绝一格不补位，换手则结束整批。
     * 副手由原生流程结算，首次确认成功才扣主手。后续异常直接交给交互入口，不回退先前的成功。
     *
     * @param player 本次右键的真实玩家
     * @param placement 每格重新执行权限、事件和原生扣料的入口
     * @return 已由原生流程确认的放置数
     */
    int place(Player player, IFoliaBlockPlacement placement) {
        var initialMenu = player.getOpenInventory().getTopInventory();
        var occupied = new HashSet<FoliaBlockPosition>();
        int placed = 0;
        boolean attempted = false;
        for (var cell : cells) {
            // CraftInventory 按实际容器比较，视图包装器换代不应打断同一菜单下的放置。
            if (!samePlayer(player) || !initialMenu.equals(player.getOpenInventory().getTopInventory())) {
                break;
            }
            var inventory = player.getInventory();
            var offhand = inventory.getItemInOffHand();
            int spent = mode == GameMode.CREATIVE ? 0 : placed;
            if (inventory.getHeldItemSlot() != slot || !matchesWand(wand, inventory.getItem(slot), spent > 0)
                    || offhand.getAmount() != material.getAmount() - spent || !material.isSimilar(offhand)) {
                handChanged = !attempted;
                break;
            }
            if (!placement.supports(player)) {
                break;
            }
            // 底块与新相邻的围栏、楼梯等可能自然改向，保留同材质支撑，由原生放置重新计算形态。
            var target = cell.target();
            var extra = cell.extra();
            if (cell.overlaps(occupied) || !accessible(world, cell.position(), null)
                    || !accessible(world, target.position(), cell.position())
                    || extra != null && !accessible(world, extra.position(), target.position())
                    || cell.type() != cell.support().getType() || !target.unchanged()
                    || extra != null && !extra.unchanged()) {
                continue;
            }
            attempted = true;
            if (!placement.place(player, cell.support(), face, hit, cell.expected())) {
                continue;
            }
            cell.occupy(occupied);
            placed++;
            if (placed == 1 && mode == GameMode.SURVIVAL) {
                // 放置事件可能只切换了选中槽。仍从原槽结算一次，但绝不覆盖被换入的新物品。
                if (!samePlayer(player) || !matchesWand(wand, inventory.getItem(slot), false)) {
                    break;
                }
                int remaining = wand.getAmount() - 1;
                inventory.setItem(slot, remaining == 0 ? null : wand.asQuantity(remaining));
            }
            if (sign) {
                break;
            }
        }
        return placed;
    }

    /** @return 零成功时的提示键。实际尝试过的拒绝不推断原因，未知外观仍算候选。 */
    String failureKey() {
        if (cells.isEmpty()) {
            return "wand.teaneko.no_target";
        }
        return handChanged ? "wand.teaneko.changed" : "wand.teaneko.blocked";
    }

    /**
     * @param placed 本批确认成功的格数
     * @return 是否已有成功格，但材料不足或实际完成数低于预定格数
     */
    boolean partial(int placed) {
        return !sign && placed > 0 && (shortOfMaterial || placed < cells.size());
    }

    /** 核验玩家仍在原执行域、世界和模式，避免回调中切换世界后使用旧库存。 */
    private boolean samePlayer(Player player) {
        return Bukkit.isOwnedByCurrentRegion(player) && player.isOnline() && player.isValid() && !player.isDead()
                && owner.equals(player.getUniqueId()) && player.getWorld() == world && player.getGameMode() == mode;
    }

    /** 仅当本批已消耗最后一把时允许原槽为空。 */
    private static boolean matchesWand(ItemStack wand, @Nullable ItemStack current, boolean paid) {
        int count = wand.getAmount() - (paid ? 1 : 0);
        return count == 0 ? current == null || current.isEmpty()
                : current != null && current.getAmount() == count && wand.isSimilar(current);
    }

    private static FoliaBlockPosition relative(FoliaBlockPosition pos, BlockFace direction) {
        return new FoliaBlockPosition(pos.worldId(), pos.x() + direction.getModX(),
                pos.y() + direction.getModY(), pos.z() + direction.getModZ());
    }

    /** 同一次连续核验中，同区块只查一次归属与加载状态。每次放置事件返回后重新判断。 */
    private static boolean accessible(World world, FoliaBlockPosition pos, @Nullable FoliaBlockPosition checked) {
        if (pos.y() < world.getMinHeight() || pos.y() >= world.getMaxHeight()) {
            return false;
        }
        return checked != null && pos.chunkX() == checked.chunkX() && pos.chunkZ() == checked.chunkZ()
                || Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                && world.isChunkLoaded(pos.chunkX(), pos.chunkZ());
    }

    /**
     * 单格付费材料的原始选面预算。只保存原始位置、完整物品快照和方块数据，
     * 每次回到原连接的实体域重新取块。拒绝只跳过该格，不追加预算外位置。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.13.0
     * @version MC-1.13.0
     */
    static final class Paid {
        private final FoliaBlockPosition anchor;
        private final Material type;
        private final int slot;
        private final ItemStack wand;
        private final ItemStack material;
        private final BlockFace face;
        private final Vector hit;
        private final List<Step> steps;
        private final boolean shortOfMaterial;
        private int cursor;
        int placed;
        volatile boolean stopped;

        Paid(WandPlan plan, Block anchor) {
            this.anchor = FoliaBlockPosition.capture(anchor);
            type = anchor.getType();
            slot = plan.slot;
            wand = plan.wand;
            material = plan.material;
            face = plan.face;
            hit = plan.hit;
            steps = plan.cells.stream().map(cell -> new Step(cell.position(), cell.target().position(),
                    cell.target().before(), cell.expected())).toList();
            shortOfMaterial = plan.shortOfMaterial;
        }

        /**
         * @param player 本批的原连接玩家
         * @param placement 当前启用的原生副手入口
         * @return 已受理格的最终结果，预算用完或现场不再匹配时为空
         */
        @Nullable CompletionStage<Boolean> next(Player player, IFoliaBlockPlacement placement) {
            while (!stopped && cursor < steps.size()) {
                if (!Bukkit.isOwnedByCurrentRegion(player) || !player.isOnline() || !player.isValid() || player.isDead()
                        || player.getGameMode() != GameMode.SURVIVAL
                        || !anchor.worldId().equals(player.getWorld().getUID())) {
                    stopped = true;
                    return null;
                }
                var inventory = player.getInventory();
                var off = inventory.getItemInOffHand();
                var world = player.getWorld();
                if (inventory.getHeldItemSlot() != slot || !matchesWand(wand, inventory.getItem(slot), placed > 0)
                        || off.getAmount() != material.getAmount() - placed || !material.isSimilar(off)
                        || !placement.supports(player) || !accessible(world, anchor, null)
                        || world.getBlockAt(anchor.x(), anchor.y(), anchor.z()).getType() != type) {
                    stopped = true;
                    return null;
                }
                var step = steps.get(cursor++);
                var pos = step.position();
                if (!accessible(world, pos, anchor) || !accessible(world, step.target(), pos)) {
                    stopped = true;
                    return null;
                }
                var support = world.getBlockAt(pos.x(), pos.y(), pos.z());
                var target = step.expected().replacesSupport() ? support : support.getRelative(face);
                if (support.getType() != type || !step.before().equals(target.getBlockData())) {
                    continue;
                }
                var batch = new FoliaPlacementBatch(anchor, player, placed == 0, () -> !stopped);
                boolean accepted = batch.scope().call(() -> placement.place(player, support, face, hit, step.expected()));
                var committed = batch.committed();
                if (accepted != (committed != null)) {
                    throw new IllegalStateException("原生放置结果与本格扣件交接不一致。");
                }
                if (committed != null) {
                    return committed;
                }
                // #31 忽略 revertPlace 的布尔结果。只有确认原格已还原，拒绝才可跳至下一格。
                if (!accessible(world, step.target(), null) || !step.before().equals(target.getBlockData())) {
                    stopped = true;
                }
            }
            return null;
        }

        /** @return 是否需要反馈本批的部分成功数 */
        boolean partial() {
            return placed > 0 && (shortOfMaterial || placed < steps.size());
        }

        /** @return 仅为零成功的批次提供提示键 */
        String failureKey() {
            return steps.isEmpty() ? "wand.teaneko.no_target" : "wand.teaneko.blocked";
        }

        /**
         * 冻结预算中的一个底格和单格目标。原生桥会在落地时重新校验占格和权限。
         *
         * @author zExNocs
         * @date 2026/12/30
         * @since MC-1.13.0
         * @version MC-1.13.0
         */
        private record Step(FoliaBlockPosition position, FoliaBlockPosition target, BlockData before,
                            Prediction expected) {
        }
    }

    /**
     * 保留落点的原始状态。放置前发生变动时跳过整次尝试。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Landing(FoliaBlockPosition position, Block block, BlockData before) {
        Landing(FoliaBlockPosition position, Block block) {
            this(position, block, block.getBlockData());
        }

        boolean unchanged() {
            return before.equals(block.getBlockData());
        }
    }

    /**
     * 一件材料的一次原生放置，门或床的附格不单独消耗预算。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Cell(FoliaBlockPosition position, Block support, Material type, Landing target,
                        @Nullable Landing extra, Prediction expected) {
        boolean overlaps(Set<FoliaBlockPosition> occupied) {
            return occupied.contains(target.position()) || extra != null && occupied.contains(extra.position());
        }

        /** 预览按假定成功的顺序占位，实放只登记已获原生确认的整件物品。 */
        void occupy(Set<FoliaBlockPosition> occupied) {
            occupied.add(target.position());
            if (extra != null) {
                occupied.add(extra.position());
            }
        }
    }
}
