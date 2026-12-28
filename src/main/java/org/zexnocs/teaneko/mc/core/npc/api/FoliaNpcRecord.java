package org.zexnocs.teaneko.mc.core.npc.api;

import org.bukkit.Location;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * 已提交的角色档案。短名可在删除后重用，实例标识与修订共同标明一次操作的真实对象。
 * 行走中的实时位置不写入档案，重启仍从最后确认的锚点出发。
 *
 * @param format 存档结构版本
 * @param name 规范化管理短名
 * @param id 永不复用的实例标识
 * @param revision 每次成功修改递增的修订
 * @param type 角色声明键
 * @param definitionVersion 声明版本
 * @param enabled 是否允许生成
 * @param owner 主人身份，跟随时必填
 * @param anchor 恢复位置
 * @param look 外观偏好
 * @param mode 移动意图
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcRecord(int format, String name, UUID id, long revision, String type, int definitionVersion,
                             boolean enabled, @Nullable UUID owner, Anchor anchor, Look look, Mode mode) {
    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");

    /** @throws IllegalArgumentException 存档版本、实例或移动约束不成立 */
    public FoliaNpcRecord {
        if (format != 1 || !validName(name) || revision < 1 || definitionVersion < 1
                || mode == Mode.FOLLOW && owner == null) {
            throw new IllegalArgumentException("NPC 档案版本、短名、修订或归属无效。");
        }
        Objects.requireNonNull(id, "NPC 实例标识不能为空。");
        Objects.requireNonNull(type, "角色类型不能为空。");
        Objects.requireNonNull(anchor, "NPC 必须有恢复锚点。");
        Objects.requireNonNull(look, "NPC 外观不能为空。");
        Objects.requireNonNull(mode, "NPC 移动意图不能为空。");
    }

    /**
     * @param name 待写入的规范短名
     * @return 短名是否可以直接作为存档键
     */
    public static boolean validName(String name) {
        return NAME.matcher(name).matches();
    }

    /**
     * 实体脚底的不可变位置与朝向，按世界标识恢复。
     *
     * @param worldId 世界永久标识
     * @param x 脚底横坐标
     * @param y 脚底高度
     * @param z 脚底纵坐标
     * @param yaw 水平方向角
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Anchor(UUID worldId, double x, double y, double z, float yaw) {
        /** 结构检查不加载世界，实际高度和碰撞由落地区域复核。 */
        public Anchor {
            Objects.requireNonNull(worldId, "锚点世界不能为空。");
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z) || !Float.isFinite(yaw)
                    || Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000
                    || y < Integer.MIN_VALUE || y > Integer.MAX_VALUE) {
                throw new IllegalArgumentException("NPC 锚点坐标或朝向无效。");
            }
        }

        /**
         * @param feet 所属区域或实体域借用的脚底位置
         * @return 不携带世界对象的坐标
         */
        public static Anchor capture(Location feet) {
            return new Anchor(feet.getWorld().getUID(), feet.getX(), feet.getY(), feet.getZ(), feet.getYaw());
        }

        /** @return 调度和区块索引共用的脚底方块，负坐标向下取整 */
        public FoliaBlockPosition block() {
            return new FoliaBlockPosition(worldId, (int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        }
    }

    /**
     * 角色的外观偏好，实际表现由每条连接的资源资格决定。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public enum Look {
        PLAYER, MODEL
    }

    /**
     * 可恢复的移动意图，临时等候或避障不会覆盖意图。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public enum Mode {
        STAY, FOLLOW
    }
}
