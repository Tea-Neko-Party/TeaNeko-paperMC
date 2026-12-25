package org.zexnocs.teaneko.mc.core.storage.bridge;

import java.io.IOException;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * 游戏启动核对和停写工具共用的物理读端。只读正式文件，不访问玩家、世界或数据库。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IFoliaStorageView {
    /** @return 已核对的持久存档世代 */
    UUID archive();

    /** @return 物理登记单元的不可变快照，包括已登记但未能发布首个前像的单元 */
    Set<String> units();

    /**
     * @param unit 由目标定位时生成的单元标识
     * @return 实际落盘的最后一个检查点，尚未建立时为空
     * @throws IOException 无法读取或与登记身份矛盾，不能当作无标记处理
     */
    Optional<FoliaStorageFact> inspect(String unit) throws IOException;
}
