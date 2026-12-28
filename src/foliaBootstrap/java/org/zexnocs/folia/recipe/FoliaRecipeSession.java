package org.zexnocs.folia.recipe;

import io.netty.buffer.Unpooled;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.common.ClientboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.DiscardedPayload;
import net.minecraft.network.protocol.configuration.ClientboundSelectKnownPacks;
import net.minecraft.network.protocol.configuration.ServerboundFinishConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateRecipesPacket;
import net.minecraft.network.protocol.handshake.ClientIntentionPacket;
import net.minecraft.network.protocol.login.ClientboundLoginFinishedPacket;
import net.minecraft.resources.Identifier;
import org.jspecify.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * 每条网络连接独占一次 Fabric 配方协商。只在该连接的 Netty 事件循环读写，不访问玩家或配方管理器。
 * 配置上报只能确认配方接收能力，不能授予插件专属内容的查阅权。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public final class FoliaRecipeSession extends ChannelDuplexHandler {
    private static final Identifier REGISTER = Identifier.parse("minecraft:register");
    private static final Identifier UNREGISTER = Identifier.parse("minecraft:unregister");
    private static final Identifier COMMON_REGISTER = Identifier.parse("c:register");
    private static final Identifier SUPPORTED = Identifier.parse("fabric:recipe_sync/supported_serializers");
    private static final int MAX_OFFER = 32767;
    private static final int MAX_SERIALIZERS = 8192;
    private int handshake;
    private @Nullable UUID player;
    private @Nullable Object owner;
    private Set<Identifier> supported = Set.of();
    private int generation;
    private Phase phase = Phase.INITIAL;

    /**
     * 协商仅允许一轮上报。冲突或失效后须重新进入配置阶段。
     *
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.11.0
     * @version MC-1.11.0
     */
    private enum Phase {
        INITIAL, OFFERED, READY, DISABLED
    }

    /** 在已知包任务前声明 CONFIG 通道，在每次真实配方更新前按顺序追加一份完整正文。 */
    @Override
    public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) throws Exception {
        if (message instanceof ClientboundLoginFinishedPacket login) {
            player = login.gameProfile().id();
        } else if (message instanceof ClientboundStartConfigurationPacket) {
            reset(Phase.INITIAL);
        } else if (message instanceof ClientboundSelectKnownPacks) {
            owner = FoliaRecipeRuntime.token();
            if (phase == Phase.INITIAL && player != null && handshake > 0 && owner != null) {
                phase = Phase.OFFERED;
                byte[] channel = SUPPORTED.toString().getBytes(StandardCharsets.UTF_8);
                send(context, new ClientboundCustomPayloadPacket(new DiscardedPayload(REGISTER, channel)));
            } else {
                reset(Phase.DISABLED);
            }
        } else if (message instanceof ClientboundUpdateRecipesPacket update
                && phase == Phase.READY && owner != null && player != null) {
            try {
                var packet = FoliaRecipeRuntime.select(owner, player, context.channel(), handshake, supported, update);
                if (packet != null) {
                    send(context, packet);
                }
            } catch (RuntimeException | LinkageError failure) {
                reset(Phase.DISABLED);
                System.getLogger(FoliaRecipeSession.class.getName()).log(System.Logger.Level.WARNING,
                        "无法确定此连接的配方同步能力，保留原版更新。", failure);
            }
        }
        context.write(message, promise);
    }

    /** 额外包随原版包一同刷新。旧写入失败不得撤销后续配置代的能力。 */
    private void send(ChannelHandlerContext context, ClientboundCustomPayloadPacket packet) {
        int current = generation;
        try {
            context.write(packet).addListener(write -> {
                if (!write.isSuccess() && generation == current) {
                    reset(Phase.DISABLED);
                }
            });
        } catch (RuntimeException failure) {
            reset(Phase.DISABLED);
            System.getLogger(FoliaRecipeSession.class.getName()).log(System.Logger.Level.WARNING,
                    "无法追加原生配方通道数据，保留原版更新。", failure);
        }
    }

    /** 上游在选择已知包方法返回时才发上报，不能以原版已知包应答为截止点。 */
    @Override
    public void channelRead(ChannelHandlerContext context, Object message) throws Exception {
        if (message instanceof ClientIntentionPacket intention) {
            handshake = intention.protocolVersion();
        } else if (message instanceof ServerboundFinishConfigurationPacket) {
            if (phase == Phase.OFFERED && !supported.isEmpty()) {
                phase = Phase.READY;
            } else {
                reset(Phase.DISABLED);
            }
        } else if (phase != Phase.DISABLED && message instanceof ServerboundCustomPayloadPacket packet
                && packet.payload() instanceof DiscardedPayload payload) {
            if (SUPPORTED.equals(payload.id())) {
                if (phase == Phase.OFFERED && owner != null && supported.isEmpty()) {
                    supported = FoliaRecipeRuntime.recognized(owner, channels(payload.data(), false));
                    if (supported.isEmpty()) {
                        reset(Phase.DISABLED);
                    }
                } else {
                    reset(Phase.DISABLED);
                }
            } else if (COMMON_REGISTER.equals(payload.id())) {
                if (!channels(payload.data(), true).contains(FoliaRecipePayload.CHANNEL)) {
                    reset(Phase.DISABLED);
                }
            } else if (UNREGISTER.equals(payload.id()) && withdrawn(payload.data())) {
                reset(Phase.DISABLED);
            }
        }
        context.fireChannelRead(message);
    }

    /** 明确给出的 PLAY 接收清单优先于单独的配方能力证明。两种正文都使用有界的标识符集合。 */
    private static Set<Identifier> channels(byte[] data, boolean common) {
        if (data.length == 0 || data.length > MAX_OFFER) {
            return Set.of();
        }
        var input = new FriendlyByteBuf(Unpooled.wrappedBuffer(data));
        try {
            if (common && (input.readVarInt() != 1 || !"play".equals(input.readUtf(32)))) {
                return Set.of();
            }
            int count = input.readVarInt();
            if (count <= 0 || count > MAX_SERIALIZERS || count > input.readableBytes() / 2) {
                return Set.of();
            }
            var channels = new HashSet<Identifier>();
            for (int i = 0; i < count; i++) {
                if (!channels.add(input.readIdentifier())) {
                    return Set.of();
                }
            }
            return input.isReadable() ? Set.of() : Set.copyOf(channels);
        } catch (RuntimeException invalid) {
            // 远端格式错误只撤销本次能力，不吞并或改写原版收到的包。
            return Set.of();
        } finally {
            input.release();
        }
    }

    /** 原版注销以零字节分隔通道，其他模组撤销自己的订阅不影响此连接。 */
    private static boolean withdrawn(byte[] data) {
        if (data.length > MAX_OFFER) {
            return true;
        }
        String names = new String(data, StandardCharsets.UTF_8);
        for (String name : names.split("\0")) {
            if (name.equals(FoliaRecipePayload.CHANNEL.toString()) || name.equals(SUPPORTED.toString())) {
                return true;
            }
        }
        return false;
    }

    private void reset(Phase next) {
        generation++;
        phase = next;
        owner = null;
        supported = Set.of();
    }

    /** 同一账号的新连接必须重新声明能力。 */
    @Override
    public void channelInactive(ChannelHandlerContext context) throws Exception {
        reset(Phase.DISABLED);
        player = null;
        handshake = 0;
        context.fireChannelInactive();
    }
}
