package org.zexnocs.teaneko.client;

import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 验证已变换四边形的成对面、穿透载体和原版命中范围。无需创建客户端或加载世界。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class SelectionOutlineTest {
    private final UUID instance = UUID.randomUUID();
    private final ViewState state = new ViewState(new ViewCatalog(ViewCatalog.FORMAT, List.of(
            new ViewCatalog.Model(new ViewCatalog.Key("test:ground", -1, false, 0, 0), "test:a", 0, ViewCatalog.ITEM),
            new ViewCatalog.Model(new ViewCatalog.Key("test:detail", 0, true, 0, 0), "test:b", .9375f, ViewCatalog.ITEM),
            new ViewCatalog.Model(new ViewCatalog.Key("test:frame", -1, false, 1, 0), "test:c", -.0625f, ViewCatalog.ITEM)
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
    void pairedFacesPreserveOpenSpaceAndLiftAcrossAxes() {
        var geometry = new OutlineGeometry(List.of(
                new AABB(.125, -.0625, .125, .125, .5, .875),
                new AABB(.375, -.0625, .125, .375, .5, .875),
                new AABB(.625, -.0625, .125, .875, .5, .125),
                new AABB(.625, -.0625, .875, .875, .5, .875)));
        var shape = geometry.shape();
        assertSame(shape, geometry.shape());
        assertEquals(List.of(frame.bounds(), frame.bounds().move(.5, 0, 0)), shape.toAabbs());
        assertNull(shape.clip(new Vec3(.5, 2, .5), new Vec3(.5, 0, .5), BlockPos.ZERO));
    }

    @Test
    void doubleSidedRowsUseVisibleBoundsInsteadOfZeroThickness() {
        var row = new AABB(.125, .9375, .25, .875, 1.125, .25);
        var back = row.move(0, 0, .5);
        var geometry = new OutlineGeometry(List.of(row, row, back, back));
        assertEquals(row.minmax(back), geometry.shape().bounds());
        assertFalse(new OutlineGeometry(List.of(row, row)).shape().isEmpty());
    }

    @Test
    void thinPanelRemainsVisibleAlongsideLargerSolidPart() {
        var geometry = new OutlineGeometry(List.of(
                new AABB(.125, .875, .125, .375, .875, .375),
                new AABB(.125, 1, .125, .375, 1, .375),
                new AABB(.25, .802, .5, .75, .802, .75),
                new AABB(.25, .808, .5, .75, .808, .75)));
        var shape = geometry.shape();
        assertEquals(2, shape.toAabbs().size());
        assertTrue(shape.bounds().minY <= .802);
        assertEquals(.75, shape.bounds().maxZ);
    }

    @Test
    void followsOriginalCellAndReleasesHarvestedAndUnloadedParts() {
        load(1, -60, 0, 1);
        var result = outline.select(vanilla, eye, hit, _ -> true);
        assertSame(plant, result.shape());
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
        assertEquals(Shapes.block().bounds(), side.shape().bounds());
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
        assertSame(plant, outline.select(vanilla, eye, hit, _ -> true).shape());
        assertSame(plant, outline.select(vanilla, start, end, _ -> false).shape());
        var rack = outline.select(vanilla, start, end, pos.above()::equals);
        assertEquals(frame.bounds().move(0, 1, 0), rack.shape().bounds());
        var direct = new BlockOutlineRenderState(pos.above(), false, false, Shapes.empty());
        assertSame(frame, outline.select(direct, start, end, _ -> true).shape());
    }

    private void load(long sequence, int y, int base, int detail) {
        var cell = new ViewCell(instance, sequence, base, detail, instance, 0, 0);
        assertFalse(state.apply(new IViewPacket.Layer(1, sequence, -1, y, -2, 0, Map.of(255, cell))));
    }
}
