package org.zexnocs.teaneko.client;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 用两个可区分的材质和局部明暗验证后台合并，不依赖显卡或运行中的世界。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.4.0
 * @version MC-1.8.0
 */
class MeshTileTest {
    @Test
    void localGroupsKeepChunkAndHeightEvenAtNegativeCoordinates() {
        var layer = new ViewState.Key(-1, 70, -2);
        assertEquals(new MeshTile(-16, 70, -32), MeshTile.of(layer, 0));
        assertEquals(new MeshTile(-8, 70, -32), MeshTile.of(layer, 8));
        assertEquals(new MeshTile(-16, 70, -24), MeshTile.of(layer, 128));
        var last = MeshTile.of(layer, 255);
        assertEquals(new MeshTile(-8, 70, -24), last);
        assertEquals(layer, last.row());
        assertNotEquals(last, MeshTile.of(new ViewState.Key(-1, 71, -2), 255));
        assertNotEquals(last, MeshTile.of(new ViewState.Key(0, 70, -2), 255));
    }

    @Test
    void tilesGroupByMaterialAndRetainLocalLightAndPrecision() {
        var data = ByteBuffer.allocate(4 * 20).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 4; i++) {
            data.putInt(88).putFloat(0.25f).putFloat(1.9375f).putFloat(0.125f).putInt(0x00100070);
        }
        var vertices = data.flip().asReadOnlyBuffer().order(ByteOrder.nativeOrder());
        var first = MeshLibrary.Template.of(2, vertices, 20, 4, 16);
        var second = MeshLibrary.Template.of(3, vertices, 20, 4, 16);
        var motion = new ViewState.Motion(1000, 250_000_000, .25f, 1, 0);
        var input = List.of(new MeshTile.Part(1, 3, 0x00900020, 0, List.of(first), null),
                new MeshTile.Part(4, 7, 0x000000e0, 1, List.of(first, second), motion));
        var tile = new MeshTile(-28_000_000, -61, 28_000_000);
        var result = tile.build(input);
        var steady = tile.build(List.of(input.getFirst(),
                new MeshTile.Part(4, 7, 0x000000e0, 1, List.of(first, second), null)));
        assertEquals(steady.bounds(), result.bounds());
        for (var surface : steady.surfaces()) {
            assertTrue(surface.moving().isEmpty());
            var active = result.surfaces().stream()
                    .filter(s -> s.material() == surface.material()).findFirst().orElseThrow();
            assertEquals(surface.indices(), active.indices());
            assertArrayEquals(surface.data(), active.data());
        }
        assertEquals(input, result.parts());
        assertEquals(2, result.surfaces().size());
        assertEquals(-59.0625, result.bounds().maxY);
        assertEquals(1.9375, first.bounds().minY);
        assertEquals(0.25, first.bounds().minX);
        assertEquals(0.125, first.bounds().maxZ);
        var combined = result.surfaces().stream().filter(s -> s.material() == 2).findFirst().orElseThrow();
        assertEquals(12, combined.indices());
        assertEquals(List.of(new MeshTile.Span(6, 6, 4.5f, 7.5f, motion)), combined.moving());
        var output = ByteBuffer.wrap(combined.data()).order(ByteOrder.nativeOrder());
        assertEquals(88, output.getInt(0));
        assertEquals(1.25f, output.getFloat(4));
        assertEquals(3.125f, output.getFloat(12));
        assertEquals(0x00900070, output.getInt(16));
        assertEquals(4.25f, output.getFloat(84));
        assertEquals(7.125f, output.getFloat(92));
        assertEquals(0x001000e0, output.getInt(96));
        assertEquals(0.25f, vertices.getFloat(4));
        assertEquals(0, vertices.position());
    }
}
