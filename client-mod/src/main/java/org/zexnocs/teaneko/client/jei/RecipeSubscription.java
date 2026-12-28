package org.zexnocs.teaneko.client.jei;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.view.IRecipePacket;
import org.zexnocs.teaneko.view.IRecipePacket.Clear;
import org.zexnocs.teaneko.view.IRecipePacket.Hello;
import org.zexnocs.teaneko.view.IRecipePacket.Page;
import org.zexnocs.teaneko.view.IRecipePacket.Renew;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalogCodec;

import java.util.Arrays;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * 单个游戏连接与一次 JEI 运行期的目录租约。所有操作都在客户端线程，使用单调时钟。
 * 半包和主动续订均不能延长权限，读者只会看到完整且经过校验的目录。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
final class RecipeSubscription {
    private static final long REFRESH = TimeUnit.SECONDS.toNanos(IRecipePacket.REFRESH_SECONDS);
    private static final long ASSEMBLY = TimeUnit.SECONDS.toNanos(IRecipePacket.ASSEMBLY_SECONDS);
    private static final long LEASE = TimeUnit.SECONDS.toNanos(IRecipePacket.LEASE_SECONDS);

    private UUID nonce = UUID.randomUUID();
    private long epoch;
    private long leaseStart;
    private long lastRequest;
    private long started;
    private boolean requested;
    private boolean needFull;
    private String revision = "";
    private @Nullable Page[] pages;
    private int received;
    private @Nullable RecipeCatalog catalog;

    /** @return 当前已完成的目录。同版续期保留原对象，避免触发侧栏重建 */
    @Nullable RecipeCatalog catalog() {
        return catalog;
    }

    /**
     * @param now 本刻的单调纳秒时间
     * @return 首次订阅或到期复核的请求，本刻无需发送时为空
     */
    @Nullable Hello poll(long now) {
        expire(now);
        if (requested && now - lastRequest < REFRESH) {
            return null;
        }
        if (!requested) {
            requested = true;
            leaseStart = now;
        }
        lastRequest = now;
        return new Hello(nonce, needFull ? "" : revision);
    }

    /**
     * @param data 服务端单帧的原始字节
     * @param now 收到时的单调纳秒时间
     * @throws IllegalArgumentException 消息不合法或完整性校验失败
     */
    void receive(byte[] data, long now) {
        expire(now);
        var packet = RecipeCatalogCodec.decodeServer(data);
        if (!requested || !nonce.equals(packet.nonce())) {
            return;
        }
        long incoming = switch (packet) {
            case Clear clear -> clear.epoch();
            case Renew renew -> renew.epoch();
            case Page page -> page.epoch();
            case Hello ignored -> throw new IllegalArgumentException("配方订阅方向错误。");
        };
        if (incoming < epoch || incoming == epoch && (pages == null || !(packet instanceof Page))) {
            return;
        }
        if (incoming > epoch) {
            epoch = incoming;
            pages = null;
        }
        if (packet instanceof Clear) {
            catalog = null;
            revision = "";
            leaseStart = now;
        } else if (packet instanceof Renew renew) {
            if (catalog != null && revision.equals(renew.revision())) {
                leaseStart = now;
            } else {
                needFull = true;
            }
        } else if (packet instanceof Page page) {
            if (pages == null) {
                pages = new Page[page.total()];
                started = now;
                received = 0;
                needFull = true;
            }
            if (pages.length != page.total() || pages[page.index()] != null) {
                return;
            }
            pages[page.index()] = page;
            if (++received == pages.length) {
                var complete = pages;
                pages = null;
                var next = RecipeCatalogCodec.assemble(Arrays.asList(complete));
                if (!revision.equals(page.revision())) {
                    catalog = next;
                    revision = page.revision();
                }
                needFull = false;
                leaseStart = now;
            }
        }
    }

    /** 迟到的最后一片或续期包也必须先过期，不能等下一刻再清空。 */
    private void expire(long now) {
        if (requested && now - leaseStart >= LEASE) {
            nonce = UUID.randomUUID();
            requested = false;
            epoch = 0;
            catalog = null;
            revision = "";
            pages = null;
        } else if (pages != null && now - started >= ASSEMBLY) {
            pages = null;
        }
    }
}
