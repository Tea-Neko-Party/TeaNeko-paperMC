package org.zexnocs.teaneko.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.context.PacketContext;
import net.fabricmc.fabric.api.networking.v1.context.PacketContextProvider;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.client.multiplayer.ClientConfigurationPacketListenerImpl;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.zexnocs.teaneko.view.EarlyPack;

import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * 在配置阶段答复配套引导。Fabric 的连接上下文跨配置和游玩阶段共享，断开后不会带到新连接。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class EarlyPackClient {
    private static final Identifier ID = Identifier.parse(EarlyPack.CHANNEL);
    private static final PacketContext.Key<EarlyPack> STATUS = PacketContext.key(ID);
    private static final AtomicReference<ClientConfigurationPacketListenerImpl> CONFIGURING = new AtomicReference<>();

    private EarlyPackClient() {
    }

    /**
     * 配置回调在网络线程直接答复，保证答复先于后续原版注册表选择。进入世界时补报配置期间的变化。
     *
     * @param verified 仅读取最近一次已完成校验的资源指纹快照，未就绪时为空串
     */
    static void register(Supplier<String> verified) {
        PayloadTypeRegistry.clientboundConfiguration().register(Payload.TYPE, Payload.CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(Payload.TYPE, Payload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(Payload.TYPE, Payload.CODEC);
        ClientConfigurationConnectionEvents.INIT.register((listener, client) -> {
            if (listener instanceof PacketContextProvider provider) {
                provider.getPacketContext().set(STATUS, null);
            }
            CONFIGURING.set(listener);
        });
        ClientConfigurationConnectionEvents.DISCONNECT.register((listener, client) ->
                CONFIGURING.compareAndSet(listener, null));
        ClientConfigurationConnectionEvents.COMPLETE.register((listener, client) ->
                CONFIGURING.compareAndSet(listener, null));
        ClientConfigurationNetworking.registerGlobalReceiver(Payload.TYPE, (payload, context) -> {
            var request = EarlyPack.decode(payload.bytes()).orElse(null);
            var fingerprint = verified.get();
            if (request == null || request.revision() != -1 || fingerprint.isEmpty()
                    || context.packetListener() != CONFIGURING.get() || context.packetContext().get(STATUS) != null) {
                return;
            }
            var response = new EarlyPack(request.nonce(), 0, fingerprint);
            context.packetContext().set(STATUS, response);
            // 客户端线程可能在上次读取后、发布连接状态前开始重载。此时不应发送旧指纹。
            if (fingerprint.equals(verified.get())) {
                context.responseSender().sendPacket(new Payload(response.encode()));
            }
        });
        ClientPlayConnectionEvents.JOIN.register((listener, sender, client) -> refresh(verified.get()));
    }

    /**
     * 客户端线程在资源重载结算后只通报实际变化。未收到过询问的服务器不接收上报。
     *
     * @param fingerprint 已完成校验的指纹，失效或加载失败时为空串
     */
    static void refresh(String fingerprint) {
        // 配置期间尚无玩家，其他包也可能在此时引发资源重载。
        ClientCommonPacketListenerImpl listener = CONFIGURING.get();
        if (listener == null) {
            listener = Minecraft.getInstance().getConnection();
        }
        if (!(listener instanceof PacketContextProvider provider)) {
            return;
        }
        var context = provider.getPacketContext();
        var previous = context.get(STATUS);
        if (previous == null || previous.fingerprint().equals(fingerprint)) {
            return;
        }
        var status = new EarlyPack(previous.nonce(), previous.revision() + 1, fingerprint);
        context.set(STATUS, status);
        listener.send(new ServerboundCustomPayloadPacket(new Payload(status.encode())));
    }

    /**
     * 两个阶段都使用相同的定长消息体，不复制超过协议上限的数据。
     *
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Payload(byte[] bytes) implements CustomPacketPayload {
        private static final Type<Payload> TYPE = new Type<>(ID);
        private static final StreamCodec<FriendlyByteBuf, Payload> CODEC =
                StreamCodec.of((buffer, payload) -> buffer.writeBytes(payload.bytes), buffer -> {
                    int length = buffer.readableBytes();
                    if (length > EarlyPack.MAX_BYTES) {
                        buffer.skipBytes(length);
                        return new Payload(new byte[0]);
                    }
                    var bytes = new byte[length];
                    buffer.readBytes(bytes);
                    return new Payload(bytes);
                });

        /** {@inheritDoc} */
        @Override
        public Type<Payload> type() {
            return TYPE;
        }
    }
}
