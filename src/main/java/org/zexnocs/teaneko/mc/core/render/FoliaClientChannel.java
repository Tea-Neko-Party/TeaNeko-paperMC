package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewPacketCodec;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.CancellationException;
import java.util.function.BiConsumer;

/**
 * 虚拟展示专用的可选客户端通道。只有收到主动声明才向该连接发送消息。
 * 插件消息回调只匹配登录身份并投递有界控制消息，不读取世界或在此发包。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.4.0
 * @version MC-1.8.0
 */
final class FoliaClientChannel implements PluginMessageListener, AutoCloseable {
    private final JavaPlugin plugin;
    private final FoliaPlayerDirectory players;
    private final BiConsumer<FoliaOnlinePlayerRef, IViewPacket> receive;
    private final String digest;
    private final FoliaViewLayers layers = new FoliaViewLayers();
    final @Nullable FoliaPackResources resources;
    private volatile boolean closed;

    FoliaClientChannel(JavaPlugin plugin, FoliaPlayerDirectory players, @Nullable FoliaPackResources resources,
                       BiConsumer<FoliaOnlinePlayerRef, IViewPacket> receive) {
        this.plugin = plugin;
        this.resources = resources;
        this.players = players;
        this.receive = receive;
        try (var input = FoliaClientChannel.class.getResourceAsStream("/" + ViewCatalog.FILE)) {
            if (input == null) {
                throw new IllegalStateException("插件缺少世界外观目录。");
            }
            digest = ViewCatalog.digest(input.readAllBytes());
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取世界外观目录。", failure);
        }
        var messenger = plugin.getServer().getMessenger();
        messenger.registerOutgoingPluginChannel(plugin, IViewPacket.CHANNEL);
        try {
            messenger.registerIncomingPluginChannel(plugin, IViewPacket.CHANNEL, this);
        } catch (RuntimeException failure) {
            messenger.unregisterOutgoingPluginChannel(plugin, IViewPacket.CHANNEL);
            throw failure;
        }
    }

    FoliaViewLayers layers() {
        return layers;
    }

    /** 畸形、过期或不兼容的可选声明不能中断原版连接。 */
    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (closed || !IViewPacket.CHANNEL.equals(channel) || message.length > IViewPacket.MAX_REQUEST) {
            return;
        }
        try {
            var request = ViewPacketCodec.decode(message, true);
            if (request instanceof IViewPacket.Hello hello && !digest.equals(hello.digest())) {
                return;
            }
            receive.accept(players.referenceOf(player), request);
        } catch (CancellationException | IllegalArgumentException ignored) {
            // 已离线或不支持本版协议。未建立会话的连接始终保留原版展示。
        }
    }

    /** 只在玩家实体域调用。 */
    void send(Player player, IViewPacket packet) {
        if (!closed) {
            player.sendPluginMessage(plugin, IViewPacket.CHANNEL, ViewPacketCodec.encode(packet));
        }
    }

    /** 与虚拟输出共享生命周期，不留全局通道或已卸载区块。 */
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            var messenger = plugin.getServer().getMessenger();
            messenger.unregisterIncomingPluginChannel(plugin, IViewPacket.CHANNEL, this);
            messenger.unregisterOutgoingPluginChannel(plugin, IViewPacket.CHANNEL);
            layers.clear();
        }
    }
}
