package org.zexnocs.folia.storage.chunk;

import net.minecraft.nbt.CompoundTag;

import java.util.function.Supplier;

/**
 * 仅把拥有域取得的捕获代和证明带到对应的原版异步编码任务，不在排队后查询最新票。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IFoliaChunkSnapshot {
    /** @param encoder 绑定当前原版快照的编码动作 */
    void teaneko$bind(Supplier<CompoundTag> encoder);

    /** @return 携带捕获时水位的完整区块 */
    CompoundTag teaneko$encode();
}
