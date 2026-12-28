package org.zexnocs.teaneko.mc.core.render.bridge;

import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

/**
 * 与方块网格分账的原生人形投影。跟踪及资源失效由连接直接撤回，不依赖最后一次玩家调度。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public interface IFoliaNpcConnection extends IFoliaScaledDisplayConnection {
    /**
     * 在观察者实体域准备数据，连接按实际出站次序复核跟踪票据。
     *
     * @param player 本连接玩家
     * @param track 当前人形的跟踪票据
     * @param displayId 已分配的辅助展示编号，首次为零
     * @param previous 此前交给连接的姿势，首次为空
     * @param frame 新姿势，空值撤回展示
     * @return 下一帧沿用的编号，已撤回时为零
     */
    int project(Player player, FoliaNpcTrack track, int displayId,
                @Nullable FoliaNpcFrame previous, @Nullable FoliaNpcFrame frame);
}
