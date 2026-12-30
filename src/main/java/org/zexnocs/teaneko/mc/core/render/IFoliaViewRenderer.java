package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;

/**
 * 实物与显示实现间的边界。区域回调期间借用方块作为定位和调度入口，禁止反读业务状态。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
interface IFoliaViewRenderer extends AutoCloseable {
    /** 校验整格外观与本次效果。拒绝时不更新场景中的旧实例或展示。 */
    void validate(FoliaBlockView view, @Nullable FoliaViewSwing swing);

    /** 发布当前格最终外观。重复的修订可以用于补建丢失的展示，不重放效果。 */
    void show(Block block, FoliaViewFrame frame, @Nullable FoliaViewSwing swing);

    /** 仅支持连接隔离的输出端允许发布，禁止回退到公共实体。 */
    void label(FoliaViewFrame frame, @Nullable FoliaPrivateLabel label);

    /** 移除前一份快照，清除该位置尚未完成的效果。 */
    void remove(Block block, FoliaViewFrame previous, long revision);

    /** 丢弃本区块的渲染资源，不触发区块加载或访问已卸载的实体。 */
    void unload(FoliaViewChunk chunk);

    /** 停止接收回调，释放本次插件生命周期持有的资源。 */
    @Override
    void close();
}
