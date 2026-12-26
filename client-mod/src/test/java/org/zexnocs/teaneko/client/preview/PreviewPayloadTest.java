package org.zexnocs.teaneko.client.preview;

import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.commands.arguments.blocks.BlockStateParser;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.server.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.BlockPreviewFrame;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Cell;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Position;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Scene;

import java.util.ArrayList;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用两版原版注册表与真实网络缓冲验证预览消息。整批双格方块须保留顺序，超长包不能污染下一条消息。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class PreviewPayloadTest {
    @BeforeAll
    static void registries() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void keepsBothHalvesForSixtyFourDoorsAcrossChunkBoundaries() throws Exception {
        var cells = new ArrayList<Cell>();
        for (int i = 0; i < 64; i++) {
            var facing = i % 2 == 0 ? "west" : "east";
            for (int half = 0; half < 2; half++) {
                String side = half == 0 ? "lower" : "upper";
                var state = BlockStateParser.parseForBlock(BuiltInRegistries.BLOCK,
                        "minecraft:oak_door[half=" + side + ",facing=" + facing + "]", false).blockState();
                cells.add(new Cell(new Position(-16, -59 + half, 15 - i), BlockStateParser.serialize(state)));
            }
        }
        var scene = new Scene("minecraft:overworld", new Position(-17, -59, 15), "EAST", "test:builder",
                2, 1, "minecraft:oak_door", 64, cells);
        var frame = new BlockPreviewFrame(4, Optional.of(scene));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.wrappedBuffer(frame.encode()), RegistryAccess.EMPTY);
        PreviewPayload payload;
        try {
            payload = PreviewPayload.CODEC.decode(buffer);
            assertFalse(buffer.isReadable());
        } finally {
            buffer.release();
        }
        assertEquals(frame, BlockPreviewFrame.decode(payload.data()));
    }

    @Test
    void consumesOversizedPayloadWithoutRetainingOrAcceptingIt() {
        var input = Unpooled.buffer().writeZero(BlockPreviewFrame.MAX_BYTES + 1);
        var buffer = new RegistryFriendlyByteBuf(input, RegistryAccess.EMPTY);
        try {
            var payload = PreviewPayload.CODEC.decode(buffer);
            assertFalse(buffer.isReadable());
            assertEquals(0, payload.data().length);
            assertThrows(IllegalArgumentException.class, () -> BlockPreviewFrame.decode(payload.data()));
        } finally {
            buffer.release();
        }
    }
}
