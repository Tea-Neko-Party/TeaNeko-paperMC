package org.zexnocs.teaneko.mc.feature.itembrowser;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.station.FoliaStationService;
import org.zexnocs.teaneko.view.IRecipePacket;
import org.zexnocs.teaneko.view.IRecipePacket.Hello;
import org.zexnocs.teaneko.view.RecipeCatalog;
import org.zexnocs.teaneko.view.RecipeCatalogCodec;
import org.zexnocs.teaneko.view.RecipeCatalogCodec.Prepared;

import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;

import static org.zexnocs.teaneko.view.IRecipePacket.CHANNEL;

/**
 * 公开配方的按需同步。只有主动订阅且持有图鉴权限的本次连接可以取得目录，与渲染和菜单能力无关。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
@TeaNekoInitializer(dependsOn = {FoliaExecutionService.class, FoliaStationService.class})
public final class FoliaRecipeChannel implements ITeaNekoInitializer {
    private final FoliaRecipeService recipes;
    private final FoliaPlayerDirectory players;
    private final FoliaExecutionService execution;
    private final RegistrationSlot<Binding> binding = new RegistrationSlot<>("公开配方通道", Binding::close);

    public FoliaRecipeChannel(FoliaRecipeService recipes, FoliaPlayerDirectory players,
                              FoliaExecutionService execution) {
        this.recipes = recipes;
        this.players = players;
        this.execution = execution;
    }

    /** 在工作站登记成功后开放独立通道，未安装配套客户端的连接不产生订阅。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        binding.register(() -> new Binding(plugin, recipes, players, execution), Binding::register);
    }

    /** 停用与初始化回滚共用一次撤销操作。 */
    @Override
    public void close() {
        binding.close();
    }

    /**
     * 一个已编译快照只编码一次。连接借用编码结果，不拥有共享任务的取消权。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private record Edition(RecipeCatalog source, CompletionStage<@Nullable Prepared> encoded) {
    }

    /**
     * 连接与订阅分离。换订阅号不能绕过本连接的并发限制，也不能续期此前的目录。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private static final class Link {
        private final FoliaOnlinePlayerRef player;
        private long window = System.nanoTime();
        private int requests;
        private boolean busy;
        private @Nullable UUID delivered;
        private long lastFull;
        private String revision = "";

        private Link(FoliaOnlinePlayerRef player) {
            this.player = player;
        }

        /** 同时只保留一次请求。常规每五秒续订，允许短时间重建客户端运行期。 */
        private synchronized boolean admit() {
            long now = System.nanoTime();
            if (now - window >= 1_000_000_000L) {
                window = now;
                requests = 0;
            }
            if (busy || requests >= 4) {
                return false;
            }
            requests++;
            busy = true;
            return true;
        }

        private synchronized void finish() {
            busy = false;
        }
    }

    /**
     * 一轮插件生命周期内的监听、连接索引和共享编码。所有权限检查与发包均在对应玩家实体域。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private static final class Binding implements Listener, PluginMessageListener, AutoCloseable {
        private static final int PAGES_PER_TICK = 4;
        private final JavaPlugin plugin;
        private final FoliaRecipeService recipes;
        private final FoliaPlayerDirectory players;
        private final FoliaExecutionService execution;
        private final ConcurrentMap<FoliaOnlinePlayerRef, Link> links = new ConcurrentHashMap<>();
        private final StageScope work = new StageScope();
        private final AtomicLong epochs = new AtomicLong();
        private @Nullable Edition cached;

        private Binding(JavaPlugin plugin, FoliaRecipeService recipes, FoliaPlayerDirectory players,
                        FoliaExecutionService execution) {
            this.plugin = plugin;
            this.recipes = recipes;
            this.players = players;
            this.execution = execution;
        }

        private void register() {
            var server = plugin.getServer();
            server.getMessenger().registerOutgoingPluginChannel(plugin, CHANNEL);
            server.getMessenger().registerIncomingPluginChannel(plugin, CHANNEL, this);
            server.getPluginManager().registerEvents(this, plugin);
        }

        /** 在调度前限制帧长、方向和频率。跨域仅传递不可变请求和绑定了本次登录的引用。 */
        @Override
        public void onPluginMessageReceived(String channel, Player player, byte[] message) {
            if (!CHANNEL.equals(channel) || work.isClosed() || message.length > IRecipePacket.MAX_REQUEST) {
                return;
            }
            Hello request;
            FoliaOnlinePlayerRef ref;
            try {
                request = RecipeCatalogCodec.decodeClient(message);
                ref = players.referenceOf(player);
            } catch (IllegalArgumentException | CancellationException invalid) {
                // 不兼容的请求及离线连接没有订阅资格。
                return;
            }
            if (ref.connectionId() == null) {
                return;
            }
            var link = links.computeIfAbsent(ref, Link::new);
            if (work.isClosed() || !players.isOnline(ref)) {
                links.remove(ref, link);
                return;
            }
            if (!link.admit()) {
                return;
            }
            try {
                work.track(execution.supplyForPlayer(ref, viewer -> {
                    if (work.isClosed() || links.get(ref) != link) {
                        return null;
                    }
                    if (!viewer.hasPermission(FoliaRecipePages.PERMISSION)) {
                        clear(viewer, link, request);
                        return null;
                    }
                    return edition();
                })).thenCompose(edition -> {
                    if (edition == null) {
                        return CompletableFuture.completedFuture(null);
                    }
                    return edition.encoded().thenCompose(data ->
                            publish(link, request, edition.source(), data, epochs.incrementAndGet(), 0));
                }).whenComplete((ignored, failure) -> {
                    link.finish();
                    if (failure != null && !(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        plugin.getLogger().log(Level.WARNING, "公开配方同步失败。", TaskFuture.unwrapException(failure));
                    }
                });
            } catch (RuntimeException failure) {
                link.finish();
                throw failure;
            }
        }

        /** 仅切换快照时创建异步编码。错误在该快照只记录一次，拒绝以旧内容应答。 */
        private synchronized Edition edition() {
            if (work.isClosed()) {
                throw new CancellationException("公开配方通道已关闭。");
            }
            var source = recipes.catalog();
            if (cached == null || cached.source() != source) {
                var task = work.track(execution.supplyAsync(() -> RecipeCatalogCodec.prepare(source)));
                cached = new Edition(source, task.exceptionally(failure -> {
                    if (!(TaskFuture.unwrapException(failure) instanceof CancellationException)) {
                        plugin.getLogger().log(Level.WARNING, "无法发布当前公开配方目录。",
                                TaskFuture.unwrapException(failure));
                    }
                    return null;
                }));
            }
            return cached;
        }

        /** 限制单刻发送量。换版、权限变化或注销使余下分片失效，只有完整发送过的订阅可以续期。 */
        private CompletionStage<Void> publish(Link link, Hello request, RecipeCatalog source, @Nullable Prepared data,
                                              long epoch, int start) {
            if (work.isClosed() || links.get(link.player) != link) {
                return CompletableFuture.completedFuture(null);
            }
            return work.track(execution.supplyForPlayer(link.player, viewer -> {
                for (int index = start; index < start + PAGES_PER_TICK; index++) {
                    if (work.isClosed() || links.get(link.player) != link) {
                        return false;
                    }
                    if (data == null || recipes.catalog() != source
                            || !viewer.hasPermission(FoliaRecipePages.PERMISSION)) {
                        clear(viewer, link, request);
                        return false;
                    }
                    if (index == 0 && request.nonce().equals(link.delivered) && data.revision().equals(link.revision)) {
                        if (data.revision().equals(request.knownRevision())) {
                            send(viewer, new IRecipePacket.Renew(request.nonce(), epoch, data.revision()));
                            return false;
                        }
                        if (System.nanoTime() - link.lastFull < 1_000_000_000L) {
                            return false;
                        }
                    }
                    send(viewer, data.page(request.nonce(), epoch, index));
                    if (index + 1 == data.pageCount()) {
                        link.delivered = request.nonce();
                        link.revision = data.revision();
                        link.lastFull = System.nanoTime();
                        return false;
                    }
                }
                return true;
            })).thenCompose(more -> more
                    ? publish(link, request, source, data, epoch, start + PAGES_PER_TICK)
                    : CompletableFuture.completedFuture(null));
        }

        /** 撤销代次高于正在发送的半批，重新授权后必须再次取得全量。 */
        private void clear(Player player, Link link, Hello request) {
            link.delivered = null;
            link.revision = "";
            send(player, new IRecipePacket.Clear(request.nonce(), epochs.incrementAndGet()));
        }

        private void send(Player player, IRecipePacket packet) {
            player.sendPluginMessage(plugin, CHANNEL, RecipeCatalogCodec.encode(packet));
        }

        /** 在玩家目录移除连接前释放本次登录。 */
        @EventHandler(priority = EventPriority.LOWEST)
        public void onQuit(PlayerQuitEvent event) {
            disconnect(event.getPlayer());
        }

        /** 客户端撤销本通道时，迟到的编码结果不可再向该订阅发送。 */
        @EventHandler
        public void onUnregister(PlayerUnregisterChannelEvent event) {
            if (CHANNEL.equals(event.getChannel())) {
                disconnect(event.getPlayer());
            }
        }

        private void disconnect(Player player) {
            try {
                links.remove(players.referenceOf(player));
            } catch (CancellationException offline) {
                // 旧连接已经从玩家目录移除，不能按账号删除新连接。
            }
        }

        /** 先阻止在途工作发包，再注销监听。即便只完成了部分注册也可释放。 */
        @Override
        public void close() {
            work.close();
            links.clear();
            synchronized (this) {
                cached = null;
            }
            var messenger = plugin.getServer().getMessenger();
            try {
                HandlerList.unregisterAll(this);
            } finally {
                try {
                    messenger.unregisterIncomingPluginChannel(plugin, CHANNEL, this);
                } finally {
                    messenger.unregisterOutgoingPluginChannel(plugin, CHANNEL);
                }
            }
        }
    }
}
