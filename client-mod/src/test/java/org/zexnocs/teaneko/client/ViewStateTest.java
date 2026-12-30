package org.zexnocs.teaneko.client;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewChange;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewPacketCodec;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 协议边界和单层核对。使用实际编解码，覆盖整层满载、换株与撤销订阅。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.4.0
 * @version MC-1.14.0
 */
class ViewStateTest {
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();
    private final ViewCell a = new ViewCell(first, 1, 0, -1, first, 0, 0);
    private final ViewCell b = new ViewCell(second, 2, 0, 1, first, 0, 0);
    private final ViewCell removeA = new ViewCell(first, 1, -1, -1, first, 0, 0);
    private final ViewState state = new ViewState(new ViewCatalog(ViewCatalog.FORMAT, List.of(
            new ViewCatalog.Model(new ViewCatalog.Key("test:a", -1, false, 0, 0), "test:a", 0, ViewCatalog.ITEM),
            new ViewCatalog.Model(new ViewCatalog.Key("test:b", 2, true, 1, 0), "test:b_2", 1, ViewCatalog.ITEM),
            decoration("test:center", ViewCatalog.Role.DECORATION),
            decoration("test:left", ViewCatalog.Role.EXTRA_A),
            decoration("test:right", ViewCatalog.Role.EXTRA_B),
            decoration("test:other", ViewCatalog.Role.EXTRA_A))));

    private static ViewCatalog.Model decoration(String name, ViewCatalog.Role role) {
        return new ViewCatalog.Model(new ViewCatalog.Key(name, -1, true, 0, 0), name, .9375f, ViewCatalog.ITEM, role);
    }

    @Test
    void onePlantReplacesAndClearsItsSidesWithoutDirtyingNeighbors() {
        var key = new ViewState.Key(-2, -60, 3);
        var plant = new ViewCell(first, 2, 0, 2, second, 0, 0, 3, 4);
        assertFalse(state.apply(new IViewPacket.Layer(20, 1, -2, -60, 3, 0, Map.of(254, a, 255, plant))));
        state.drain();
        var change = layer(2, 1, new IViewChange.Update(3, 0, 2, 0, 0, 5, -1));
        assertFalse(state.apply((IViewPacket.Layer) ViewPacketCodec.decode(ViewPacketCodec.encode(change), false)));
        assertEquals(new ViewCell(first, 3, 0, 2, second, 0, 0, 5, -1), state.row(key).cells().get(255));
        assertArrayEquals(new int[]{255}, state.drain().get(key).stream().toArray());
        var clear = layer(3, 2, new IViewChange.Update(4, 0, 2, 0, 0));
        assertFalse(state.apply((IViewPacket.Layer) ViewPacketCodec.decode(ViewPacketCodec.encode(clear), false)));
        assertEquals(Map.of(254, a, 255, new ViewCell(first, 4, 0, 2, second, 0, 0)), state.row(key).cells());
        assertFalse(state.apply(layer(4, 3, new IViewChange.Update(5, 0, -1, 0, 0))));
        assertEquals(new ViewCell(first, 5, 0, -1, first, 0, 0), state.row(key).cells().get(255));
    }

    @Test
    void invalidCombinationsNeverPublishAPartialLayerAndConflictingSidesNeedRepair() {
        var key = new ViewState.Key(-2, -60, 3);
        var plant = new ViewCell(first, 2, 0, 2, second, 0, 0, 3, 4);
        assertFalse(state.apply(layer(1, 0, plant)));
        var initial = state.row(key);
        state.drain();
        long sequence = 1;
        for (var invalid : List.of(
                new IViewChange.Update(3, 0, 3, 0, 0),
                new IViewChange.Update(3, 0, 1, 0, 0, 3, 4),
                new IViewChange.Update(3, 0, 2, 0, 0, 4, 3),
                new IViewChange.Update(3, 0, 2, 0, 0, -1, 65534),
                new IViewChange.Update(3, 0, 2, .1f, 3))) {
            var packet = new IViewPacket.Layer(20, ++sequence, -2, -60, 3, 1, Map.of(254, a, 255, invalid));
            assertThrows(IllegalArgumentException.class, () -> state.apply(packet));
        }
        assertTrue(state.apply(layer(++sequence, 1, new IViewChange.Update(2, 0, 2, 0, 0, 5, 4))));
        assertSame(initial, state.row(key));
        assertTrue(state.drain().isEmpty());
        state.forget(new IViewPacket.Forget(20, ++sequence, -2, 3));
        assertFalse(state.apply(layer(++sequence, 0, plant)));
        assertEquals(plant, state.row(key).cells().get(255));
    }

    @Test
    void maxLayerAndControlsRoundTripWithStrictDirection() {
        var full = new HashMap<Integer, ViewCell>();
        for (int i = 0; i < 256; i++) {
            full.put(i, new ViewCell(first, i + 1, 65534, 65534, second, 0.125f, 4));
        }
        for (var packet : List.<IViewPacket>of(new IViewPacket.Layer(20, 5, -2, -60, 3, 4, full),
                new IViewPacket.Begin(20, 3, second), new IViewPacket.Forget(20, 6, -2, 3),
                new IViewPacket.Signal(20, IViewPacket.Action.FENCE))) {
            var bytes = ViewPacketCodec.encode(packet);
            assertTrue(bytes.length <= IViewPacket.MAX_BYTES);
            assertEquals(packet, ViewPacketCodec.decode(bytes, false));
            assertThrows(IllegalArgumentException.class, () -> ViewPacketCodec.decode(bytes, true));
            assertThrows(IllegalArgumentException.class,
                    () -> ViewPacketCodec.decode(Arrays.copyOf(bytes, bytes.length - 1), false));
        }
        for (var request : List.<IViewPacket>of(new IViewPacket.Hello(7, "a".repeat(64)),
                new IViewPacket.Signal(20, IViewPacket.Action.READY), new IViewPacket.Repair(20, 7, -2))) {
            var bytes = ViewPacketCodec.encode(request);
            assertTrue(bytes.length <= IViewPacket.MAX_REQUEST);
            assertEquals(request, ViewPacketCodec.decode(bytes, true));
            assertThrows(IllegalArgumentException.class, () -> ViewPacketCodec.decode(bytes, false));
            bytes[0]++;
            assertThrows(IllegalArgumentException.class, () -> ViewPacketCodec.decode(bytes, true));
        }
    }

    @Test
    void reuseOnlyKnownIdentitiesAndDropTheOldTopOnHarvest() {
        var key = new ViewState.Key(-2, -60, 3);
        var top = new ViewCell(first, 2, 0, 1, second, 0, 0);
        assertFalse(state.apply(layer(1, 0, top)));
        var pulse = new IViewChange.Update(3, 0, 1, .3f, 3);
        var layer = layer(2, 1, pulse);
        var full = layer(2, 1, new ViewCell(first, 3, 0, 1, second, .3f, 3));
        assertEquals(32, ViewPacketCodec.encode(full).length - ViewPacketCodec.encode(layer).length);
        var decoded = assertInstanceOf(IViewPacket.Layer.class, ViewPacketCodec.decode(ViewPacketCodec.encode(layer), false));
        assertEquals(layer, decoded);
        assertFalse(state.apply(decoded));
        var row = state.row(key);
        assertNotNull(row);
        assertEquals(new ViewCell(first, 3, 0, 1, second, 0, 0), row.cells().get(255));
        assertEquals(1, row.motions().size());
        assertFalse(state.apply(layer(3, 2, new IViewChange.Update(4, 0, -1, 0, 0))));
        var harvested = state.row(key);
        assertNotNull(harvested);
        assertEquals(new ViewCell(first, 4, 0, -1, first, 0, 0), harvested.cells().get(255));
        assertTrue(harvested.motions().isEmpty());
        assertTrue(state.apply(layer(4, 3, new IViewChange.Update(5, 0, 1, 0, 0))));
        assertSame(harvested, state.row(key));
    }

    @Test
    void relativeChangeNeedsAnExactLayerAndCell() {
        var patch = new IViewChange.Update(2, 0, -1, 0, 0);
        assertThrows(IllegalArgumentException.class, () -> layer(1, 0, patch));
        assertThrows(IllegalArgumentException.class, () -> new IViewChange.Update(2, -1, -1, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new IViewChange.Update(2, 0, -1, .25f, 3));
        assertFalse(state.apply(layer(1, 0, a)));
        assertTrue(state.apply(new IViewPacket.Layer(20, 2, -2, -60, 3, 1, Map.of(7, patch))));
        state.forget(new IViewPacket.Forget(20, 3, -2, 3));
        assertTrue(state.apply(layer(4, 1, patch)));
        assertNull(state.row(new ViewState.Key(-2, -60, 3)));
    }

    @Test
    void replacedInstanceRejectsStaleRemovalAndOnlyRequestsOneRepair() {
        assertFalse(state.apply(layer(1, 0, a)));
        assertFalse(state.apply(layer(2, 1, b)));
        assertFalse(state.apply(layer(1, 0, a)));
        assertTrue(state.apply(layer(3, 2, removeA)));
        assertFalse(state.apply(layer(4, 3, removeA)));
        assertFalse(state.apply(new IViewPacket.Layer(20, 5, 0, -60, 3, 0, Map.of(255, a))));
        state.forget(new IViewPacket.Forget(20, 6, -2, 3));
        assertFalse(state.apply(new IViewPacket.Layer(20, 7, 0, -60, 3, 5, Map.of(255, removeA))));
        assertFalse(state.apply(layer(8, 0, b)));
        state.forget(new IViewPacket.Forget(20, 6, -2, 3));
        assertFalse(state.apply(layer(9, 8, new ViewCell(second, 2, -1, -1, second, 0, 0))));
        assertTrue(state.apply(layer(10, 9, b)));
    }

    @Test
    void unloadOrMissingBaseDoesNotCreateAnIncompleteLayer() {
        assertFalse(state.apply(layer(1, 0, a)));
        assertFalse(state.apply(new IViewPacket.Layer(20, 2, -2, -59, 3, 0, Map.of(255, b))));
        assertFalse(state.apply(layer(3, 1, b)));
        var changes = state.drain();
        assertEquals(2, changes.size());
        state.unload(-2, 3);
        assertEquals(changes, state.drain());
        assertTrue(state.apply(layer(4, 3, a)));
        state.forget(new IViewPacket.Forget(20, 5, -2, 3));
        assertThrows(IllegalArgumentException.class, () -> state.apply(layer(6, 0,
                new ViewCell(first, 1, 1, -1, first, 0, 0))));
        assertThrows(IllegalArgumentException.class, () -> layer(8, 0, removeA));
    }

    @Test
    void repeatedUpdatesAndReplacementOnlyReportTheAffectedCells() {
        var key = new ViewState.Key(-2, -60, 3);
        assertFalse(state.apply(new IViewPacket.Layer(20, 1, -2, -60, 3, 0, Map.of(0, a, 1, a, 17, a))));
        assertFalse(state.apply(new IViewPacket.Layer(20, 2, -2, -60, 3, 1, Map.of(1, b))));
        var firstBatch = state.drain();
        assertArrayEquals(new int[]{0, 1, 17}, firstBatch.get(key).stream().toArray());
        assertFalse(state.apply(layer(3, 0, b)));
        assertArrayEquals(new int[]{0, 1, 17, 255}, state.drain().get(key).stream().toArray());
        assertArrayEquals(new int[]{0, 1, 17}, firstBatch.get(key).stream().toArray());
        assertTrue(state.drain().isEmpty());
    }

    @Test
    void oneMotionBelongsToItsPartAndCannotRestoreAReplantedCell() {
        var key = new ViewState.Key(-2, -60, 3);
        assertFalse(state.apply(new IViewPacket.Layer(20, 1, -2, -60, 3, 0, Map.of(0, a, 255, a))));
        assertArrayEquals(new int[]{0, 255}, state.drain().get(key).stream().toArray());
        var swing = new ViewCell(second, 2, 0, 1, first, .22f, 4);
        assertFalse(state.apply(layer(2, 1, swing)));
        assertArrayEquals(new int[]{255}, state.drain().get(key).stream().toArray());
        var row = state.row(key);
        assertNotNull(row);
        assertEquals(a, row.cells().get(0));
        var motion = row.motions().get(255);
        assertEquals(1, row.motions().size());
        assertEquals(-.22f, motion.angle(motion.start() + 200_000_000));
        assertEquals(.22f, motion.angle(motion.start() + 400_000_000));
        assertEquals(0f, motion.angle(motion.end()));
        var newPlant = new ViewCell(second, 3, 0, 1, second, 0, 0);
        assertFalse(state.apply(layer(3, 2, newPlant)));
        assertFalse(state.apply(layer(2, 1, swing)));
        var restored = state.row(key);
        assertNotNull(restored);
        assertTrue(restored.motions().isEmpty());
        assertEquals(newPlant, restored.cells().get(255));
        assertEquals(1, state.drain().size());
        assertTrue(state.drain().isEmpty());
    }

    private IViewPacket.Layer layer(long seq, long base, IViewChange cell) {
        return new IViewPacket.Layer(20, seq, -2, -60, 3, base, Map.of(255, cell));
    }
}
