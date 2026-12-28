package org.zexnocs.teaneko.client.jei;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import org.zexnocs.teaneko.view.IRecipePacket;

/**
 * 配方订阅单独占用一个通道。长度由外层限定，先校验上限再分配接收缓冲。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
record RecipePayload(byte[] data) implements CustomPacketPayload {
    static final Type<RecipePayload> TYPE = new Type<>(Identifier.parse(IRecipePacket.CHANNEL));
    static final StreamCodec<RegistryFriendlyByteBuf, RecipePayload> CODEC =
            StreamCodec.of((buffer, payload) -> buffer.writeBytes(payload.data), buffer -> {
                int length = buffer.readableBytes();
                if (length > IRecipePacket.MAX_BYTES) {
                    buffer.skipBytes(length);
                    return new RecipePayload(new byte[0]);
                }
                var bytes = new byte[length];
                buffer.readBytes(bytes);
                return new RecipePayload(bytes);
            });

    @Override
    public Type<RecipePayload> type() {
        return TYPE;
    }
}
