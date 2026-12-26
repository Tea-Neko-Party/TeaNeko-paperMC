package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.entity.Player;
import org.zexnocs.teaneko.mc.core.execution.FoliaChangeListeners;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaBundledPackTransport;
import org.zexnocs.teaneko.view.ViewAssets;

import java.io.IOException;
import java.util.UUID;

/**
 * 一轮虚拟展示持有的内置资源登记。引导保存连接事实，窗口只订阅本次登录的资源失效。
 * 不以本地网格是否接管推断资源可用性。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaPackResources implements AutoCloseable {
    private final IFoliaBundledPackTransport transport;
    private final UUID pack;
    private final String digest;
    private final AutoCloseable registration;
    private final FoliaChangeListeners<FoliaOnlinePlayerRef> changes = new FoliaChangeListeners<>();
    private volatile boolean closed;

    /** 在首个玩家观察者绑定前，登记与本服配置匹配的完整资源清单。 */
    FoliaPackResources(IFoliaBundledPackTransport transport, UUID pack, String digest) throws IOException {
        this.transport = transport;
        this.pack = pack;
        this.digest = digest;
        ViewAssets assets;
        try (var input = FoliaPackResources.class.getResourceAsStream("/" + ViewAssets.FILE)) {
            if (input == null) {
                throw new IOException("插件缺少同源资源清单。");
            }
            assets = ViewAssets.read(input.readAllBytes());
        }
        registration = transport.registerPack(pack, digest, assets.fingerprint());
    }

    /**
     * @param player 玩家实体域借用的当前连接
     * @return 配套内置资源仍有效，或确实加载了本服同一份资源包
     */
    public boolean available(Player player) {
        return !closed && transport.resourcesAvailable(player, pack, digest);
    }

    /**
     * @param reference 当前登录代次
     * @param listener 资源失效通知。调用方须复核窗口仍为原会话
     * @return 随窗口关闭撤销的订阅
     */
    public AutoCloseable watch(FoliaOnlinePlayerRef reference, Runnable listener) {
        return changes.watch(reference, listener);
    }

    /** 由对应连接的实体域在失去所有有效资源后调用。 */
    void revoked(FoliaOnlinePlayerRef reference) {
        changes.changed(reference);
    }

    /** 订阅全部解绑后撤销登记，不能让上轮清单影响下次登录。 */
    @Override
    public synchronized void close() {
        if (!closed) {
            closed = true;
            changes.changedAll();
            changes.close();
            try {
                registration.close();
            } catch (Exception failure) {
                throw new IllegalStateException("无法撤销内置资源登记。", failure);
            }
        }
    }
}
