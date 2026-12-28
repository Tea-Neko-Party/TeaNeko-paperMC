package org.zexnocs.teaneko.mc.core.npc.movement;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Vehicle;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.npc.movement.NpcTerrain.Cell;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * 单个站姿人形在一次跟随期间的短步控制。调用方串行驱动，只有所属实体域能借用真身。
 * 算路只接收不可变快照，结果由本轮下一次实体回调取用，不向旧实体投递动作。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public final class FoliaNpcMovement implements AutoCloseable {
    private static final double STOP = 2;
    private static final double START = 4;
    private static final double LIMIT = 32;
    private static final double SPEED = 0.18;
    private static final int STALL_TICKS = 10;
    private static final int RECHECK_TICKS = 20;
    private final FoliaExecutionService execution;
    private final ArrayDeque<Cell> path = new ArrayDeque<>();
    private @Nullable CompletableFuture<List<Cell>> search;
    private @Nullable NpcTerrain terrain;
    private @Nullable Target destination;
    private @Nullable Status waiting;
    private int recheck;
    private boolean following;
    private boolean moving;
    private int stalled;
    private double lastX;
    private double lastZ;

    /**
     * @param execution 本轮插件的执行服务
     */
    public FoliaNpcMovement(FoliaExecutionService execution) {
        this.execution = execution;
    }

    /**
     * 在实体域每刻调用。调用者先复核真身代次和主人连接，过期、死亡或离线时传空。
     *
     * @param body 本轮真身
     * @param owner 最新的有效位置
     * @return 当前状态与实际行走标志
     */
    public Step tick(Mannequin body, @Nullable Target owner) {
        if (owner == null) {
            return reset(body, Status.NO_OWNER);
        }
        var feet = body.getLocation();
        var world = feet.getWorld();
        if (!world.getUID().equals(owner.worldId())) {
            return reset(body, Status.OTHER_WORLD);
        }
        double x = feet.getX();
        double z = feet.getZ();
        double dx = owner.x() - x;
        double dz = owner.z() - z;
        double distance = Math.hypot(dx, dz);
        if (distance > LIMIT) {
            return reset(body, Status.TOO_FAR);
        }
        if (Math.abs(owner.y() - feet.getY()) > 0.01 || body.isInsideVehicle()) {
            return reset(body, Status.UNSAFE);
        }
        if (distance <= STOP || !following && distance <= START) {
            return reset(body, Status.NEAR);
        }
        following = true;
        if (terrain != null && (terrain.y() != feet.getBlockY()
                || search != null && !terrain.origin().equals(new Cell(feet.getBlockX(), feet.getBlockZ())))) {
            clearRoute();
        }
        boolean walked = moving && Math.hypot(x - lastX, z - lastZ) > 0.001;
        stalled = moving && !walked ? stalled + 1 : 0;
        if (stalled >= STALL_TICKS) {
            clearRoute();
            if (!safeFloor(feet, body, 0, 0)) {
                return reset(body, Status.UNSAFE);
            }
            terrain = sample(feet);
            destination = owner;
            waiting = Status.STUCK;
            recheck = RECHECK_TICKS;
        }
        NpcTerrain checked = null;
        if (waiting != null) {
            boolean changed = destination != null
                    && Math.hypot(owner.x() - destination.x(), owner.z() - destination.z()) >= 1;
            if (--recheck <= 0) {
                checked = sample(feet);
                recheck = RECHECK_TICKS;
                if (!changed && checked.equals(terrain)) {
                    return brake(body, waiting);
                }
            } else if (!changed || !safeFloor(feet, body, dx * SPEED * 2 / distance, dz * SPEED * 2 / distance)) {
                return brake(body, waiting);
            }
            clearRoute();
        }
        if (search != null) {
            if (!search.isDone()) {
                return brake(body, Status.PLANNING);
            }
            var completed = search;
            search = null;
            path.addAll(completed.getNow(List.of()));
            if (path.isEmpty()) {
                waiting = Status.BLOCKED;
                recheck = RECHECK_TICKS;
                return brake(body, waiting);
            }
        }
        // 主人跨格时仍可继续有用的绕行。每次从格心重算会让本体在墙边反复退回原点。
        if (!path.isEmpty() && terrain != null && path.getLast().distance(owner.x(), owner.z())
                >= terrain.origin().distance(owner.x(), owner.z())) {
            clearRoute();
        }
        while (!path.isEmpty()) {
            var point = path.getFirst();
            double nextX = point.x() + 0.5 - x;
            double nextZ = point.z() + 0.5 - z;
            double length = Math.hypot(nextX, nextZ);
            if (length > 0.04) {
                dx = nextX;
                dz = nextZ;
                distance = length;
                break;
            }
            path.removeFirst();
        }
        // 覆盖下一步和额外一刻的刹车余量，转弯时不超出目标格心。
        double reach = Math.min(distance, SPEED * 2) / distance;
        if (!safeFloor(feet, body, dx * reach, dz * reach)) {
            if (!safeFloor(feet, body, 0, 0)) {
                return reset(body, Status.UNSAFE);
            }
            var snapshot = checked == null ? sample(feet) : checked;
            if (!path.isEmpty() && snapshot.equals(terrain)) {
                waiting = Status.BLOCKED;
                recheck = RECHECK_TICKS;
                return brake(body, waiting);
            }
            path.clear();
            terrain = snapshot;
            destination = owner;
            var paused = brake(body, Status.PLANNING);
            search = execution.supplyAsync(() -> snapshot.detour(owner.x(), owner.z(), STOP)).toCompletableFuture();
            return paused;
        }
        var swept = body.getBoundingBox().expandDirectional(dx * reach, 0, dz * reach);
        if (!vacant(world, swept, body)) {
            return brake(body, Status.BLOCKED);
        }
        double scale = Math.min(SPEED, distance) / distance;
        body.setRotation((float) Math.toDegrees(Math.atan2(-dx, dz)), 0);
        body.setImmovable(false);
        body.setVelocity(new Vector(dx * scale, 0, dz * scale));
        lastX = x;
        lastZ = z;
        moving = true;
        return new Step(Status.FOLLOWING, walked);
    }

    /**
     * 在实体域撤销当前追踪并固定真身，静止时无需继续调度。
     *
     * @param body 本轮真身
     * @return 静止状态
     */
    public Step stop(Mannequin body) {
        return reset(body, Status.STAY);
    }

    private Step reset(Mannequin body, Status status) {
        following = false;
        clearRoute();
        return brake(body, status);
    }

    /** 等待期间同样制动，保留跟随意图和有效路线。 */
    private Step brake(Mannequin body, Status status) {
        moving = false;
        if (!body.isImmovable() || !body.getVelocity().isZero()) {
            body.setVelocity(new Vector());
            body.setImmovable(true);
        }
        return new Step(status, false);
    }

    /** 未运行的搜索随完成阶段取消，已运行的纯计算不持有本体，结果不再读取。 */
    private void clearRoute() {
        if (search != null) {
            search.cancel(false);
            search = null;
        }
        path.clear();
        terrain = null;
        destination = null;
        waiting = null;
    }

    /** 由会话串行调用，允许在退休回调中撤销待算任务，不接触真身。 */
    @Override
    public void close() {
        clearRoute();
        following = false;
        moving = false;
    }

    /**
     * 在锚点所属区域检查站姿支撑、两格净空和实体占用。创建前按原生站姿尺寸检查。
     *
     * @param feet 待落脚的位置
     * @param self 原地停留时排除的真身，创建和恢复传空
     * @return 能确认安全且未被占用时为真
     */
    public static boolean safeAnchor(Location feet, @Nullable Mannequin self) {
        if (!safeFloor(feet, self, 0, 0)) {
            return false;
        }
        double half = self == null ? 0.3F : self.getWidth() / 2;
        double height = self == null ? 1.8F : self.getHeight();
        var box = new BoundingBox(feet.getX() - half, feet.getY(), feet.getZ() - half,
                feet.getX() + half, feet.getY() + height, feet.getZ() + half);
        return vacant(feet.getWorld(), box, self);
    }

    /** 原生实体空间索引按外扩两格检索候选，先核整个查询范围；只比较对象身份与类型。 */
    private static boolean vacant(World world, BoundingBox box, @Nullable Mannequin self) {
        int minX = ((int) Math.floor(box.getMinX()) - 2) >> 4;
        int minZ = ((int) Math.floor(box.getMinZ()) - 2) >> 4;
        int maxX = ((int) Math.floor(box.getMaxX()) + 2) >> 4;
        int maxZ = ((int) Math.floor(box.getMaxZ()) + 2) >> 4;
        return Bukkit.isOwnedByCurrentRegion(world, minX, minZ, maxX, maxZ)
                && world.getNearbyEntities(box, other -> other != self
                && (other instanceof LivingEntity || other instanceof Vehicle)).isEmpty();
    }

    /** 保守检查整段包围盒，斜向步进同时覆盖两侧墙角与脚底。 */
    private static boolean safeFloor(Location feet, @Nullable Mannequin self, double dx, double dz) {
        var world = feet.getWorld();
        int y = feet.getBlockY();
        if (feet.getY() != y || y <= world.getMinHeight() || y >= world.getMaxHeight() - 1
                || self != null && (self.getWidth() > 1 || self.getHeight() > 2)) {
            return false;
        }
        double half = self == null ? 0.3F : self.getWidth() / 2;
        int minX = (int) Math.floor(feet.getX() - half + Math.min(0, dx));
        int minZ = (int) Math.floor(feet.getZ() - half + Math.min(0, dz));
        int maxX = (int) Math.floor(feet.getX() + half + Math.max(0, dx));
        int maxZ = (int) Math.floor(feet.getZ() + half + Math.max(0, dz));
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!standable(world, x, y, z)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 只有直路受阻或检查原有阻塞是否解除时才读取局部地面。 */
    private static NpcTerrain sample(Location feet) {
        int radius = NpcTerrain.RADIUS;
        var origin = new Cell(feet.getBlockX(), feet.getBlockZ());
        var floor = new HashSet<Cell>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int x = origin.x() + dx;
                int z = origin.z() + dz;
                if (dx * dx + dz * dz <= radius * radius && standable(feet.getWorld(), x, feet.getBlockY(), z)) {
                    floor.add(new Cell(x, z));
                }
            }
        }
        return new NpcTerrain(origin, feet.getBlockY(), floor);
    }

    /** 只接受有完整上表面的干燥地面和明确无碰撞的净空，先核区域与加载状态。 */
    private static boolean standable(World world, int x, int y, int z) {
        if (!Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4) || !world.isChunkLoaded(x >> 4, z >> 4)
                || !world.getWorldBorder().isInside(new Location(world, x + 0.5, y, z + 0.5))) {
            return false;
        }
        var ground = world.getBlockAt(x, y - 1, z);
        var material = ground.getType();
        if (!ground.isSolid() || ground.isLiquid() || material == Material.FARMLAND
                || material == Material.MAGMA_BLOCK || material == Material.CACTUS
                || material == Material.FROSTED_ICE || material == Material.POWDER_SNOW) {
            return false;
        }
        var data = ground.getBlockData();
        return !(data instanceof Waterlogged wet && wet.isWaterlogged())
                && data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)
                && clear(world.getBlockAt(x, y, z)) && clear(world.getBlockAt(x, y + 1, z));
    }

    private static boolean clear(Block block) {
        return block.isEmpty() || block.getType() == Material.SHORT_GRASS || block.getType() == Material.TALL_GRASS;
    }

    /**
     * 主人当前连接在实体域采得的同一时刻位置。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Target(UUID worldId, double x, double y, double z) {
    }

    /**
     * 本刻控制状态，只有真身已经移动且仍在行走时才播放走路动作。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Step(Status status, boolean walking) {
    }

    /**
     * 用于查询实际起停原因，与已保存的移动意图分开。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public enum Status {
        FOLLOWING, NEAR, NO_OWNER, OTHER_WORLD, TOO_FAR, UNSAFE, PLANNING, BLOCKED, STUCK, STAY
    }
}
