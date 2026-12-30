package org.zexnocs.teaneko.mc.core.block.api;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.UUID;

/**
 * 必须由本人放置或拆除的受保护实物。仅在事件所属域借用现场对象。
 * 预留不得等待异步任务，最终取消与身份写入失败分开收尾。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.12.0
 */
public interface IFoliaBlockGuard {
    /**
     * @param block 本次放置目标
     * @param actor 放置人
     * @param ticket 本次事件的唯一凭据
     * @return 是否准入，拒绝时由定义负责说明原因
     */
    boolean beginPlacement(Block block, Player actor, UUID ticket);

    /** 释放最终取消的预留，登记失败且结果不明时保留证据。 */
    void abortPlacement(FoliaBlockPosition position, UUID ticket, boolean uncertain);

    /** @return 唯一可由实际主手右键发起拆除的已注册工具 */
    NamespacedKey breakTool();

    /** 对原生事件拒绝或现场变化提供所属玩法的提示。 */
    void breakRejected(Player actor, Rejection reason);

    /**
     * @param block 实际方块
     * @param instance 当前放置实例
     * @param actor 尝试拆除的玩家，含创造模式
     * @return 是否准入，拒绝时保留方块和库存
     */
    boolean beginBreak(Block block, FoliaBlockInstance instance, Player actor);

    /** @return 原生最终放行后，原预留是否仍满足移块条件 */
    boolean verifyBreak(Block block, FoliaBlockInstance instance, Player actor);

    /** 移块结果不明或已移块但未能交接时保留原预留证据，禁止按普通取消处理。 */
    void failBreak(FoliaBlockInstance instance, Throwable failure);

    /** 取消时解除拆除预留，以原实例处理迟到的事件。 */
    void abortBreak(FoliaBlockPosition position, FoliaBlockInstance instance);

    /**
     * 与业务准入分开的原生破坏拒绝原因。
     *
     * @author zExNocs
     * @date 2026/12/28
     * @since MC-1.12.0
     * @version MC-1.12.0
     */
    enum Rejection {
        TOOL_REQUIRED, DENIED, BLOCKED
    }
}
