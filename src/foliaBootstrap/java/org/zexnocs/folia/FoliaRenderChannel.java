package org.zexnocs.folia;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.shorts.Short2ObjectLinkedOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.configuration.ServerboundSelectKnownPacks;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundBundlePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer.ServerResourcePackInfo;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;
import org.zexnocs.teaneko.view.EarlyPack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 连接私有的收发状态。出站只在写入成功后记账，登录配置阶段即可接收资源包回执。
 * 监听者可在玩家域绑定和解绑，网络线程不读取 Bukkit、世界存档或插件上下文。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.2
 * @version MC-1.10.0
 */
public final class FoliaRenderChannel extends ChannelDuplexHandler {
    FoliaMannequins mannequins;
    private static final Identifier PACK_CHANNEL = Identifier.parse(EarlyPack.CHANNEL);
    private final LongOpenHashSet visible = new LongOpenHashSet();
    private final Map<UUID, Pack> packs = new HashMap<>();
    private @Nullable FoliaBundledPack candidate;
    private @Nullable EarlyPack local;
    private boolean selected;
    private String dimension = "";
    private @Nullable Binding binding;
    private boolean closed;

    /**
     * 只有发送过的请求才能接收对应 UUID 的成功回执。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private record Pack(String hash, boolean loaded) {
    }

    /**
     * 订阅长期仅保存配套包和世界的稳定标识。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.4.0
     */
    private record Binding(String dimension, UUID pack, String digest, IFoliaViewObserver observer) {
    }

    /** 人形跟踪早于玩家加入和插件订阅，覆盖连接的整个游戏阶段。 */
    @Override
    public void handlerAdded(ChannelHandlerContext context) {
        mannequins = new FoliaMannequins(context);
    }

    /** 同步交付初始快照与注册之间到达的通知。旧解绑动作不能撤销新的订阅。 */
    synchronized Runnable bind(String world, UUID pack, String digest, IFoliaViewObserver observer) {
        if (closed || binding != null) {
            throw new IllegalStateException("连接已关闭或已有展示订阅。");
        }
        var next = new Binding(world, pack, digest, observer);
        binding = next;
        try {
            reportPack(next);
            if (world.equals(dimension)) {
                visible.forEach((long key) -> observer.chunk(ChunkPos.getX(key), ChunkPos.getZ(key), true));
            }
        } catch (RuntimeException failure) {
            mannequins.bind(null);
            binding = null;
            throw failure;
        }
        return () -> {
            synchronized (this) {
                if (binding == next) {
                    mannequins.bind(null);
                    binding = null;
                }
            }
        };
    }

    /** 不保留整个区块包，也不为其他类型的数据包分配完成监听器。 */
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
        Runnable sent;
        if (message instanceof ClientboundLevelChunkWithLightPacket packet) {
            long key = ChunkPos.pack(packet.x(), packet.z());
            sent = () -> chunk(key, true);
        } else if (message instanceof ClientboundForgetLevelChunkPacket packet) {
            long key = packet.pos().pack();
            sent = () -> chunk(key, false);
        } else if (message instanceof ClientboundLoginPacket packet) {
            String level = packet.commonPlayerSpawnInfo().dimension().identifier().toString();
            mannequins.reset(true, packet.commonPlayerSpawnInfo().gameType());
            sent = () -> reset(level);
        } else if (message instanceof ClientboundRespawnPacket packet) {
            String level = packet.commonPlayerSpawnInfo().dimension().identifier().toString();
            mannequins.reset(!level.equals(dimension), packet.commonPlayerSpawnInfo().gameType());
            sent = () -> reset(level);
        } else if (message instanceof ClientboundResourcePackPushPacket packet) {
            var id = packet.id();
            var digest = packet.hash();
            sent = () -> request(id, digest);
        } else if (message instanceof ClientboundResourcePackPopPacket packet) {
            var id = packet.id().orElse(null);
            sent = () -> request(id, null);
        } else {
            if (message instanceof ClientboundBlockUpdatePacket packet && packet.getBlockState().is(Blocks.GLASS)
                    && hideGlass(packet.getPos())) {
                message = new ClientboundBlockUpdatePacket(packet.getPos(), Blocks.BARRIER.defaultBlockState());
            } else if (message instanceof ClientboundSectionBlocksUpdatePacket packet) {
                message = maskSection(packet);
            }
            var delivery = message instanceof ClientboundAddEntityPacket || message instanceof ClientboundBundlePacket
                    ? promise.unvoid() : promise;
            context.write(mannequins.outbound(message, delivery), delivery);
            return;
        }
        context.write(message, promise.unvoid()).addListener(future -> {
            if (future.isSuccess()) {
                sent.run();
            }
        });
    }

    /** 只允许本世界已经成功发出的区块使用当前订阅的遮蔽快照。 */
    private synchronized boolean hideGlass(BlockPos pos) {
        return binding != null && dimension.equals(binding.dimension()) && visible.contains(ChunkPos.pack(pos))
                && binding.observer().hideGlass(pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * 原包可能由多个连接共用，且遍历时复用方块坐标对象。只记下需遮蔽的坐标值，
     * 命中后按原有顺序重建这一份区块节更新，避免先发玻璃再补屏障。
     */
    private synchronized ClientboundSectionBlocksUpdatePacket maskSection(ClientboundSectionBlocksUpdatePacket packet) {
        if (binding == null || !dimension.equals(binding.dimension()) || visible.isEmpty()) {
            return packet;
        }
        var hidden = new LongOpenHashSet(1);
        packet.runUpdates((pos, state) -> {
            if (state.is(Blocks.GLASS) && hideGlass(pos)) {
                hidden.add(pos.asLong());
            }
        });
        if (hidden.isEmpty()) {
            return packet;
        }
        var section = SectionPos.of(BlockPos.of(hidden.iterator().nextLong()));
        var updates = new Short2ObjectLinkedOpenHashMap<BlockState>();
        packet.runUpdates((pos, state) -> updates.put(SectionPos.sectionRelativePos(pos),
                hidden.contains(pos.asLong()) ? Blocks.BARRIER.defaultBlockState() : state));
        return new ClientboundSectionBlocksUpdatePacket(section, updates);
    }

    /**
     * 在配置任务入队时开始新一轮协商。强制包始终沿用原版任务，已有同 ID 请求时不能混用两种来源。
     *
     * @param info 原版从服务端配置读取的资源包
     * @return 匹配时发送一次询问，其他情况保留原版流程
     */
    public synchronized @Nullable ClientboundCustomPayloadPacket offerPack(ServerResourcePackInfo info) {
        var registered = FoliaBundledPack.REGISTERED.get();
        selected = false;
        candidate = null;
        local = null;
        if (closed || info.isRequired() || registered == null
                || !registered.matches(info.id(), info.hash()) || packs.containsKey(info.id())) {
            return null;
        }
        candidate = registered;
        local = new EarlyPack(UUID.randomUUID(), -1, "");
        return new ClientboundCustomPayloadPacket(new DiscardedPayload(PACK_CHANNEL, local.encode()));
    }

    /**
     * 推包前复核登记代次和最新指纹。无有效答复时立即撤销候选，迟到的答复不能撤销原版任务。
     *
     * @param info 原版实际即将推送的资源包
     * @return 本连接可使用自带资源，无需创建原版推包任务
     */
    public synchronized boolean selectPack(ServerResourcePackInfo info) {
        if (info.isRequired() || candidate == null || candidate != FoliaBundledPack.REGISTERED.get()
                || !candidate.matches(info.id(), info.hash()) || local == null
                || !candidate.fingerprint().equals(local.fingerprint())) {
            local = null;
            candidate = null;
            return false;
        }
        selected = true;
        return true;
    }

    /** 已选用的资源可以跨同内容插件重启复用，不将旧登记的在途询问算作新登记的答复。 */
    synchronized boolean bundledPack(UUID pack, String digest) {
        return selected && candidate != null && candidate.matches(pack, digest)
                && candidate.equals(FoliaBundledPack.REGISTERED.get())
                && local != null && candidate.fingerprint().equals(local.fingerprint());
    }

    /** 首次答复必须属于本次询问。后续重载只影响已确认过的连接，旧序号不能恢复已撤销的资源。 */
    private synchronized void updateLocal(EarlyPack status) {
        if (local == null || !local.nonce().equals(status.nonce()) || status.revision() <= local.revision()) {
            return;
        }
        if (local.revision() == -1 && (status.revision() != 0 || candidate == null
                || !candidate.fingerprint().equals(status.fingerprint()))) {
            local = null;
            return;
        }
        local = status;
        if (selected && binding != null) {
            reportPack(binding);
        }
    }

    /** 原版回执和自定义消息仍由服务端原有处理器消费，不代发任何资源包回执。 */
    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
        try {
            if (message instanceof ServerboundResourcePackPacket packet && packet.action().isTerminal()) {
                response(packet.id(), packet.action() == ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED);
            } else if (message instanceof ServerboundCustomPayloadPacket packet
                    && packet.payload() instanceof DiscardedPayload payload && PACK_CHANNEL.equals(payload.id())) {
                EarlyPack.decode(payload.data()).ifPresent(this::updateLocal);
            } else if (message instanceof ServerboundSelectKnownPacks) {
                // 按网络到达次序截止首次答复。不能利用服务端排队或玩家阅读行为准则的时间补答。
                synchronized (this) {
                    if (local != null && local.revision() == -1) {
                        local = null;
                    }
                }
            }
        } finally {
            context.fireChannelRead(message);
        }
    }

    private synchronized void reset(String level) {
        if (closed) {
            return;
        }
        if (!dimension.equals(level)) {
            visible.clear();
            dimension = level;
        }
        if (binding != null) {
            binding.observer().reset();
        }
    }

    private synchronized void chunk(long key, boolean sent) {
        if (closed) {
            return;
        }
        boolean changed = sent ? visible.add(key) : visible.remove(key);
        if (binding != null && dimension.equals(binding.dimension())) {
            if (changed) {
                binding.observer().chunk(ChunkPos.getX(key), ChunkPos.getZ(key), sent);
            } else if (sent) {
                binding.observer().chunkResent(ChunkPos.getX(key), ChunkPos.getZ(key));
            }
        }
    }

    /** 清空全部或指定资源包，新的推送必须重新等待加载完成。 */
    private synchronized void request(@Nullable UUID id, @Nullable String hash) {
        if (closed) {
            return;
        }
        if (candidate != null && (id == null || candidate.id().equals(id))) {
            selected = false;
            candidate = null;
            local = null;
        }
        if (id == null) {
            packs.clear();
        } else if (hash == null) {
            packs.remove(id);
        } else {
            packs.put(id, new Pack(hash, false));
        }
        if (binding != null && (id == null || id.equals(binding.pack()))) {
            reportPack(binding);
        }
    }

    /** 拒绝或失败后撤销本次请求，迟到的成功回执不能重新启用已失效的包。 */
    private synchronized void response(UUID id, boolean loaded) {
        var pack = loaded ? packs.get(id) : packs.remove(id);
        if (pack == null || pack.loaded() == loaded) {
            return;
        }
        if (loaded) {
            packs.put(id, new Pack(pack.hash(), true));
        }
        if (binding != null && id.equals(binding.pack())) {
            reportPack(binding);
        }
    }

    /** 菜单和世界展示共享本连接的资源事实。仅靠其他包的加载成功不能取得资格。 */
    synchronized boolean resourcesAvailable(UUID pack, String digest) {
        var remote = packs.get(pack);
        return !closed && (bundledPack(pack, digest)
                || remote != null && remote.loaded() && digest.equalsIgnoreCase(remote.hash()));
    }

    private void reportPack(Binding target) {
        boolean ready = resourcesAvailable(target.pack(), target.digest());
        target.observer().ready(ready);
        mannequins.bind(ready && dimension.equals(target.dimension()) ? target.observer() : null);
    }

    /** 断开时先撤销连接状态，再通知监听方取消任务。 */
    @Override
    public void channelInactive(ChannelHandlerContext context) throws Exception {
        Binding previous;
        synchronized (this) {
            closed = true;
            mannequins.close();
            visible.clear();
            packs.clear();
            candidate = null;
            local = null;
            selected = false;
            previous = binding;
            binding = null;
        }
        try {
            if (previous != null) {
                previous.observer().disconnected();
            }
        } finally {
            context.fireChannelInactive();
        }
    }
}
