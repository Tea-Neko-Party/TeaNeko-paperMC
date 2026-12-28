package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.view.BlockPreviewFrame;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;
import org.zexnocs.teaneko.view.ILocalPreviewPacket.*;
import org.zexnocs.teaneko.view.LocalPreviewCodec;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Level;

import static org.zexnocs.teaneko.view.ILocalPreviewPacket.CHANNEL;

/**
 * 按实际连接协商客户端本地选面。上行只能更改预览开关及确认规则，不能提交位置或取得放置权。
 * 收到有效就绪后先同步撤下旧的服务端输出，再回显同一代次，避免两端同时接管。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public final class FoliaLocalPreview implements AutoCloseable, Listener, PluginMessageListener {
    /**
     * 此连接唯一的预览来源。未完成新协议协商的连接不能自行开启本地模式。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public enum Route {
        DISABLED, LOCAL, LEGACY, PARTICLES
    }

    /**
     * 从已发布的物品和放置定义提取的声明，整轮共享，逐连接只分配随机数和规则代次。
     *
     * @param tool 主手工具的实际注册物品
     * @param limit 本批件数上限
     * @param allowed 已允许的自定义副手材料
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    public record Definition(Item tool, int limit, List<Item> allowed) {
        public Definition {
            allowed = List.copyOf(allowed);
        }
    }

    private final JavaPlugin plugin;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final FoliaBlockPreview frames;
    private final Definition definition;
    private final Consumer<Player> changed;
    private final Map<FoliaOnlinePlayerRef, Link> links = new ConcurrentHashMap<>();
    private final StageScope work = new StageScope();
    private final boolean enabled = !"off".equals(System.getProperty("teaneko.render"));
    private final boolean network = enabled && Boolean.parseBoolean(System.getProperty("teaneko.render.client", "true"));

    /**
     * 仅由实际启用工具的初始化器持有，先于工具撤销控制信道。
     *
     * @param plugin 本轮插件
     * @param players 玩家连接目录
     * @param execution 负责在玩家实体域应用协商
     * @param frames 已有单玩家虚影通道
     * @param definition 本次启动的规则快照
     * @param changed 在实体域内同步切换服务端瞄准任务的入口
     */
    public FoliaLocalPreview(JavaPlugin plugin, FoliaPlayerDirectory players, FoliaExecutionService execution,
                             FoliaBlockPreview frames, Definition definition, Consumer<Player> changed) {
        this.plugin = plugin;
        this.players = players;
        this.execution = execution;
        this.frames = frames;
        this.definition = definition;
        this.changed = changed;
        if (!network) {
            return;
        }
        var server = plugin.getServer();
        var messenger = server.getMessenger();
        messenger.registerOutgoingPluginChannel(plugin, CHANNEL);
        try {
            messenger.registerIncomingPluginChannel(plugin, CHANNEL, this);
            server.getPluginManager().registerEvents(this, plugin);
        } catch (RuntimeException | Error failure) {
            close();
            throw failure;
        }
    }

    /**
     * @param player 当前实体域内玩家
     * @param ref 该玩家本次登录的引用
     * @return 服务器未推送目标时，明确区分已接管、显式关闭和需要本人粒子的连接
     */
    public Route route(Player player, FoliaOnlinePlayerRef ref) {
        if (!enabled || work.isClosed() || !players.isOnline(ref)) {
            return Route.DISABLED;
        }
        var link = links.get(ref);
        if (link != null && link.route != null) {
            return link.route;
        }
        return network && frames.available(player) && !player.getListeningPluginChannels().contains(CHANNEL)
                ? Route.LEGACY : Route.PARTICLES;
    }

    /** 在解码之前拒绝规则、异常长度和错误方向。排队任务只持有连接标识和不可变控制帧。 */
    @Override
    public void onPluginMessageReceived(String channel, Player player, byte[] data) {
        if (!network || !CHANNEL.equals(channel) || work.isClosed()
                || !(data.length == 18 && data[0] == 1 || data.length == 17 && (data[0] == 3 || data[0] == 4))) {
            return;
        }
        FoliaOnlinePlayerRef ref;
        ILocalPreviewPacket request;
        try {
            ref = players.referenceOf(player);
            request = LocalPreviewCodec.decode(data);
        } catch (IllegalArgumentException | CancellationException ignored) {
            return;
        }
        if (ref.connectionId() == null) {
            return;
        }
        var link = request instanceof Hello ? links.computeIfAbsent(ref, ignored -> new Link()) : links.get(ref);
        if (link == null || !link.admit()) {
            return;
        }
        if (work.isClosed() || !players.isOnline(ref)) {
            links.remove(ref, link);
            link.finished();
            return;
        }
        try {
            work.track(execution.runForPlayer(ref, viewer -> {
                if (!work.isClosed() && links.get(ref) == link && players.isOnline(ref)) {
                    receive(viewer, ref, link, request);
                }
            })).whenComplete((ignored, failure) -> {
                link.finished();
                if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                    plugin.getLogger().log(Level.WARNING, "处理本地预览协商失败。", TaskFuture.unwrapException(failure));
                }
            });
        } catch (RuntimeException failure) {
            link.finished();
            throw failure;
        }
    }

    /** 只有本次登录的实体回调能更新接管状态。撤销后清掉代次，迟到的就绪不能恢复旧授权。 */
    private void receive(Player player, FoliaOnlinePlayerRef ref, Link link, ILocalPreviewPacket request) {
        if (request instanceof Hello hello) {
            if (!link.nonces.add(hello.nonce())) {
                return;
            }
            if (link.nonces.size() > 16) {
                link.nonces.removeFirst();
            }
            link.reset(hello.enabled() ? Route.PARTICLES : Route.DISABLED);
            link.nonce = hello.nonce();
            frames.clear(player);
            changed.accept(player);
            if (hello.enabled() && player.getListeningPluginChannels().contains(CHANNEL)) {
                offer(player, ref, link);
            }
        } else if (request instanceof Ready ready && ready.grant().equals(link.grant)
                && link.route != Route.LOCAL && player.getListeningPluginChannels().contains(CHANNEL)) {
            link.stopTimeout();
            link.route = Route.LOCAL;
            frames.clear(player);
            changed.accept(player);
            if (!send(player, ready)) {
                link.reset(Route.PARTICLES);
                changed.accept(player);
            }
        } else if (request instanceof Revoke revoke && revoke.grant().equals(link.grant)) {
            link.reset(Route.PARTICLES);
            changed.accept(player);
        }
    }

    /** 未在百刻内确认的规则整份失效。超时只撤销当初发给该连接的那一份。 */
    private void offer(Player player, FoliaOnlinePlayerRef ref, Link link) {
        var grant = UUID.randomUUID();
        link.grant = grant;
        if (!send(player, new Rules(link.nonce, grant, definition.tool(), definition.limit(), definition.allowed()))) {
            link.reset(Route.PARTICLES);
            return;
        }
        link.timeout = work.track(execution.runForPlayerLater(ref, 100, viewer -> {
            if (!work.isClosed() && links.get(ref) == link && grant.equals(link.grant) && link.route != Route.LOCAL) {
                link.timeout = null;
                link.reset(Route.PARTICLES);
                send(viewer, new Revoke(grant));
                changed.accept(viewer);
            }
        }));
    }

    /** 编码溢出或通道撤销时降级整份规则，绝不截断材料清单。 */
    private boolean send(Player player, ILocalPreviewPacket packet) {
        try {
            player.sendPluginMessage(plugin, CHANNEL, LocalPreviewCodec.encode(packet));
            return true;
        } catch (RuntimeException failure) {
            plugin.getLogger().log(Level.WARNING, "本地预览通道发送失败，保留玩家个人粒子。", failure);
            return false;
        }
    }

    /** 兼容先收到 Hello 后登记监听，以及同一连接重新声明信道。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void registered(PlayerRegisterChannelEvent event) {
        if (!CHANNEL.equals(event.getChannel())) {
            return;
        }
        var player = event.getPlayer();
        try {
            var ref = players.referenceOf(player);
            var link = links.get(ref);
            if (link != null && link.nonce != null && link.grant == null && link.route == Route.PARTICLES) {
                offer(player, ref, link);
            }
            frames.clear(player);
            changed.accept(player);
        } catch (CancellationException ignored) {
            // 登录事件尚未发布，由正式加入后的持杖检查接管。
        }
    }

    /** 新端确实失去能力时降级本人粒子，不能因其同时声明了旧通道再发虚影。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void unregistered(PlayerUnregisterChannelEvent event) {
        if (!CHANNEL.equals(event.getChannel()) && !BlockPreviewFrame.CHANNEL.equals(event.getChannel())) {
            return;
        }
        var player = event.getPlayer();
        try {
            var ref = players.referenceOf(player);
            var link = links.get(ref);
            if (CHANNEL.equals(event.getChannel()) && link != null && link.route != Route.DISABLED) {
                link.reset(Route.PARTICLES);
            }
            changed.accept(player);
        } catch (CancellationException ignored) {
            // 断开的旧连接不能重启新连接的任务。
        }
    }

    /** 玩家目录摘除登录前撤销本连接，登记过的同名账号互不影响。 */
    @EventHandler(priority = EventPriority.LOWEST)
    public void quit(PlayerQuitEvent event) {
        try {
            var link = links.remove(players.referenceOf(event.getPlayer()));
            if (link != null) {
                link.reset(Route.DISABLED);
            }
        } catch (CancellationException ignored) {
            // 目录中已没有该次登录。
        }
    }

    /** 显式撤销协商、所有等待及消息监听。 */
    @Override
    public void close() {
        if (work.isClosed()) {
            return;
        }
        work.close();
        links.clear();
        if (network) {
            HandlerList.unregisterAll(this);
            var messenger = plugin.getServer().getMessenger();
            try {
                messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, this);
            } finally {
                messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL);
            }
        }
    }

    /**
     * 只有接收计数允许被网络回调并发触及，预览路由和规则代次归该次登录的实体域独占。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private static final class Link {
        private final LinkedHashSet<UUID> nonces = new LinkedHashSet<>();
        private @Nullable Route route;
        private @Nullable UUID grant;
        private @Nullable UUID nonce;
        private @Nullable CompletableFuture<Void> timeout;
        private int pending;
        private int requests;
        private long start = System.nanoTime();

        /** 有界接收控制帧，不允许按客户端发送速率创建无限实体任务。 */
        private synchronized boolean admit() {
            long now = System.nanoTime();
            if (now - start >= 1_000_000_000L) {
                start = now;
                requests = 0;
            }
            if (pending >= 4 || requests >= 16) {
                return false;
            }
            pending++;
            requests++;
            return true;
        }

        private synchronized void finished() {
            pending--;
        }

        private void stopTimeout() {
            if (timeout != null) {
                timeout.cancel(false);
                timeout = null;
            }
        }

        private void reset(Route next) {
            stopTimeout();
            grant = null;
            route = next;
        }
    }
}
