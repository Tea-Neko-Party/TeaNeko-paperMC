package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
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
import java.util.concurrent.locks.ReentrantLock;

/**
 * 面向单个玩家的短期方块虚影与原版落点粒子。玩家实体域只借用本次选取，放置时仍须按实物重新判定。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
@TeaNekoInitializer(priority = 700, dependsOn = FoliaPlayerDirectory.class)
public final class FoliaBlockPreview implements ITeaNekoInitializer {
    private static final Particle.DustOptions MARKER = new Particle.DustOptions(Color.fromRGB(0x62EBFF), 1.0f);
    private static final int POINTS_PER_ROUND = 24;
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

    /** 关闭客户端通道时保留原版粒子，关闭全部渲染时不创建任何预览预算。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        if ("off".equals(System.getProperty("teaneko.render"))) {
            return;
        }
        channels.register(() -> new Channel(plugin, players), channel -> {
            if (!channel.network) {
                return;
            }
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
        var channel = channels.current();
        return channel != null && channel.network && player.isOnline()
                && player.getListeningPluginChannels().contains(BlockPreviewFrame.CHANNEL);
    }

    /**
     * 原版路线在射线之前申请一次全服探测额度。未获额度时跳过本轮，不积压重算。
     *
     * @return 预览运行中且当前 50 毫秒窗口尚有探测额度
     */
    public boolean tryParticleProbe() {
        var channel = channels.current();
        return channel != null && channel.probes.reserve(1) != 0;
    }

    /**
     * 玩家实体域按计划顺序轮转，每次最多发送 24 个本人可见的单点。预算不足时保留未发送的位置。
     *
     * @param player 已选用原版路线的当前玩家
     * @param anchor 已按实际触距核实的射线命中格
     * @param face 命中的六向面
     * @param targets 本次有序实物计划，仅读取坐标
     * @param cursor 上次返回的位置，切换目标时从零开始
     * @return 下一次起始位置
     */
    public int particles(Player player, Block anchor, BlockFace face, Map<Block, BlockData> targets, int cursor) {
        var channel = channels.current();
        int size = targets.size();
        if (channel == null || size == 0 || size > BlockPreviewFrame.MAX_TARGETS || !face.isCartesian()
                || !Bukkit.isOwnedByCurrentRegion(player) || !player.isOnline() || channel.connection(player) == null
                || anchor.getWorld() != player.getWorld()) {
            return 0;
        }
        int start = Math.floorMod(cursor, size);
        int count = channel.points.reserve(Math.min(size, POINTS_PER_ROUND));
        if (count == 0) {
            return start;
        }
        var eye = player.getEyeLocation();
        var world = player.getWorld();
        int minHeight = world.getMinHeight();
        int maxHeight = world.getMaxHeight();
        int nx = face.getModX();
        int ny = face.getModY();
        int nz = face.getModZ();
        int plane = anchor.getX() * nx + anchor.getY() * ny + anchor.getZ() * nz;
        var blocks = targets.keySet().toArray(Block[]::new);
        for (int index = 0; index < count && channels.current() == channel; index++) {
            var block = blocks[(start + index) % size];
            if (block.getWorld() != world) {
                continue;
            }
            int x = block.getX();
            int y = block.getY();
            int z = block.getZ();
            // 同一底面上的叠合格让标记略突出命中面，避免粒子埋在原有半砖中。
            double offset = x * nx + y * ny + z * nz == plane ? 0.54 : 0.0;
            double px = x + 0.5 + nx * offset;
            double py = y + 0.5 + ny * offset;
            double pz = z + 0.5 + nz * offset;
            double dx = px - eye.getX();
            double dy = py - eye.getY();
            double dz = pz - eye.getZ();
            if (dx * dx + dy * dy + dz * dz > 32 * 32 || y < minHeight || y >= maxHeight
                    || !Bukkit.isOwnedByCurrentRegion(world, x >> 4, z >> 4) || !world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            player.spawnParticle(Particle.DUST, px, py, pz, 1, 0, 0, 0, 0, MARKER, false);
        }
        return (start + count) % size;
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
     * 同一初始化周期内所有区域共享的 50 毫秒额度。争用时跳过，绝不在锁内访问世界或连接。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.10.0
     * @version MC-1.10.0
     */
    private static final class ParticleBudget {
        private final ReentrantLock gate = new ReentrantLock();
        private final int limit;
        private long start;
        private int used;

        ParticleBudget(int limit) {
            this.limit = limit;
        }

        /**
         * 以第一次申请为窗口起点，批量预留时只扣除剩余可用额度。
         *
         * @param requested 本轮拟用额度
         * @return 实际获得的额度，锁被占用或额度耗尽时为零
         */
        int reserve(int requested) {
            if (!gate.tryLock()) {
                return 0;
            }
            try {
                long now = System.nanoTime();
                if (used == 0 || now - start >= 50_000_000L) {
                    start = now;
                    used = 0;
                }
                int granted = Math.min(requested, limit - used);
                used += granted;
                return granted;
            } finally {
                gate.unlock();
            }
        }
    }

    /**
     * 一个初始化周期内的连接缓存和监听。每条连接由其玩家实体域串行提交，不跨代复用。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.10.0
     */
    private static final class Channel implements Listener, AutoCloseable {
        private final boolean network = Boolean.parseBoolean(System.getProperty("teaneko.render.client", "true"));
        private final ParticleBudget probes = new ParticleBudget(12);
        private final ParticleBudget points = new ParticleBudget(192);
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
            if (network) {
                HandlerList.unregisterAll(this);
                sent.clear();
                plugin.getServer().getMessenger().unregisterOutgoingPluginChannel(plugin, BlockPreviewFrame.CHANNEL);
            }
        }
    }
}
