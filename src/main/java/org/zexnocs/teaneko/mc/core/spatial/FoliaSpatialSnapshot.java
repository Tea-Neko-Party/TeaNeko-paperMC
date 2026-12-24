package org.zexnocs.teaneko.mc.core.spatial;

import org.zexnocs.teaneko.core.framework.spatial.KdTreeView;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 一个世界在一次读取时的固定版本。所有查询只读内存，允许跨执行域使用。
 * 区块卸载不会改写旧快照，操作命中对象前仍需在目标 Region 复核实物身份。
 *
 * @param <T> 已登记的不可变条目值
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public final class FoliaSpatialSnapshot<T> {
    private final UUID worldId;
    private final KdTreeView<FoliaSpatialEntry<T>> view;

    FoliaSpatialSnapshot(UUID worldId, KdTreeView<FoliaSpatialEntry<T>> view) {
        this.worldId = worldId;
        this.view = view;
    }

    /** @return 快照中的条目总数，同一位置的多个不同值分别计数 */
    public int size() {
        return view.size();
    }

    /**
     * @param center 同一世界的查询位置，包含位置本身
     * @return 按三维欧氏距离最近的条目，等距时任选一个，空索引返回空值
     * @throws IllegalArgumentException 位置不在本世界
     */
    public Optional<FoliaSpatialEntry<T>> nearest(FoliaBlockPosition center) {
        requireWorld(center);
        return view.nearest(center);
    }

    /**
     * @param center 同一世界的查询位置
     * @param radius 有限的非负半径，单位为格
     * @return 球内或边界上是否有条目，首个命中即停止
     * @throws IllegalArgumentException 跨世界或半径无效
     */
    public boolean anyWithin(FoliaBlockPosition center, double radius) {
        requireWorld(center);
        return view.anyWithin(center, radius);
    }

    /**
     * @param center 同一世界的查询位置
     * @param radius 有限的非负半径，单位为格
     * @return 球内及边界上的全部条目，不保证顺序
     * @throws IllegalArgumentException 跨世界或半径无效
     */
    public List<FoliaSpatialEntry<T>> within(FoliaBlockPosition center, double radius) {
        requireWorld(center);
        return view.within(center, radius);
    }

    /**
     * @param min 同一世界各轴的下界
     * @param max 同一世界各轴的上界
     * @return 长方体内及边界上的全部条目，不保证顺序
     * @throws IllegalArgumentException 跨世界或任一轴下界大于上界
     */
    public List<FoliaSpatialEntry<T>> range(FoliaBlockPosition min, FoliaBlockPosition max) {
        requireWorld(min);
        requireWorld(max);
        return view.range(new double[]{min.x(), min.y(), min.z()}, new double[]{max.x(), max.y(), max.z()});
    }

    /** 世界标识不作为距离维度，查询前必须单独核对。 */
    private void requireWorld(FoliaBlockPosition position) {
        if (!worldId.equals(position.worldId())) {
            throw new IllegalArgumentException("查询位置和空间快照不属于同一世界。");
        }
    }
}
