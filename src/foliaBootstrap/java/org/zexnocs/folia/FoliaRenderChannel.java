package org.zexnocs.folia;

import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.shorts.Short2ObjectLinkedOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.protocol.common.ClientboundResourcePackPopPacket;
import net.minecraft.network.protocol.common.ClientboundResourcePackPushPacket;
import net.minecraft.network.protocol.common.ServerboundResourcePackPacket;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundLoginPacket;
import net.minecraft.network.protocol.game.ClientboundRespawnPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * 连接私有的收发状态。出站只在写入成功后记账，登录配置阶段即可接收资源包回执。
 * 监听者可在玩家域绑定和解绑，网络线程不读取 Bukkit、世界存档或插件上下文。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.3.2
 * @version MC-1.8.0
 */
public final class FoliaRenderChannel extends ChannelDuplexHandler {
    private final LongOpenHashSet visible = new LongOpenHashSet();
    private final Map<UUID, Pack> packs = new HashMap<>();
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
            binding = null;
            throw failure;
        }
        return () -> {
            synchronized (this) {
                if (binding == next) {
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
            sent = () -> reset(level);
        } else if (message instanceof ClientboundRespawnPacket packet) {
            String level = packet.commonPlayerSpawnInfo().dimension().identifier().toString();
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
            context.write(message, promise);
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

    /** 客户端回执仍由服务端原有处理器消费，不改变登录流程。 */
    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
        try {
            if (message instanceof ServerboundResourcePackPacket packet && packet.action().isTerminal()) {
                response(packet.id(), packet.action() == ServerboundResourcePackPacket.Action.SUCCESSFULLY_LOADED);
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

    private void reportPack(Binding target) {
        var pack = packs.get(target.pack());
        target.observer().ready(pack != null && pack.loaded() && target.digest().equalsIgnoreCase(pack.hash()));
    }

    /** 断开时先撤销连接状态，再通知监听方取消任务。 */
    @Override
    public void channelInactive(ChannelHandlerContext context) throws Exception {
        Binding previous;
        synchronized (this) {
            closed = true;
            visible.clear();
            packs.clear();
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
