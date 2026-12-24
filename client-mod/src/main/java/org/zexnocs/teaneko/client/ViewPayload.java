package org.zexnocs.teaneko.client;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.zexnocs.teaneko.view.IViewPacket;

/**
 * 与服务端插件消息共用原始消息体。网络线程只保留有界字节，解码失败由客户端回退处理。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.4.0
 * @version MC-1.5.0
 */
record ViewPayload(byte[] data) implements CustomPacketPayload {
    static final Type<ViewPayload> TYPE = new Type<>(Identifier.parse(IViewPacket.CHANNEL));
    static final StreamCodec<RegistryFriendlyByteBuf, ViewPayload> CODEC =
            StreamCodec.of((buffer, payload) -> buffer.writeBytes(payload.data), buffer -> {
                int length = buffer.readableBytes();
                if (length > IViewPacket.MAX_BYTES) {
                    buffer.skipBytes(length);
                    return new ViewPayload(new byte[0]);
                }
                var bytes = new byte[length];
                buffer.readBytes(bytes);
                return new ViewPayload(bytes);
            });

    @Override
    public Type<ViewPayload> type() {
        return TYPE;
    }
}
