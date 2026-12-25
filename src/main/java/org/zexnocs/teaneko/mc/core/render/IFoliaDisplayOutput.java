package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.block.Block;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;

/**
 * 原版模型的输出端。所在区块的 Region 提交图像，输出端自行管理世界实体或每个连接的虚拟编号。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
interface IFoliaDisplayOutput extends AutoCloseable {
    /** @return 已接入同版包的玻璃载体投影，未配置资源包时为空 */
    default @Nullable FoliaGlassProjection glass() {
        return null;
    }

    /** @return 同批接收单格外观的索引，真实实体或未启用客户端通道时为空 */
    default @Nullable FoliaViewLayers layers() {
        return null;
    }

    /** 根据锚点创建或更新。参数方块只用于本次区域定位。 */
    void put(Block block, FoliaDisplayKey key, FoliaDisplayImage image);

    /** 空槽清理需要幂等，不得删除第三方展示。 */
    void remove(Block block, FoliaDisplayKey key);

    /**
     * 在区块所属 Region 提交一次最终布局。世界实体先撤再建，单个失败不阻断其余高度。
     * 有并发读取者的输出端应整体替换快照。
     *
     * @param block 本次区域回调借用的定位方块，不要求位于发生变化的网格内
     * @param chunk 同一世界内本轮变化所属的区块
     * @param retired 应撤回的旧取光点，与本轮更新键互斥
     * @param updates 本轮有变化或需显式恢复的最终图像，未列出的展示保持原状
     * @throws IllegalStateException 默认逐项提交存在失败时，在全部尝试结束后汇总抛出
     */
    default void commit(Block block, FoliaViewChunk chunk, Set<FoliaDisplayKey> retired,
                        Map<FoliaDisplayKey, FoliaDisplayImage> updates) {
        RuntimeException failure = null;
        var targets = new ArrayList<FoliaDisplayKey>(retired.size() + updates.size());
        targets.addAll(retired);
        targets.addAll(updates.keySet());
        for (var key : targets) {
            try {
                var image = updates.get(key);
                if (image == null) {
                    remove(block, key);
                } else {
                    put(block, key, image);
                }
            } catch (RuntimeException cause) {
                if (failure == null) {
                    failure = new IllegalStateException("提交区块展示时存在失败：" + chunk);
                }
                failure.addSuppressed(cause);
            }
        }
        if (failure != null) {
            throw failure;
        }
    }

    /** 区块卸载时回收索引。 */
    void unload(FoliaViewChunk chunk);

    @Override
    void close();
}
