package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.block.Block;

/**
 * 原版模型的输出端。所在区块的 Region 提交图像，输出端自行管理世界实体或每个连接的虚拟编号。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.3.2
 * @version MC-1.4.0
 */
interface IFoliaDisplayOutput extends AutoCloseable {
    /** 根据锚点创建或更新。参数方块只用于本次区域定位。 */
    void put(Block block, FoliaDisplayKey key, FoliaDisplayImage image);

    /** 空槽清理需要幂等，不得删除第三方展示。 */
    void remove(Block block, FoliaDisplayKey key);

    /** 区块卸载时回收索引。 */
    void unload(FoliaViewChunk chunk);

    @Override
    void close();
}
