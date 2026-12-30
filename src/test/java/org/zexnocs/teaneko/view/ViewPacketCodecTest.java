package org.zexnocs.teaneko.view;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.IViewChange.Update;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewPacket.Layer;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 核对配置期资源候选、目录角色与双端共用的单格外观线序。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class ViewPacketCodecTest {
    @Test
    void matchingFingerprintCannotAdmitAnOldDisplayProtocolOrCatalog() {
        var candidate = new EarlyPack(UUID.randomUUID(), 0, "ab".repeat(32));
        var bytes = candidate.encode();
        assertEquals(candidate, EarlyPack.decode(bytes).orElseThrow());
        bytes[1] = 2;
        assertTrue(EarlyPack.decode(bytes).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new ViewCatalog(1, List.of()));
        var base = new ViewCatalog.Key("test:base", -1, false, 0, 0);
        assertThrows(IllegalArgumentException.class, () ->
                new ViewCatalog.Model(base, "test:side", 0, ViewCatalog.ITEM, ViewCatalog.Role.EXTRA_A));
    }

    @Test
    void largestLayerCarriesBothIdentitiesAndKeepsBothSidesWhenMadeSteady() {
        var field = UUID.randomUUID();
        var plant = UUID.randomUUID();
        var moving = new ViewCell(field, 5, 1, 2, plant, 0.5f, 4, 0, 65_534);
        var cells = new HashMap<Integer, ViewCell>();
        for (int i = 0; i < 256; i++) {
            cells.put(i, moving);
        }
        var layer = new Layer(1, 2, -1, 64, 0, 1, cells);
        var bytes = ViewPacketCodec.encode(layer);
        assertEquals(40 + 58 * 256, bytes.length);
        assertEquals(layer, ViewPacketCodec.decode(bytes, false));
        assertEquals(new ViewCell(field, 5, 1, 2, plant, 0, 0, 0, 65_534), moving.steady());
    }

    @Test
    void sidePairPrecedesAnimationAndCannotBeTruncatedOrDetached() {
        var patch = new Layer(1, 2, 0, 64, 0, 1, Map.of(15, new Update(9, 1, 2, 0.5f, 4, -1, 65_534)));
        var bytes = ViewPacketCodec.encode(patch);
        // 层头后依次为格号、标志、修订、底、中、空侧件、最大侧件、摆幅与时长。
        assertEquals("0f070000000000000009000200030000ffff3f00000000000004",
                HexFormat.of().formatHex(bytes, 40, bytes.length));
        assertEquals(patch, ViewPacketCodec.decode(bytes, false));
        var partial = Arrays.copyOf(bytes, 57);
        partial[41] = 0x05;
        assertThrows(IllegalArgumentException.class, () -> ViewPacketCodec.decode(partial, false));
        bytes[41] |= 0x08;
        assertThrows(IllegalArgumentException.class, () -> ViewPacketCodec.decode(bytes, false));
        assertThrows(IllegalArgumentException.class, () -> new Update(1, 0, -1, 0, 0, 1, -1));
        assertThrows(IllegalArgumentException.class, () -> new Update(1, 0, 1, 0, 0, -2, 3));
        assertThrows(IllegalArgumentException.class, () -> new Update(1, 0, 1, 0, 0, -1, 65_535));
    }
}
