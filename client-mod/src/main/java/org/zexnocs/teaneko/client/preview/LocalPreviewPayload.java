package org.zexnocs.teaneko.client.preview;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;

/**
 * 双向规则通道，限制网络线程持有的副本长度。超限时交给客户端撤销本地绘制。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
record LocalPreviewPayload(byte[] data) implements CustomPacketPayload {
    static final Type<LocalPreviewPayload> TYPE = new Type<>(Identifier.parse(ILocalPreviewPacket.CHANNEL));
    static final StreamCodec<RegistryFriendlyByteBuf, LocalPreviewPayload> CODEC =
            StreamCodec.of((buffer, payload) -> buffer.writeBytes(payload.data), buffer -> {
                int length = buffer.readableBytes();
                if (length > ILocalPreviewPacket.MAX_BYTES) {
                    buffer.skipBytes(length);
                    return new LocalPreviewPayload(new byte[0]);
                }
                var bytes = new byte[length];
                buffer.readBytes(bytes);
                return new LocalPreviewPayload(bytes);
            });

    @Override
    public Type<LocalPreviewPayload> type() {
        return TYPE;
    }
}
