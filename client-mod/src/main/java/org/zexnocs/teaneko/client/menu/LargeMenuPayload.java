package org.zexnocs.teaneko.client.menu;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.zexnocs.teaneko.view.ILargeMenuPacket;

/**
 * 巨型箱子的独立双向消息。解码前先限制长度，超限时由当前窗口退回普通分页。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
record LargeMenuPayload(byte[] data) implements CustomPacketPayload {
    static final Type<LargeMenuPayload> TYPE = new Type<>(Identifier.parse(ILargeMenuPacket.CHANNEL));
    static final StreamCodec<RegistryFriendlyByteBuf, LargeMenuPayload> CODEC =
            StreamCodec.of((buffer, payload) -> buffer.writeBytes(payload.data), buffer -> {
                int length = buffer.readableBytes();
                if (length > ILargeMenuPacket.MAX_BYTES) {
                    buffer.skipBytes(length);
                    return new LargeMenuPayload(new byte[0]);
                }
                var bytes = new byte[length];
                buffer.readBytes(bytes);
                return new LargeMenuPayload(bytes);
            });

    @Override
    public Type<LargeMenuPayload> type() {
        return TYPE;
    }
}
