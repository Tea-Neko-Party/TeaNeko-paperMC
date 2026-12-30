package org.zexnocs.folia.storage;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.CompoundContainer;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.HopperBlock;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.RandomizableContainerBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.Vec3;
import org.bukkit.NamespacedKey;
import org.bukkit.craftbukkit.inventory.CraftItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.zexnocs.folia.storage.FoliaStorageAddress.Point;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

/**
 * 原版单箱、木桶和下向漏斗的在途占用。仅在所属 Region 安装、写槽和续行，跨回调留存不可变位置、票和销毁参数。
 * 同区块的持有票由区块写者管理，实物占用只阻止本次容器的流转。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
public final class FoliaContainerGuard {
    private static final ConcurrentHashMap<Key, FoliaContainerGuard> HELD = new ConcurrentHashMap<>();
    private final Key key;
    private final Point point;
    private final UUID token;
    private FoliaSlotMutation mutation;
    private IRemoval removal;
    private boolean recheckPower;

    /**
     * 实物锁以世界 UUID 隔离，不能只按坐标或工作线程判断。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Key(UUID world, long position) {
    }

    /**
     * 已通过原版事件且不能丢弃的销毁，在原世界解除保护后继续一次。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    @FunctionalInterface
    private interface IRemoval {
        void resume(ServerLevel level, BlockPos pos);
    }

    private FoliaContainerGuard(Key key, Point point, UUID token) {
        this.key = key;
        this.point = point;
        this.token = token;
    }

    /** 已有浏览者时不发起交付。取得占用后重新核对单箱、封签和实际方块实体。 */
    static FoliaContainerGuard acquire(ServerLevel level, Point point, UUID token) {
        var pos = new BlockPos(point.x(), point.y(), point.z());
        TickThread.ensureTickThread(level, pos, "取得容器保护必须在所属区域。");
        var key = new Key(level.getWorld().getUID(), pos.asLong());
        var guard = new FoliaContainerGuard(key, point, token);
        if (HELD.putIfAbsent(key, guard) != null) {
            return null;
        }
        boolean accepted = false;
        try {
            accepted = guard.current(level, pos);
            return accepted ? guard : null;
        } finally {
            if (!accepted) {
                HELD.remove(key, guard);
            }
        }
    }

    private boolean current(ServerLevel level, BlockPos pos) {
        if (!point.address().id().equals(level.getWorld().getUID())
                || level.getChunkIfLoaded(pos.getX() >> 4, pos.getZ() >> 4) == null
                || !(level.getBlockEntity(pos) instanceof RandomizableContainerBlockEntity box)
                || box.isRemoved() || box.isLocked() || box.getLootTable() != null || !box.getViewers().isEmpty()) {
            return false;
        }
        var state = box.getBlockState();
        boolean type = switch (point.type()) {
            case "minecraft:chest" -> state.is(Blocks.CHEST) && state.getValue(ChestBlock.TYPE) == ChestType.SINGLE;
            case "minecraft:barrel" -> state.is(Blocks.BARREL);
            case "minecraft:hopper" -> state.is(Blocks.HOPPER) && state.getValue(HopperBlock.FACING) == Direction.DOWN;
            default -> false;
        };
        return type && point.seal().equals(box.persistentDataContainer.get(
                NamespacedKey.fromString(point.sealKey()), PersistentDataType.STRING));
    }

    /** 事件已经决定销毁、封签失效或获得新浏览者时，不再认领改槽。 */
    boolean mutate(ServerLevel level, UUID expected, int[] slots, BooleanSupplier action) {
        var pos = BlockPos.of(key.position());
        TickThread.ensureTickThread(level, pos, "原生容器改槽必须在所属区域。");
        if (!token.equals(expected) || HELD.get(key) != this || mutation != null) {
            throw new IllegalStateException("原生容器执行票已失效或重复进入。");
        }
        if (removal != null || !current(level, pos) || recheckPower && level.hasNeighborSignal(pos)) {
            return false;
        }
        mutation = new FoliaSlotMutation(slots, "minecraft:hopper".equals(point.type()) ? 5 : 27);
        try {
            return mutation.execute(action);
        } finally {
            mutation = null;
        }
    }

    /** SQL 已有终态后先撤销原票，再在区块仍被保留时重新取得实物、继续销毁。 */
    void release(ServerLevel level, UUID expected) {
        var pos = BlockPos.of(key.position());
        TickThread.ensureTickThread(level, pos, "释放原生容器必须在所属区域。");
        if (!token.equals(expected) || HELD.get(key) != this) {
            return;
        }
        if (mutation != null || !current(level, pos)) {
            throw new IllegalStateException("原生容器保护期间实物被替换或仍有写者。");
        }
        if (HELD.remove(key, this)) {
            if (removal != null) {
                removal.resume(level, pos);
            } else if (recheckPower) {
                // 期间可能反复切换电源。原漏斗在归票后只按此刻的邻居信号更新一次。
                level.getBlockState(pos).handleNeighborChanged(level, pos, Blocks.HOPPER, null, false);
            }
        }
    }

    private static FoliaContainerGuard find(Level level, BlockPos pos) {
        if (HELD.isEmpty() || !(level instanceof ServerLevel server)) {
            return null;
        }
        return HELD.get(new Key(server.getWorld().getUID(), pos.asLong()));
    }

    static boolean held(UUID world, BlockPos pos) {
        return !HELD.isEmpty() && HELD.containsKey(new Key(world, pos.asLong()));
    }

    /** @return 目标位置正等待持久证明或业务终态 */
    public static boolean held(Level level, BlockPos pos) {
        return find(level, pos) != null;
    }

    /** @return 任一半处于保护期的组合视图也不能参与原版流转 */
    public static boolean held(Container container) {
        if (HELD.isEmpty()) {
            return false;
        }
        if (container instanceof CompoundContainer pair) {
            return held(pair.container1) || held(pair.container2);
        }
        return container instanceof BlockEntity block && held(block.getLevel(), block.getBlockPos());
    }

    /** 只认标准 Bukkit 单槽写入口及原票指定的顺序，不让同域嵌套调用取得通用写权限。 */
    public static boolean setSlot(Container container, int index, org.bukkit.inventory.ItemStack item) {
        if (HELD.isEmpty() || !(container instanceof BlockEntity block)) {
            return false;
        }
        var guard = find(block.getLevel(), block.getBlockPos());
        if (guard == null) {
            return false;
        }
        if (guard.mutation == null) {
            throw new IllegalStateException("原版箱桶正在保存，拒绝其他槽位写入。");
        }
        guard.mutation.claim(index);
        // #31 的单箱、桶和漏斗返回本体物品列表。回执更新统一标脏，在此之前不触发中间态比较器更新。
        container.getContents().set(index, CraftItemStack.asNMSCopy(item));
        return true;
    }

    /** 仅在原版已经选择此位置后延期，不能重放整场爆炸、伤害其他实体或重复触发爆炸事件。 */
    public static boolean deferExplosion(ServerLevel level, BlockPos pos, Explosion explosion) {
        var guard = find(level, pos);
        if (guard == null || explosion.getBlockInteraction() == Explosion.BlockInteraction.TRIGGER_BLOCK) {
            return false;
        }
        if (guard.removal == null) {
            var center = explosion.center();
            float radius = explosion.radius();
            float yield = explosion instanceof ServerExplosion source ? source.yield : 1.0F;
            var interaction = explosion.getBlockInteraction();
            int entity = explosion.getDirectSourceEntity() == null ? -1 : explosion.getDirectSourceEntity().getId();
            guard.removal = (world, target) -> {
                var source = new ServerExplosion(world, local(world, entity), null, null,
                        new Vec3(center.x, center.y, center.z), radius, false, interaction);
                source.yield = yield;
                world.getBlockState(target).onExplosionHit(world, target, source,
                        (stack, drop) -> Block.popResource(world, drop, stack));
            };
        }
        return true;
    }

    /** 销毁入口要早于首次生成掉落物；保留原版掉落选项和递归深度。 */
    public static boolean deferDestroy(Level level, BlockPos pos, boolean drops, Entity source, int depth) {
        var guard = find(level, pos);
        if (guard == null) {
            return false;
        }
        if (guard.removal == null) {
            int entity = source == null ? -1 : source.getId();
            guard.removal = (world, target) -> world.destroyBlock(target, drops, local(world, entity), depth);
        }
        return true;
    }

    /** 延期已批准的烧毁，漏斗仅记录需要复核的通电变化，不保存可能过时的开关状态。 */
    public static boolean blockChange(Level level, BlockPos pos, BlockState state, int flags, int depth) {
        var guard = find(level, pos);
        if (guard == null) {
            return false;
        }
        if (guard.removal == null && (state.isAir() || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE))) {
            guard.removal = (world, target) -> world.setBlock(target, state, flags, depth);
        } else if (guard.removal == null && "minecraft:hopper".equals(guard.point.type())
                && state.is(Blocks.HOPPER) && level.getBlockState(pos) == state.cycle(HopperBlock.ENABLED)) {
            guard.recheckPower = true;
        }
        return true;
    }

    /** 销毁来源可能已经退休或跨区，禁止缓存实体或访问异域实例。 */
    private static Entity local(ServerLevel level, int id) {
        var source = id == -1 ? null : level.getEntity(id);
        return source != null && TickThread.isTickThreadFor(source) ? source : null;
    }
}
