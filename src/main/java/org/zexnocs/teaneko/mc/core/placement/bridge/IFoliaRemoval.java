package org.zexnocs.teaneko.mc.core.placement.bridge;

import org.bukkit.event.block.BlockBreakEvent;
import org.jspecify.annotations.NullMarked;

import java.util.UUID;

/**
 * 同一玩家右键、最终破坏裁定和实际移块之间的单次交接。仅限当前同步原生调用栈。
 * 只有预留成功的调用者能终结本票，移块状态不明时不能按未发生撤销。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@NullMarked
public interface IFoliaRemoval {
    /** @return 右键最终通过后，原机和实际操作者能否取得本次预留 */
    boolean begin();

    /** @return 真实破坏事件命中的玩家、位置和原实例是否与本票一致 */
    boolean owns(BlockBreakEvent event, UUID instance);

    /** @return 紧邻原生移块时复核现场和业务条件是否仍然允许 */
    boolean verify();

    /** 移块确实成功，在允许原生保存前解除旧身份并交接凭据。 */
    void removed();

    /** 确认未移块，撤销本次预留。 */
    void abort();

    /** @param failure 原生移块结果不明的原因，须保留证据并停止写入 */
    void failed(Throwable failure);

    /** @param permission 是否有明确的保护拒绝，其余情况仅告知未能拆除 */
    void denied(boolean permission);
}
