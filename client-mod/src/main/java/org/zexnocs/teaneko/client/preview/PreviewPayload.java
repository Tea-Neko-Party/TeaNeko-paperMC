package org.zexnocs.teaneko.client.preview;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.zexnocs.teaneko.view.BlockPreviewFrame;

/**
 * 仅在客户端接收的独立预览消息。接收时只保留有界副本，异常长度交由客户端撤销旧画面。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
record PreviewPayload(byte[] data) implements CustomPacketPayload {
    static final Type<PreviewPayload> TYPE = new Type<>(Identifier.parse(BlockPreviewFrame.CHANNEL));
    static final StreamCodec<RegistryFriendlyByteBuf, PreviewPayload> CODEC =
            StreamCodec.of((buffer, payload) -> buffer.writeBytes(payload.data), buffer -> {
                int length = buffer.readableBytes();
                if (length > BlockPreviewFrame.MAX_BYTES) {
                    buffer.skipBytes(length);
                    return new PreviewPayload(new byte[0]);
                }
                var bytes = new byte[length];
                buffer.readBytes(bytes);
                return new PreviewPayload(bytes);
            });

    @Override
    public Type<PreviewPayload> type() {
        return TYPE;
    }
}
