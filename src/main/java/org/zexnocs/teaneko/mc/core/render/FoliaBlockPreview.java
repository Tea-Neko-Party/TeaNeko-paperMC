package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerUnregisterChannelEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.view.BlockPreviewFrame;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Cell;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Position;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Scene;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 面向单个玩家的短期方块虚影。调用方在玩家实体域内借出本次选取，放置时仍须按实物重新判定。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(priority = 700, dependsOn = FoliaPlayerDirectory.class)
public final class FoliaBlockPreview implements ITeaNekoInitializer {
    private final FoliaPlayerDirectory players;
    private final ILogger logger;
    private final AtomicLong sequence = new AtomicLong();
    private final RegistrationSlot<Channel> channels = new RegistrationSlot<>("方块预览", Channel::close);

    /**
     * @param players 用于区分同一账号的不同连接
     * @param logger 可选通道发送失败时的诊断入口
     */
    public FoliaBlockPreview(FoliaPlayerDirectory players, ILogger logger) {
        this.players = players;
        this.logger = logger;
    }

    /** 只注册下行通道。客户端通过原版通道登记声明支持的版本。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (!Boolean.parseBoolean(System.getProperty("teaneko.render.client", "true"))
                || "off".equals(System.getProperty("teaneko.render"))) {
            return;
        }
        channels.register(() -> new Channel(plugin, players), channel -> {
            var server = plugin.getServer();
            server.getMessenger().registerOutgoingPluginChannel(plugin, BlockPreviewFrame.CHANNEL);
            server.getPluginManager().registerEvents(channel, plugin);
        });
    }

    /**
     * @param player 当前实体域的玩家
     * @return 本次连接是否已声明支持预览
     */
    public boolean available(Player player) {
        return channels.current() != null && player.isOnline()
                && player.getListeningPluginChannels().contains(BlockPreviewFrame.CHANNEL);
    }

    /**
     * 以本批位置整体替换旧虚影。准星未变时仍由调用方随复核结果续期。
     *
     * @param player 当前实体域的玩家
     * @param anchor 准星命中的真实方块
     * @param face 本次命中的面
     * @param tool 主手插件物品标识
     * @param targets 按计划顺序给出的目标格和拟放状态，已由调用方核对所在执行域
     */
    public void show(Player player, Block anchor, BlockFace face, NamespacedKey tool, Map<Block, BlockData> targets) {
        var channel = channels.current();
        if (channel == null || !available(player)) {
            return;
        }
        var connection = channel.connection(player);
        if (connection == null) {
            return;
        }
        var world = player.getWorld();
        var inventory = player.getInventory();
        var main = inventory.getItemInMainHand();
        var offhand = inventory.getItemInOffHand();
        if (targets.isEmpty() || targets.size() > BlockPreviewFrame.MAX_TARGETS || !face.isCartesian()
                || anchor.getWorld() != world || main.isEmpty() || offhand.isEmpty()) {
            clear(player);
            return;
        }
        Scene scene;
        try {
            var cells = new ArrayList<Cell>(targets.size());
            var states = new HashMap<BlockData, String>();
            for (var entry : targets.entrySet()) {
                var block = entry.getKey();
                if (block.getWorld() != world) {
                    clear(player);
                    return;
                }
                // 只借用坐标，不取目标格的实际方块状态，也不触发区块加载。
                var pos = new Position(block.getX(), block.getY(), block.getZ());
                cells.add(new Cell(pos, states.computeIfAbsent(entry.getValue(), BlockData::getAsString)));
            }
            var hit = new Position(anchor.getX(), anchor.getY(), anchor.getZ());
            scene = new Scene(world.getKey().asString(), hit, face.name(), tool.asString(), inventory.getHeldItemSlot(),
                    main.getAmount(), offhand.getType().key().asString(), offhand.getAmount(), cells);
        } catch (IllegalArgumentException failure) {
            clear(player);
            logger.warn("方块预览", "当前方块状态无法表示为预览，保留原版操作。", failure);
            return;
        }
        var previous = channel.sent.get(connection);
        int tick = player.getTicksLived();
        if (previous != null && tick - previous.tick >= 0 && tick - previous.tick < BlockPreviewFrame.HEARTBEAT_TICKS
                && previous.scene.equals(scene)) {
            return;
        }
        publish(channel, player, connection, new Published(scene, tick));
    }

    /** @param player 需要撤销本轮预览的玩家 */
    public void clear(Player player) {
        var channel = channels.current();
        if (channel != null) {
            var connection = channel.connection(player);
            if (connection != null && channel.sent.remove(connection) != null && available(player)) {
                publish(channel, player, connection, null);
            }
        }
    }

    /** 只有当前登记的通道可以发送。发送失败只影响本次展示，客户端会自行撤销未续期的虚影。 */
    private void publish(Channel channel, Player player, FoliaOnlinePlayerRef connection, @Nullable Published next) {
        var frame = new BlockPreviewFrame(sequence.incrementAndGet(), Optional.ofNullable(next).map(Published::scene));
        if (channels.current() != channel) {
            return;
        }
        try {
            player.sendPluginMessage(channel.plugin, BlockPreviewFrame.CHANNEL, frame.encode());
            if (next != null && channels.current() == channel) {
                channel.sent.put(connection, next);
            }
        } catch (RuntimeException failure) {
            channel.sent.remove(connection);
            if (channels.current() == channel && players.isOnline(connection)) {
                logger.warn("方块预览", "无法向当前连接发送方块虚影。", failure);
            }
        }
    }

    /** 无独立定时任务。停止发布后，未送达撤销的虚影由客户端短期租约兜底。 */
    @Override
    public void close() {
        channels.close();
    }

    /**
     * 最近一次成功发送的值快照和玩家刻，用于合并相同计划。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Published(Scene scene, int tick) {
    }

    /**
     * 一个初始化周期内的连接缓存和监听。每条连接由其玩家实体域串行提交，不跨代复用。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private static final class Channel implements Listener, AutoCloseable {
        private final JavaPlugin plugin;
        private final FoliaPlayerDirectory players;
        private final Map<FoliaOnlinePlayerRef, Published> sent = new ConcurrentHashMap<>();

        Channel(JavaPlugin plugin, FoliaPlayerDirectory players) {
            this.plugin = plugin;
            this.players = players;
        }

        /** 旧玩家的迟到事件不能影响同一账号新建立的连接。 */
        private @Nullable FoliaOnlinePlayerRef connection(Player player) {
            try {
                return players.referenceOf(player);
            } catch (CancellationException ignored) {
                return null;
            }
        }

        private void forget(Player player) {
            var connection = connection(player);
            if (connection != null) {
                sent.remove(connection);
            }
        }

        /** 在玩家目录移除本次登录前释放快照。 */
        @EventHandler(priority = EventPriority.LOWEST)
        public void onQuit(PlayerQuitEvent event) {
            forget(event.getPlayer());
        }

        /** 新世界的第一帧不能被旧世界的心跳抑制。 */
        @EventHandler
        public void onWorldChange(PlayerChangedWorldEvent event) {
            forget(event.getPlayer());
        }

        /** 同一连接重新登记时，直接发送首次完整快照。 */
        @EventHandler
        public void onUnregister(PlayerUnregisterChannelEvent event) {
            if (BlockPreviewFrame.CHANNEL.equals(event.getChannel())) {
                forget(event.getPlayer());
            }
        }

        /** 包括监听注册中途失败时的释放。 */
        @Override
        public void close() {
            HandlerList.unregisterAll(this);
            sent.clear();
            plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, BlockPreviewFrame.CHANNEL);
        }
    }
}
