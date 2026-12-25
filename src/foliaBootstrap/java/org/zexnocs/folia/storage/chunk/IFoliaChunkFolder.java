package org.zexnocs.folia.storage.chunk;

import java.nio.file.Path;

/**
 * 从实际 RegionFileStorage 借用目录。维度目录由服务端确定，不能按世界名猜测。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IFoliaChunkFolder {
    /** @return 原生 region 目录 */
    Path teaneko$folder();
}
