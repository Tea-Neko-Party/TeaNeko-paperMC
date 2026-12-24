package org.zexnocs.teaneko.mc.core.render;

import com.viaversion.viaversion.api.Via;
import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.view.IViewPacket;

import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 在本次登录的首次世界加载完成后，仅向未登记绘制通道的玩家推荐选装客户端。
 * 客户端即使主动关闭绘制也会登记通道，不能用握手或资源包的完成情况判断安装状态。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.5.0
 * @version MC-1.7.0
 */
final class FoliaClientNotice implements Listener, AutoCloseable {
    private final Map<UUID, FoliaOnlinePlayerRef> pending = new ConcurrentHashMap<>();
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final boolean viaVersion;
    private final CompletionStage<Map<Integer, Component>> messages;
    private volatile boolean closed;

    FoliaClientNotice(Path directory, Map<Integer, FoliaClientRelease> releases, boolean viaVersion,
                      FoliaExecutionService execution, FoliaPlayerDirectory players, ILogger logger) {
        this.execution = execution;
        this.players = players;
        this.logger = logger;
        this.viaVersion = viaVersion;
        messages = execution.supplyAsync(() -> {
            var language = FoliaMessages.load(directory, "render");
            var result = new HashMap<Integer, Component>();
            releases.forEach((protocol, release) -> result.put(protocol, release.message(language)));
            return Map.copyOf(result);
        }).exceptionally(failure -> {
            if (!closed) {
                logger.warn("方块渲染", "无法加载客户端安装提示，本次启动不发送推荐。", failure);
            }
            return Map.of();
        });
    }

    /** 只记录目录已绑定的真实登录，切换维度或重建展示订阅不会重新登记。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        if (!closed) {
            var reference = players.referenceOf(event.getPlayer());
            pending.put(reference.uuid(), reference);
        }
    }

    /** 玩家进服时 Fabric 尚未发完通道列表，等客户端确认加载后才判断，并在实际发送前复核。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onLoaded(PlayerClientLoadedWorldEvent event) {
        var player = event.getPlayer();
        if (closed || event.isTimeout() || !pending.containsKey(player.getUniqueId())) {
            return;
        }
        FoliaOnlinePlayerRef reference;
        try {
            reference = players.referenceOf(player);
        } catch (CancellationException ignored) {
            // 上一条连接的完成通知可能迟到。
            return;
        }
        if (!pending.remove(reference.uuid(), reference)
                || player.getListeningPluginChannels().contains(IViewPacket.CHANNEL)) {
            return;
        }
        // ViaVersion 会将握手协议改写为服务器版本。无法确认的连接不能套用服务器的下载地址。
        int protocol = viaVersion
                ? Via.getAPI().getPlayerProtocolVersion(reference.uuid()).getVersion()
                : player.getProtocolVersion();
        messages.thenCompose(byProtocol -> {
            var text = byProtocol.get(protocol);
            if (text == null || closed) {
                return CompletableFuture.<Void>completedFuture(null);
            }
            return execution.runForPlayer(reference, target -> {
                if (!closed && !target.getListeningPluginChannels().contains(IViewPacket.CHANNEL)) {
                    target.sendMessage(text);
                }
            });
        }).whenComplete((ignored, failure) -> {
            if (failure != null && !closed && players.isOnline(reference)) {
                logger.warn("方块渲染", "无法发送客户端安装提示：" + reference.uuid(), failure);
            }
        });
    }

    /** 在玩家目录移除连接前释放未完成的加载记录。 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent event) {
        try {
            var reference = players.referenceOf(event.getPlayer());
            pending.remove(reference.uuid(), reference);
        } catch (CancellationException ignored) {
            // 同一账号的新连接已经接替旧连接。
        }
    }

    /** 插件关闭后，即使已排队的发送任务到达也不再提示。 */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            HandlerList.unregisterAll(this);
            pending.clear();
        }
    }
}
