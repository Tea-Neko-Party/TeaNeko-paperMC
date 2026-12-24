package org.zexnocs.teaneko.mc.core.render;

import io.papermc.paper.event.player.PlayerClientLoadedWorldEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.view.IViewPacket;

import java.net.URI;
import java.nio.file.Path;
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
 * @version MC-1.5.0
 */
final class FoliaClientNotice implements Listener, AutoCloseable {
    private final Map<UUID, FoliaOnlinePlayerRef> pending = new ConcurrentHashMap<>();
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final ILogger logger;
    private final CompletionStage<@Nullable Component> message;
    private volatile boolean closed;

    FoliaClientNotice(Path directory, String installUrl, @Nullable String downloadUrl,
                      FoliaExecutionService execution, FoliaPlayerDirectory players, ILogger logger) {
        this.execution = execution;
        this.players = players;
        this.logger = logger;
        var guide = link(installUrl);
        var download = downloadUrl == null || downloadUrl.isBlank() ? null : link(downloadUrl);
        message = execution.<Component>supplyAsync(() -> {
            var language = FoliaMessages.load(directory, "render");
            var game = Map.of("version", "26.3");
            var notice = Component.text()
                    .append(Component.text(language.format("render.teaneko.recommend",
                            Map.of("mod", "TeaNeko Render")), NamedTextColor.GOLD))
                    .appendNewline()
                    .append(Component.text(language.text("render.teaneko.optional"), NamedTextColor.GRAY))
                    .append(Component.text(language.text("render.teaneko.install"), NamedTextColor.AQUA)
                            .decorate(TextDecoration.UNDERLINED)
                            .hoverEvent(Component.text(language.format("render.teaneko.details", game)))
                            .clickEvent(guide));
            if (download != null) {
                notice.append(Component.text(language.text("render.teaneko.download"), NamedTextColor.GREEN)
                        .decorate(TextDecoration.UNDERLINED)
                        .hoverEvent(Component.text(language.format("render.teaneko.download.details", game)))
                        .clickEvent(download));
            }
            return notice.build();
        }).exceptionally(failure -> {
            if (!closed) {
                logger.warn("方块渲染", "无法加载客户端安装提示，本次启动不发送推荐。", failure);
            }
            return null;
        });
    }

    /** 向玩家展示的远程地址不允许携带用户名和密码。 */
    private static ClickEvent link(String url) {
        var address = URI.create(url.strip());
        if (address.getHost() == null || address.getUserInfo() != null
                || !("https".equalsIgnoreCase(address.getScheme()) || "http".equalsIgnoreCase(address.getScheme()))) {
            throw new IllegalArgumentException("客户端安装链接须为不含登录信息的 HTTP 或 HTTPS 地址。");
        }
        return ClickEvent.openUrl(address.toASCIIString());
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
        message.thenCompose(text -> {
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
