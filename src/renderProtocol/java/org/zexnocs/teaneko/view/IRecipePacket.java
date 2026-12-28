package org.zexnocs.teaneko.view;

import java.util.UUID;

/**
 * 公开配方目录的独立通道。客户端只声明订阅和当前修订，不能指定查询物品或要求服务器执行操作。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public sealed interface IRecipePacket {
    String CHANNEL = "teaneko:recipes/v1";
    int VERSION = 1;
    int MAX_REQUEST = 96;
    int MAX_BYTES = 30_000;
    int PAGE_BYTES = 29_900;
    int MAX_PAGES = 128;
    int REFRESH_SECONDS = 5;
    int LEASE_SECONDS = 15;
    int ASSEMBLY_SECONDS = 5;

    /** @return 当前客户端连接和运行期共同持有的随机订阅号 */
    UUID nonce();

    /**
     * 初次、缺页或目录清空时传空串，持有完整目录时回报其小写 SHA-256。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Hello(UUID nonce, String knownRevision) implements IRecipePacket {
    }

    /**
     * 一次响应中的一片，按从零开始的下标复原。负载不与外界共享。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Page(UUID nonce, long epoch, String revision, int index, int total, byte[] payload)
            implements IRecipePacket {
        public Page {
            payload = payload.clone();
        }

        /** @return 可独立保存的目录片段 */
        @Override
        public byte[] payload() {
            return payload.clone();
        }
    }

    /**
     * 只续期当前连接已经完整接收、且仍有权看到的相同目录。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Renew(UUID nonce, long epoch, String revision) implements IRecipePacket {
    }

    /**
     * 撤下当前连接的可见目录、暂存片段和租约，过期响应不能重新激活。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    record Clear(UUID nonce, long epoch) implements IRecipePacket {
    }
}
