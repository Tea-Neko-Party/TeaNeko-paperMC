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
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement.Prediction;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.bukkit.block.BlockFace.*;

/**
 * 一次手杖选面的有序落点与结算快照。只在当前玩家实体域的同步调用栈中借用世界和方块，
 * 预览与右键各自重新选面，不跨回调保存计划。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class WandPlan {
    private static final List<BlockFace> DIRECTIONS = List.of(UP, NORTH, EAST, SOUTH, WEST, DOWN);
    private final UUID owner;
    private final World world;
    private final GameMode mode;
    private final int slot;
    private final ItemStack wand;
    private final ItemStack material;
    private final boolean sign;
    private final BlockFace face;
    private final Vector hit;
    private final List<Cell> cells = new ArrayList<>();
    private boolean shortOfMaterial;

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
        if (anchor.getWorld() != plan.world || !plan.accessible(origin, null)) {
            return plan;
        }
        var type = anchor.getType();
        var queue = new ArrayDeque<FoliaBlockPosition>();
        var seen = new HashSet<FoliaBlockPosition>();
        queue.add(origin);
        seen.add(origin);
        while (!queue.isEmpty()) {
            var pos = queue.remove();
            Block support = anchor;
            if (!pos.equals(origin)) {
                if (!plan.accessible(pos, null)) {
                    continue;
                }
                support = plan.world.getBlockAt(pos.x(), pos.y(), pos.z());
                if (support.getType() != type) {
                    continue;
                }
            }
            var expected = placement.preview(player, support, face, plan.hit);
            if (expected == null) {
                continue;
            }
            var target = expected.replacesSupport() ? pos : relative(pos, face);
            var extension = expected.extension();
            var extra = extension == null ? null : relative(target, extension);
            if (!plan.accessible(target, pos) || extra != null && !plan.accessible(extra, target)) {
                continue;
            }
            if (plan.mode == GameMode.SURVIVAL && plan.cells.size() == plan.material.getAmount()) {
                plan.shortOfMaterial = true;
                break;
            }
            // 冻结预算内的每个底格。先前的床若被拒绝，床头位置仍可作为下一张床的落点。
            var block = expected.replacesSupport() ? support : support.getRelative(face);
            var second = extra == null || extension == null ? null : new Landing(extra, block.getRelative(extension));
            plan.cells.add(new Cell(pos, support, type, new Landing(target, block), second, expected));
            if (plan.cells.size() >= limit) {
                break;
            }
            for (var direction : DIRECTIONS) {
                if (direction == face || direction == face.getOppositeFace()) {
                    continue;
                }
                var next = relative(pos, direction);
                if (seen.add(next)) {
                    queue.add(next);
                }
            }
        }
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
        for (var cell : cells) {
            // CraftInventory 按实际容器比较，视图包装器换代不应打断同一菜单下的放置。
            if (!samePlayer(player) || !initialMenu.equals(player.getOpenInventory().getTopInventory())) {
                break;
            }
            var inventory = player.getInventory();
            var offhand = inventory.getItemInOffHand();
            int spent = mode == GameMode.CREATIVE ? 0 : placed;
            if (inventory.getHeldItemSlot() != slot || !matchesWand(inventory.getItem(slot), spent > 0)
                    || offhand.getAmount() != material.getAmount() - spent || !material.isSimilar(offhand)
                    || !placement.supports(player)) {
                break;
            }
            // 底块与新相邻的围栏、楼梯等可能自然改向，保留同材质支撑，由原生放置重新计算形态。
            var target = cell.target();
            var extra = cell.extra();
            if (cell.overlaps(occupied) || !accessible(cell.position(), null)
                    || !accessible(target.position(), cell.position())
                    || extra != null && !accessible(extra.position(), target.position())
                    || cell.type() != cell.support().getType() || !target.unchanged()
                    || extra != null && !extra.unchanged()) {
                continue;
            }
            if (!placement.place(player, cell.support(), face, hit, cell.expected())) {
                continue;
            }
            cell.occupy(occupied);
            placed++;
            if (placed == 1 && mode == GameMode.SURVIVAL) {
                // 放置事件可能只切换了选中槽。仍从原槽结算一次，但绝不覆盖被换入的新物品。
                if (!samePlayer(player) || !matchesWand(inventory.getItem(slot), false)) {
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
    private boolean matchesWand(@Nullable ItemStack current, boolean paid) {
        int count = wand.getAmount() - (paid ? 1 : 0);
        return count == 0 ? current == null || current.isEmpty()
                : current != null && current.getAmount() == count && wand.isSimilar(current);
    }

    private static FoliaBlockPosition relative(FoliaBlockPosition pos, BlockFace direction) {
        return new FoliaBlockPosition(pos.worldId(), pos.x() + direction.getModX(),
                pos.y() + direction.getModY(), pos.z() + direction.getModZ());
    }

    /** 同一次连续核验中，同区块只查一次归属与加载状态。每次放置事件返回后重新判断。 */
    private boolean accessible(FoliaBlockPosition pos, @Nullable FoliaBlockPosition checked) {
        if (pos.y() < world.getMinHeight() || pos.y() >= world.getMaxHeight()) {
            return false;
        }
        return checked != null && pos.chunkX() == checked.chunkX() && pos.chunkZ() == checked.chunkZ()
                || Bukkit.isOwnedByCurrentRegion(world, pos.chunkX(), pos.chunkZ())
                && world.isChunkLoaded(pos.chunkX(), pos.chunkZ());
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
