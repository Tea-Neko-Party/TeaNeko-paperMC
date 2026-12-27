package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.view.ILargeMenuPacket;
import org.zexnocs.teaneko.view.LargeMenuCodec;

import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiConsumer;
import java.util.logging.Level;

/**
 * 在本次连接单独协商菜单能力。消息先限流，再由对应玩家实体域核对连接和当前页。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class FoliaLargeMenuChannel implements PluginMessageListener, AutoCloseable {
    private static final String CHANNEL = ILargeMenuPacket.CHANNEL;
    private final JavaPlugin plugin;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final BiConsumer<Player, ILargeMenuPacket> receive;
    private final ConcurrentMap<FoliaOnlinePlayerRef, Link> links = new ConcurrentHashMap<>();
    private final StageScope work = new StageScope();

    FoliaLargeMenuChannel(JavaPlugin plugin, FoliaPlayerDirectory players, FoliaExecutionService execution,
                          BiConsumer<Player, ILargeMenuPacket> receive) {
        this.plugin = plugin;
        this.players = players;
        this.execution = execution;
        this.receive = receive;
        var messenger = plugin.getServer().getMessenger();
        messenger.registerOutgoingPluginChannel(plugin, CHANNEL);
        try {
            messenger.registerIncomingPluginChannel(plugin, CHANNEL, this);
        } catch (RuntimeException | Error failure) {
            messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL);
            throw failure;
        }
    }

    /** 未握手、已注销和没有具体连接代次的引用只能使用普通箱子。 */
    @Nullable UUID capability(FoliaOnlinePlayerRef player) {
        var link = links.get(player);
        return link != null && link.ready ? link.capability : null;
    }

    void disconnect(FoliaOnlinePlayerRef player) {
        links.remove(player);
    }

    /** 只保留已解码的意图和连接引用，不把来源玩家交给排队任务。 */
    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] message) {
        if (!CHANNEL.equals(channel) || work.isClosed() || message.length > ILargeMenuPacket.MAX_REQUEST) {
            return;
        }
        FoliaOnlinePlayerRef ref;
        ILargeMenuPacket request;
        try {
            ref = players.referenceOf(player);
            request = LargeMenuCodec.decodeClient(message);
        } catch (IllegalArgumentException | CancellationException rejected) {
            // 其他版本或已失效的发送端没有操作资格，不能让无效输入刷屏。
            return;
        }
        if (ref.connectionId() == null) {
            return;
        }
        Link link;
        if (request instanceof ILargeMenuPacket.Hello) {
            link = new Link();
            if (links.putIfAbsent(ref, link) != null) {
                return;
            }
            if (work.isClosed()) {
                links.remove(ref, link);
                return;
            }
        } else {
            link = links.get(ref);
            if (link == null || !link.ready && !(request instanceof ILargeMenuPacket.Ready)) {
                return;
            }
        }
        if (!link.admit()) {
            return;
        }
        try {
            work.track(execution.runForPlayer(ref, viewer -> {
                if (work.isClosed() || links.get(ref) != link) {
                    return;
                }
                if (request instanceof ILargeMenuPacket.Hello hello) {
                    send(viewer, new ILargeMenuPacket.Challenge(hello.nonce(), link.capability));
                } else if (request instanceof ILargeMenuPacket.Ready ready) {
                    if (link.capability.equals(ready.capability())) {
                        link.ready = true;
                    }
                } else {
                    receive.accept(viewer, request);
                }
            })).whenComplete((ignored, failure) -> {
                link.finished();
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    plugin.getLogger().log(Level.WARNING, "处理增强菜单请求失败。", TaskFuture.unwrapException(failure));
                }
            });
        } catch (RuntimeException failure) {
            link.finished();
            throw failure;
        }
    }

    /** 在调用方已核对的玩家实体域发送，不缓存玩家或登记其他协议。 */
    void send(Player player, ILargeMenuPacket packet) {
        if (!work.isClosed()) {
            player.sendPluginMessage(plugin, CHANNEL, LargeMenuCodec.encode(packet));
        }
    }

    /** 停止新请求并撤销未进入实体域的回调。 */
    @Override
    public void close() {
        if (!work.isClosed()) {
            work.close();
            links.clear();
            var messenger = plugin.getServer().getMessenger();
            try {
                messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, this);
            } finally {
                messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL);
            }
        }
    }

    /**
     * 限制同一连接的排队和每秒请求。交互与确认分开发送，允许小批连续到达。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private static final class Link {
        private final UUID capability = UUID.randomUUID();
        private volatile boolean ready;
        private int queued;
        private int requests;
        private long start = System.nanoTime();

        private synchronized boolean admit() {
            long now = System.nanoTime();
            if (now - start >= 1_000_000_000L) {
                start = now;
                requests = 0;
            }
            if (queued >= 4 || requests >= 48) {
                return false;
            }
            requests++;
            queued++;
            return true;
        }

        private synchronized void finished() {
            queued--;
        }
    }
}
