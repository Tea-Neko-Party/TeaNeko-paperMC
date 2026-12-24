package org.zexnocs.teaneko.mc.core.render.bridge;

import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4fc;
import org.jspecify.annotations.Nullable;

/**
 * 绑定一次登录和世界的展示所有权。所有发送均在玩家实体域，关闭可以来自任意执行域。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
public interface IFoliaDisplayConnection extends AutoCloseable {
    /**
     * 只在玩家连接上创建展示，编号取自服务端实体分配器。
     *
     * @param player 当前连接的玩家
     * @param x 世界横坐标
     * @param y 展示锚点高度
     * @param z 世界纵坐标
     * @param width 水平剔除宽度
     * @param range 原版展示视距倍率
     * @param item 原版显示物品
     * @param pose 仅含平移和旋转的模型变换
     * @return 本次展示分配的实体编号
     */
    int spawn(Player player, double x, double y, double z, float width, float range, ItemStack item, Matrix4fc pose);

    /**
     * @param player 当前连接的玩家
     * @param id 本连接已创建的展示编号
     * @param item 物品变化时提供
     * @param pose 变换或插值变化时提供
     * @param ticks 变换插值时长
     */
    void update(Player player, int id, @Nullable ItemStack item, @Nullable Matrix4fc pose, int ticks);

    /**
     * @param player 当前连接的玩家
     * @param ids 该连接已不再需要的展示编号
     */
    void remove(Player player, int[] ids);

    /** 撤销本次观察并回收仍然存在的显示编号，断线后幂等。 */
    @Override
    void close();
}
