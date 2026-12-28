package org.zexnocs.teaneko.mc.core.npc;

import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.EnderCrystal;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.util.RayTraceResult;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord.Anchor;
import org.zexnocs.teaneko.mc.core.npc.movement.FoliaNpcMovement;

/**
 * 在操作者所属执行域按原生触距核对准星。模型尾巴和袖口不是命中目标，
 * 未加载或不能安全查询的区域也不能用来推算一次命中。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
final class FoliaNpcTarget {
    private FoliaNpcTarget() {
    }

    /** 建立落脚点时只接受准星实际指向的上表面，人物面向操作者。 */
    static Anchor create(Player player) {
        var hit = trace(player, Attribute.BLOCK_INTERACTION_RANGE);
        if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() != BlockFace.UP) {
            throw new FoliaNpcFailure("npc.unsafe");
        }
        var support = hit.getHitBlock();
        var feet = support.getLocation().add(0.5, 1.0, 0.5);
        if (!FoliaNpcMovement.safeAnchor(feet, null)) {
            throw new FoliaNpcFailure("npc.unsafe");
        }
        feet.setYaw(player.getLocation().getYaw() + 180);
        return Anchor.capture(feet);
    }

    /** 只允许当前已跟踪、可见且位于第一处命中的目标。 */
    static boolean hits(Player player, Entity target) {
        if (!player.isOnline() || player.isDead() || player.getGameMode() == GameMode.SPECTATOR
                || player.getWorld() != target.getWorld() || !player.canSee(target)
                || !target.getTrackedBy().contains(player)) {
            return false;
        }
        var hit = trace(player, Attribute.ENTITY_INTERACTION_RANGE);
        return hit != null && hit.getHitEntity() == target;
    }

    /** 服务端原生组合射线同时检查墙和较近的实体，不读取相邻未归属区块。 */
    private static @Nullable RayTraceResult trace(Player player, Attribute attribute) {
        var reach = player.getAttribute(attribute);
        if (reach == null || !(reach.getValue() > 0) || !Double.isFinite(reach.getValue())) {
            return null;
        }
        var origin = player.getEyeLocation();
        var direction = origin.getDirection();
        var end = origin.clone().add(direction.clone().multiply(reach.getValue()));
        var world = origin.getWorld();
        for (int x = Math.min(origin.getBlockX(), end.getBlockX()) >> 4;
             x <= Math.max(origin.getBlockX(), end.getBlockX()) >> 4; x++) {
            for (int z = Math.min(origin.getBlockZ(), end.getBlockZ()) >> 4;
                 z <= Math.max(origin.getBlockZ(), end.getBlockZ()) >> 4; z++) {
                if (!player.getServer().isOwnedByCurrentRegion(world, x, z) || !world.isChunkLoaded(x, z)) {
                    return null;
                }
            }
        }
        return world.rayTrace(origin, direction, reach.getValue(), FluidCollisionMode.NEVER, false, 0,
                entity -> entity != player && player.getServer().isOwnedByCurrentRegion(entity)
                        && (entity instanceof LivingEntity || entity instanceof Vehicle || entity instanceof Hanging
                        || entity instanceof Interaction || entity instanceof EnderCrystal)
                        && (!(entity instanceof Player other) || other.getGameMode() != GameMode.SPECTATOR)
                        && player.canSee(entity));
    }
}
