package org.zexnocs.teaneko.client;

import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.client.OutlineShape.Edge;
import org.zexnocs.teaneko.client.OutlineShape.Face;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证机器合框、盆内植株与田间各层的遮挡，以及原版命中范围。无需创建客户端或加载世界。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
class SelectionOutlineTest {
    private final UUID instance = UUID.randomUUID();
    private final ViewState state = new ViewState(new ViewCatalog(ViewCatalog.FORMAT, List.of(
            model("teaneko:crops/breeding_field", false, 0),
            model("teaneko:crops/seedling", true, .9375f),
            model("teaneko:crops/rack_single", false, -.0625f),
            model("teaneko:machines/planter/block", false, 0),
            model("teaneko:machines/planter/plants/seedling", true, .5625f),
            model("teaneko:crops/rack_single/joined_18", false, -.0625f),
            model("test:indicator", true, 0),
            new ViewCatalog.Model(new ViewCatalog.Key("teaneko:machines/planter/plants/seedling", 1, true, 0, 0),
                    "test:grown", .5625f, ViewCatalog.ITEM),
            model("test:display", false, 0)
    )));
    private final VoxelShape ground = Shapes.box(0, .9375, 0, 1, 1, 1);
    private final VoxelShape plant = Shapes.box(.25, .9375, .25, .75, 1.25, .75);
    private final VoxelShape frame = Shapes.box(.125, -.0625, .125, .375, .5, .875);
    private final SelectionOutline outline = new SelectionOutline(state, List.of(ground, plant, frame)::get);
    private final BlockPos pos = new BlockPos(-1, -60, -17);
    private final BlockOutlineRenderState vanilla = new BlockOutlineRenderState(pos, true, true,
            Shapes.box(0, 0, 0, 1, .9375, 1), ground, frame, plant);
    private final Vec3 eye = new Vec3(-.5, -57, -16.5);
    private final Vec3 hit = new Vec3(-.5, -59.0625, -16.5);

    @Test
    void sideOfThinOverlayKeepsVanillaAndEmptyGeometryDoesNotTakeOver() {
        load(1, -60, 0, -1);
        var from = new Vec3(-2, -59.5, -16.5);
        var to = new Vec3(-1, -59.5, -16.5);
        assertSame(vanilla, outline.select(vanilla, from, to, _ -> false));
        assertBox(ground.bounds(), outline.select(vanilla, eye, hit, _ -> false).shape());
        var empty = new SelectionOutline(state, _ -> Shapes.empty());
        assertSame(vanilla, empty.select(vanilla, eye, hit, _ -> false));
    }

    @Test
    void planterRimStillOccludesThePlantButTheBoxAcrossTheOpeningDoesNot() {
        load(1, -60, 3, 4);
        var machine = surfaces(plane(.05, .95, .05), plane(.05, .375, .78), plane(.625, .95, .78));
        var crop = Shapes.box(.25, .5625, .25, .75, .7, .75);
        var grown = Shapes.box(.25, .5625, .25, .75, 1.25, .75);
        var selection = new SelectionOutline(state, Map.of(3, machine, 4, crop, 7, grown)::get);
        var carrier = new BlockOutlineRenderState(pos, false, false, Shapes.block());
        var top = new Vec3(-.5, -59, -16.5);
        assertBox(crop.bounds(), selection.select(carrier, eye, top, _ -> false).shape());
        assertBox(machine.bounds(), selection.select(carrier, eye.add(.2, 0, 0), top.add(.2, 0, 0), _ -> false).shape());
        var below = new Vec3(-.5, -62, -16.5);
        assertBox(machine.bounds(), selection.select(carrier, below, top.add(0, -1, 0), _ -> false).shape());
        load(2, -60, 3, 7);
        assertBox(grown.bounds(), selection.select(carrier, eye, top, _ -> false).shape());
        load(3, -60, 3, -1);
        assertBox(machine.bounds(), selection.select(carrier, eye, top, _ -> false).shape());
    }

    @Test
    void sightlineStopsAtFarEdgeOfCarrier() {
        load(1, -60, 3, 4);
        var post = Shapes.box(.1, .1, .1, .2, .9, .2);
        var other = Shapes.box(1.01, .1, .1, 1.25, .9, .9);
        var selection = new SelectionOutline(state, index -> index == 3 ? post : other);
        var carrier = new BlockOutlineRenderState(pos, false, false, Shapes.block());
        var from = new Vec3(-2, -59.5, -16.5);
        var to = new Vec3(-1, -59.5, -16.5);
        assertBox(post.bounds(), selection.select(carrier, from, to, _ -> true).shape());
        assertBox(post.bounds(), selection.select(carrier, to, to, _ -> true).shape());
    }

    @Test
    void followsOriginalCellAndReleasesHarvestedAndUnloadedParts() {
        load(1, -60, 0, 1);
        var result = outline.select(vanilla, eye, hit, _ -> true);
        assertBox(plant.bounds(), result.shape());
        assertSame(vanilla.pos(), result.pos());
        assertTrue(result.highContrast());
        assertTrue(result.isTranslucent());
        assertSame(ground, result.collisionShape());
        assertSame(frame, result.occlusionShape());
        assertSame(plant, result.interactionShape());
        assertEquals(1, state.drain().size());
        var other = new BlockOutlineRenderState(pos.east(), false, false, Shapes.block());
        assertSame(other, outline.select(other, eye, hit, _ -> true));
        var side = outline.select(vanilla, eye.add(.4, 0, 0), hit.add(.4, 0, 0), _ -> true);
        assertBox(ground.bounds(), side.shape());
        load(2, -60, 0, -1);
        assertEquals(side.shape().bounds(), outline.select(vanilla, eye, hit, _ -> true).shape().bounds());
        state.unload(-1, -2);
        assertSame(vanilla, outline.select(vanilla, eye, hit, _ -> true));
    }

    @Test
    void transparentMountCompetesOnlyAlongSightlineAndNeverSelectsSolidStack() {
        load(1, -60, 0, 1);
        load(2, -59, 2, -1);
        var start = eye.add(-.2, 0, 0);
        var end = hit.add(-.2, 0, 0);
        assertBox(plant.bounds(), outline.select(vanilla, eye, hit, _ -> true).shape());
        assertBox(plant.bounds(), outline.select(vanilla, start, end, _ -> false).shape());
        var rack = outline.select(vanilla, start, end, pos.above()::equals);
        assertBox(frame.bounds().move(0, 1, 0), rack.shape());
        var direct = new BlockOutlineRenderState(pos.above(), false, false, Shapes.empty());
        assertBox(frame.bounds(), outline.select(direct, start, end, _ -> true).shape());
    }

    @Test
    void aGapInsideThePlantBoxShowsSoilAndDoesNotChangeTheVanillaHit() {
        load(1, -60, 0, 1);
        var leaves = surfaces(plane(.2, .375, 1.125), plane(.625, .8, 1.5));
        var selection = new SelectionOutline(state, i -> i == 0 ? ground : leaves);
        var from = eye.add(-.2, 0, 0);
        var block = vanilla.shape().clip(from, from.add(0, -3, 0), pos);
        assertNotNull(block);
        assertEquals(Direction.UP, block.getDirection());
        var result = selection.select(vanilla, from, block.getLocation(), _ -> false);
        assertBox(leaves.bounds(), result.shape());
        assertEquals(pos, block.getBlockPos());
        assertEquals(Direction.UP, block.getDirection());
        assertEquals(hit.add(-.2, 0, 0), block.getLocation());
        assertNotNull(result.shape().clip(eye, hit, pos));
        assertNull(leaves.clip(eye, hit, pos));
        assertBox(ground.bounds(), selection.select(vanilla, eye, hit, _ -> false).shape());
    }

    @Test
    void adjoiningRailCannotStealTheOutlineOrHideAnInCellSurfaceBehindIt() {
        load(1, -60, 0, -1);
        load(2, -59, 5, -1);
        // 视线从西侧斜向本格，先穿过邻田的装饰，再经过本田横杆，最后到达田面。
        var start = Vec3.atLowerCornerOf(pos).add(-.5, 1.9375, .5);
        var outside = plane(-.25, .0625, .625);
        var rail = surfaces(outside, plane(.125, .375, .1875));
        var visible = new SelectionOutline(state, i -> i == 0 ? ground : rail);
        var result = visible.select(vanilla, start, hit, pos.above()::equals);
        assertBox(new AABB(0, 1.1875, .25, .375, 1.625, .75), result.shape());
        var behind = surfaces(outside, plane(.75, .875, .1875));
        var missed = new SelectionOutline(state, i -> i == 0 ? ground : behind);
        assertBox(ground.bounds(), missed.select(vanilla, start, hit, _ -> true).shape());
    }

    @Test
    void noVisualHitKeepsVisibleDirtAndNeverExtendsTheRayIntoTheBlock() {
        load(1, -60, 0, 1);
        var below = Shapes.box(.05, .8, .05, .95, .9, .95);
        var selection = new SelectionOutline(state, index -> index == 0 ? below : Shapes.empty());
        assertSame(vanilla, selection.select(vanilla, eye, hit, _ -> true));
        var coplanar = Shapes.box(.1, .9375, .1, .9, 1, .9);
        var equal = new SelectionOutline(state, index -> index == 0 ? ground : coplanar);
        assertBox(ground.bounds(), equal.select(vanilla, eye, hit, _ -> true).shape());
    }

    @Test
    void unrelatedUpperAndNonMachineIndicatorKeepTheirOwnAccurateOutline() {
        load(1, -60, 0, -1);
        load(2, -59, 3, -1);
        var selection = new SelectionOutline(state, i -> i == 0 ? ground : plant);
        assertBox(ground.bounds(), selection.select(vanilla, eye, hit, _ -> fail("不应查询无关载体")).shape());
        load(3, -60, 8, 6);
        var indicator = surfaces(plane(.2, .3, .95), plane(.45, .55, .9));
        var body = Shapes.box(.05, .05, .05, .95, .5, .95);
        var display = new SelectionOutline(state, i -> i == 8 ? body : indicator);
        var carrier = new BlockOutlineRenderState(pos, false, false, Shapes.block());
        assertSame(indicator, display.select(carrier, eye, hit.add(0, .0625, 0), _ -> true).shape());
    }

    @Test
    void machineUsesOneOffsetBoxForItsCurrentPartsRegardlessOfTheAimedSurface() {
        var body = surfaces(plane(.15, .9, 0), plane(.2, .85, .6), plane(.3, .7, .4));
        var indicator = surfaces(plane(.4, .55, .95), plane(.8, .98, .8));
        var machine = new SelectionOutline(state, i -> i == 3 ? body : indicator);
        load(1, -60, 3, 6);
        var expected = new AABB(.15, 0, .25, .98, .95, .75);
        var result = machine.select(vanilla, eye, hit, _ -> false);
        assertBox(expected, result.shape());
        assertSame(vanilla.interactionShape(), result.interactionShape());
        assertSame(vanilla.collisionShape(), result.collisionShape());
        assertBox(expected, machine.select(vanilla, eye.add(-.25, 0, 0), hit.add(-.25, 0, 0), _ -> false).shape());
        load(2, -60, 3, -1);
        assertBox(body.bounds(), machine.select(vanilla, eye, hit, _ -> false).shape());
    }

    @Test
    void aNeighborAcrossTheChunkEdgeAndAnExpiredSubscriptionCannotOwnThisHit() {
        var adjacent = new ViewCell(instance, 1, 0, 1, instance, 0, 0);
        assertFalse(state.apply(new IViewPacket.Layer(1, 1, 0, -60, -2, 0, Map.of(240, adjacent))));
        var start = eye.add(1.5, 0, 0);
        assertSame(vanilla, outline.select(vanilla, start, hit, _ -> true));
        load(2, -60, 0, -1);
        assertBox(ground.bounds(), outline.select(vanilla, start, hit, _ -> true).shape());
        state.forget(new IViewPacket.Forget(1, 3, -1, -2));
        assertSame(vanilla, outline.select(vanilla, start, hit, _ -> true));
    }

    private static Face plane(double x0, double x1, double y) {
        return new Face(new Vec3(x0, y, .25), new Vec3(x1, y, .25),
                new Vec3(x1, y, .75), new Vec3(x0, y, .75));
    }

    private static VoxelShape surfaces(Face... faces) {
        var edges = new ArrayList<Edge>();
        for (var face : faces) {
            edges.add(new Edge(face.a(), face.b()));
            edges.add(new Edge(face.b(), face.c()));
            edges.add(new Edge(face.c(), face.d()));
            edges.add(new Edge(face.d(), face.a()));
        }
        return new OutlineShape(List.of(faces), edges);
    }

    private static void assertBox(AABB expected, VoxelShape shape) {
        assertEquals(expected, shape.bounds());
        var lines = new ArrayList<Edge>();
        shape.forAllEdges((x, y, z, u, v, w) -> lines.add(new Edge(new Vec3(x, y, z), new Vec3(u, v, w))));
        assertEquals(12, lines.size());
        for (var line : lines) {
            var delta = line.to().subtract(line.from());
            assertEquals(1, (delta.x != 0 ? 1 : 0) + (delta.y != 0 ? 1 : 0) + (delta.z != 0 ? 1 : 0));
        }
    }

    private static ViewCatalog.Model model(String form, boolean detail, float lift) {
        var key = new ViewCatalog.Key(form, detail ? 0 : -1, detail, 0, 0);
        return new ViewCatalog.Model(key, form, lift, ViewCatalog.ITEM);
    }

    private void load(long sequence, int y, int base, int detail) {
        var cell = new ViewCell(instance, sequence, base, detail, instance, 0, 0);
        assertFalse(state.apply(new IViewPacket.Layer(1, sequence, -1, y, -2, 0, Map.of(255, cell))));
    }
}
