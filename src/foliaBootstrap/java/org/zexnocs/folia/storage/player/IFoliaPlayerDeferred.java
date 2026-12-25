package org.zexnocs.folia.storage.player;

/**
 * 仅在原玩家实体上短期保留不能丢弃的原版动作。动作不进入写者队列，始终在原实体域续行。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public interface IFoliaPlayerDeferred {
    /** @return 本次连接对应的实体域动作队列 */
    FoliaPlayerActions teaneko$actions();
}
