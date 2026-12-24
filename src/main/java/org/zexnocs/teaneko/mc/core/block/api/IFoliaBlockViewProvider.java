package org.zexnocs.teaneko.mc.core.block.api;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;

/**
 * 从已经提交的实物状态提取外观。可由独立 Spring Bean 或方块定义实现。
 * 登记和恢复后自动执行。状态变化后在所属 Region 调用方块服务的 refreshView。
 * 回调只读当前方块，不触发实物写入、重新刷新或异步保留活对象。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.4.0
 * @version MC-1.8.0
 */
public interface IFoliaBlockViewProvider {
    /** @return 所负责的实物类型，与方块定义的标识一致 */
    NamespacedKey key();

    /**
     * @param block 当前 Region 临时借用的载体
     * @param instance 已登记的实例
     * @return 相同实例的可见外观，返回空值撤下该实例的外观
     */
    @Nullable FoliaBlockView view(Block block, FoliaBlockInstance instance);

    /**
     * 仅在公开外观通过实例校验后读取。品样、数量或授权变化时通过 refreshView 刷新。
     *
     * @param block 当前 Region 临时借用的载体
     * @param instance 已登记的实例
     * @return 独立于公开外观的私有标牌，未定品、无法核实或撤权时返回空值
     */
    default @Nullable FoliaPrivateLabel label(Block block, FoliaBlockInstance instance) {
        return null;
    }
}
