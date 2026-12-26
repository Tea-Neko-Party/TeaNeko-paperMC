package org.zexnocs.teaneko.view;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Cell;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Position;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Scene;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用同一条消息核对顺序、坐标、真实拟放属性和传输边界。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class BlockPreviewFrameTest {
    private static final Position ANCHOR = new Position(-16, -62, 31);

    private static Scene scene(List<Cell> cells) {
        return new Scene("minecraft:overworld", ANCHOR, "EAST", "test:building", 8, 2,
                "minecraft:oak_log", 64, cells);
    }

    @Test
    void preservesOrderAndPerPositionStateAcrossChunkBorders() {
        var cells = new ArrayList<Cell>();
        for (int i = 0; i < 128; i++) {
            cells.add(new Cell(new Position(-15, -62, 31 - i), "minecraft:oak_log[axis=" + (i % 2 == 0 ? "x]" : "z]")));
        }
        var original = new BlockPreviewFrame(7, Optional.of(scene(cells)));
        cells.clear();
        var data = original.encode();
        assertTrue(data.length < 128 * "minecraft:oak_log[axis=x]".length());
        var view = BlockPreviewFrame.decode(data);
        assertEquals(original, view);
        assertEquals(128, view.scene().orElseThrow().targets().size());
        assertThrows(UnsupportedOperationException.class, () -> view.scene().orElseThrow().targets().clear());
        var clear = new BlockPreviewFrame(8, Optional.empty());
        assertEquals(clear, BlockPreviewFrame.decode(clear.encode()));
    }

    @Test
    void rejectsTruncationTrailingDataBadStateReferencesAndUnknownFaces() {
        var frame = new BlockPreviewFrame(1, Optional.of(scene(List.of(new Cell(ANCHOR, "minecraft:oak_log")))));
        byte[] data = frame.encode();
        assertThrows(IllegalArgumentException.class, () -> BlockPreviewFrame.decode(Arrays.copyOf(data, data.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> BlockPreviewFrame.decode(Arrays.copyOf(data, data.length + 1)));
        assertThrows(IllegalArgumentException.class, () ->
                BlockPreviewFrame.decode(new byte[BlockPreviewFrame.MAX_BYTES + 1]));
        data[data.length - "minecraft:oak_log".length() - 3] = 1;
        assertThrows(IllegalArgumentException.class, () -> BlockPreviewFrame.decode(data));
        var valid = frame.scene().orElseThrow();
        assertThrows(IllegalArgumentException.class, () -> new Scene(valid.world(), ANCHOR, "SELF",
                valid.tool(), valid.slot(), valid.count(), valid.item(), valid.amount(), valid.targets()));
    }

    @Test
    void rejectsDuplicatePositionsUnsafeDataAndOversizedPlans() {
        var log = new Cell(ANCHOR, "minecraft:oak_log[axis=z]");
        assertThrows(IllegalArgumentException.class, () -> scene(List.of(log, log)));
        assertThrows(IllegalArgumentException.class, () -> scene(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Cell(ANCHOR, "minecraft:stone{test:1}"));
        assertThrows(IllegalArgumentException.class, () -> new Cell(ANCHOR, "minecraft:oak_log[axis=x]more"));
        assertThrows(IllegalArgumentException.class, () -> new BlockPreviewFrame(0, Optional.empty()));
        var positions = new ArrayList<Cell>();
        for (int i = 0; i <= 128; i++) {
            positions.add(new Cell(new Position(i, 0, 0), "minecraft:stone"));
        }
        assertThrows(IllegalArgumentException.class, () -> scene(positions));
    }
}
