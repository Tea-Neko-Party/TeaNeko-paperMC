package org.zexnocs.teaneko.client;

import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.client.OutlineShape.Edge;
import org.zexnocs.teaneko.client.OutlineShape.Face;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 核对原版实际消费的线段和逐面视线，防止总范围相符而孔洞、薄片或倾斜支架失真。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class OutlineShapeTest {
    private final BlockPos origin = new BlockPos(-3, -7, 12);

    @Test
    void oneSidedPanelKeepsBothFractionalEdgesAndZeroThickness() {
        var face = new Face(new Vec3(.103, .712, .979), new Vec3(.891, .712, .979),
                new Vec3(.891, .304, .979), new Vec3(.103, .304, .979));
        var panel = project(new OutlineCutout(face, 3, 5, 13, 11, filled(60)));
        assertEquals(new AABB(.103, .304, .979, .891, .712, .979), panel.bounds());
        assertEquals(4, lines(panel).size());
        var front = new Vec3(.5, .45, 1.5);
        var back = new Vec3(.5, .45, .2);
        var hit = panel.clip(front, back, BlockPos.ZERO);
        assertNotNull(hit);
        assertEquals(.979, hit.getLocation().z, 1e-9);
        assertNotNull(panel.clip(back, front, BlockPos.ZERO));
        assertNull(panel.clip(front.add(.4, 0, 0), back.add(.4, 0, 0), BlockPos.ZERO));
    }

    @Test
    void slopedRailKeepsTrueLinesWhenRaisedAboveNegativeWorldPosition() {
        var rail = new Face(new Vec3(.08, -.0625, .2), new Vec3(.13, .1875, .2),
                new Vec3(.13, .1875, .8), new Vec3(.08, -.0625, .8));
        var shape = project(new OutlineCutout(rail, 0, 0, 1, 1, filled(1)));
        var raised = shape.move(0, 1, 0);
        assertEquals(shape.bounds().move(0, 1, 0), raised.bounds());
        assertTrue(lines(raised).contains(new Edge(rail.a().add(0, 1, 0), rail.b().add(0, 1, 0))));
        var from = Vec3.atLowerCornerOf(origin).add(0, 1.0625, .5);
        var hit = raised.clip(from, from.add(.5, 0, 0), origin);
        assertNotNull(hit);
        assertEquals(origin.getX() + .105, hit.getLocation().x, 1e-9);
        assertNull(raised.clip(from, from.add(.09, 0, 0), origin));
    }

    @Test
    void transparentHolesHaveNoHitAndNoInternalGridLines() {
        var face = new Face(new Vec3(0, 1, 0), new Vec3(1, 1, 1),
                new Vec3(1, 0, 1), new Vec3(0, 0, 0));
        var pixels = filled(16);
        pixels.clear(5, 7);
        pixels.clear(9, 11);
        var leaf = new OutlineCutout(face, 0, 0, 4, 4, pixels);
        var doubled = project(leaf, leaf);
        var edges = lines(doubled);
        assertEquals(8, edges.size());
        assertTrue(edges.contains(new Edge(new Vec3(.75, .75, .75), new Vec3(.25, .75, .25))));
        assertNull(doubled.clip(new Vec3(.5, .4, -1), new Vec3(.5, .4, 2), BlockPos.ZERO));
        var hit = doubled.clip(new Vec3(.2, .4, -1), new Vec3(.2, .4, 2), BlockPos.ZERO);
        assertNotNull(hit);
        assertEquals(.2, hit.getLocation().z, 1e-9);
        assertNull(doubled.clip(new Vec3(.3, 2, .1), new Vec3(.3, -1, .1), BlockPos.ZERO));
    }

    @Test
    void croppedUvKeepsPartialPixelsAndNearestOfTwoRowsFromEitherSide() {
        var pixels = filled(6);
        pixels.clear(1);
        pixels.clear(4);
        var near = new Face(new Vec3(1, 1, .125), new Vec3(0, 1, .125),
                new Vec3(0, 0, .125), new Vec3(1, 0, .125));
        var far = new Face(new Vec3(1, 1, .875), new Vec3(0, 1, .875),
                new Vec3(0, 0, .875), new Vec3(1, 0, .875));
        var shape = project(new OutlineCutout(far, 4.5, 8, 6.5, 10, pixels),
                new OutlineCutout(near, 4.5, 8, 6.5, 10, pixels));
        assertEquals(16, lines(shape).size());
        var from = new Vec3(.2, .6, -1);
        var to = new Vec3(.2, .6, 2);
        var forward = shape.clip(from, to, BlockPos.ZERO);
        var reverse = shape.clip(to, from, BlockPos.ZERO);
        assertNotNull(forward);
        assertNotNull(reverse);
        assertEquals(.125, forward.getLocation().z, 1e-9);
        assertEquals(.875, reverse.getLocation().z, 1e-9);
        assertNull(shape.clip(from.add(.06, 0, 0), to.add(.06, 0, 0), BlockPos.ZERO));
        assertNull(shape.clip(new Vec3(.2, 2, .45), new Vec3(.2, -1, .45), BlockPos.ZERO));
    }

    @Test
    void mergesPartialOverlapAndFloatingPointNoiseButLeavesGapsAndCrossings() {
        var face = new Face(new Vec3(0, 0, 0), new Vec3(1, 0, 0),
                new Vec3(1, 1, 0), new Vec3(0, 1, 0));
        var edges = List.of(
                new Edge(face.a(), new Vec3(.35, 0, 0)),
                new Edge(new Vec3(.25, 0, 0), new Vec3(.5, 0, 0)),
                new Edge(new Vec3(.12, 0, 1e-8), new Vec3(.03, 0, 1e-8)),
                new Edge(new Vec3(.5001, 0, 0), face.b()),
                new Edge(new Vec3(.2, -.3, 0), new Vec3(.2, .3, 0)),
                new Edge(new Vec3(.5, 1e-5, 0), new Vec3(0, 1e-5, 0)));
        var lines = lines(new OutlineShape(List.of(face), edges));
        assertEquals(4, lines.size());
        assertTrue(lines.contains(new Edge(face.a(), new Vec3(.5, 0, 0))));
        assertTrue(lines.containsAll(edges.subList(3, 6)));
    }

    private static BitSet filled(int count) {
        var mask = new BitSet(count);
        mask.set(0, count);
        return mask;
    }

    private static VoxelShape project(OutlineCutout... cutouts) {
        var faces = new ArrayList<Face>();
        var edges = new LinkedHashSet<Edge>();
        for (var cutout : cutouts) {
            cutout.project(faces, edges);
        }
        return new OutlineShape(List.copyOf(faces), List.copyOf(edges));
    }

    private static List<Edge> lines(VoxelShape shape) {
        var result = new ArrayList<Edge>();
        shape.forAllEdges((x, y, z, u, v, w) -> result.add(new Edge(new Vec3(x, y, z), new Vec3(u, v, w))));
        return result;
    }
}
