package org.zexnocs.teaneko.view;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.PlaneSelection.Face;
import org.zexnocs.teaneko.view.PlaneSelection.Offset;

import java.util.List;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 同一支撑面上的候选顺序和材料预算必须在实放、粒子和本地虚影中一致。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
class PlaneSelectionTest {
    @Test
    void topFaceKeepsTheSamePrefixForSurvivalAndCreative() {
        Function<Offset, Offset> square = p -> Math.abs(p.dx()) <= 2 && Math.abs(p.dz()) <= 2 && p.dy() == 0
                ? p : null;
        var shortStack = PlaneSelection.collect(Face.UP, 24, 3, square);
        assertEquals(List.of(new Offset(0, 0, 0), new Offset(0, 0, -1), new Offset(1, 0, 0)), shortStack.cells());
        assertTrue(shortStack.shortOfMaterial());
        var limited = PlaneSelection.collect(Face.UP, 24, 24, square);
        assertFalse(limited.shortOfMaterial());
        assertEquals(24, limited.cells().size());
        assertFalse(limited.cells().contains(new Offset(-2, 0, 2)));
    }

    @Test
    void blockedSupportStopsTheLineAndExactStockIsNotShort() {
        var line = PlaneSelection.collect(Face.WEST, 64, 2,
                p -> p.dz() == 0 && p.dy() >= 0 && p.dy() != 2 ? p : null);
        assertEquals(List.of(new Offset(0, 0, 0), new Offset(0, 1, 0)), line.cells());
        assertFalse(line.shortOfMaterial());
    }
}
