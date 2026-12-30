package org.zexnocs.teaneko.client;

import io.netty.buffer.Unpooled;
import net.minecraft.SharedConstants;
import net.minecraft.client.renderer.state.level.BlockOutlineRenderState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewCatalog;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 在两个相邻区块中用原版方块射线复核目标，覆盖真实可见面、田面遮挡及订阅撤销。
 * 只初始化方块注册表，不创建游戏客户端或服务端。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.1
 * @version MC-1.14.0
 */
class AgriculturalPickTest implements BlockGetter {
    private final BlockPos front = new BlockPos(-1, -60, -1);
    private final BlockPos back = front.south();
    private final Vec3 eye = Vec3.atLowerCornerOf(front).add(.53, 2.62, -1.5);
    private final Map<BlockPos, BlockState> blocks = new HashMap<>();
    private final ViewState state = new ViewState(new ViewCatalog(ViewCatalog.FORMAT, List.of(
            model("teaneko:crops/breeding_field", false), model("teaneko:crops/wheat_seedling", true),
            model("teaneko:machines/planter/block", false), model("teaneko:crops/rack_single", false),
            decoration("test:center", ViewCatalog.Role.DECORATION), decoration("test:left", ViewCatalog.Role.EXTRA_A),
            decoration("test:right", ViewCatalog.Role.EXTRA_B))));
    private final SelectionOutline selection = new SelectionOutline(state, List.of(
            Shapes.box(0, .9375, 0, 1, 1, 1),
            Shapes.box(.4, 1.58, .24, .61, 1.75, .28),
            Shapes.block(),
            Shapes.box(.4, -.03, .73, .61, .18, .8))::get);
    private long sequence;

    @BeforeAll
    static void registry() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        ItemMaterialSample.bindItems();
    }

    @Test
    void visibleLeafUsesTheVerifiedTopAndRetainsTheOriginalLayerForDrawing() {
        subscribe(front, 0, 1);
        subscribe(back, 0, 1);
        var vanilla = cast(eye);
        assertEquals(back, vanilla.getBlockPos());
        var target = pick(vanilla, eye);
        assertEquals(front, target.getBlockPos());
        assertEquals(Direction.UP, target.getDirection());
        assertEquals(front.getY() + .9375, target.getLocation().y, 1e-8);
        assertTrue(eye.distanceTo(target.getLocation()) < eye.distanceTo(vanilla.getLocation()));
        assertSame(state.cell(front), selection.correctedCell(target));
        var original = new BlockOutlineRenderState(front, false, false, Blocks.FARMLAND.defaultBlockState()
                .getShape(this, front));
        var shape = selection.select(original, eye, target.getLocation(), _ -> true).shape();
        assertEquals(1.75, shape.bounds().maxY);
        assertNull(shape.clip(eye, target.getLocation(), front));
        assertSame(vanilla, pick(vanilla, eye.add(.3, 0, 0)));
        assertNull(selection.correctedCell(target));
    }

    @Test
    void decorationCannotRedirectTheVanillaHitOrCoverTheFieldAndRackOutlines() {
        blocks.put(front, Blocks.FARMLAND.defaultBlockState());
        subscribe(back, 0, -1);
        var cell = new ViewCell(UUID.randomUUID(), ++sequence, 0, 4, UUID.randomUUID(), 0, 0, 5, 6);
        assertFalse(state.apply(new IViewPacket.Layer(1, sequence, -1, front.getY(), -1, 0, Map.of(255, cell))));
        var vanilla = cast(eye);
        assertEquals(back, vanilla.getBlockPos());
        assertSame(vanilla, pick(vanilla, eye));

        var rack = UUID.randomUUID();
        var mounted = new ViewCell(rack, ++sequence, 3, -1, rack, 0, 0);
        assertFalse(state.apply(new IViewPacket.Layer(1, sequence, -1, front.getY() + 1, -1, 0, Map.of(255, mounted))));
        var original = new BlockOutlineRenderState(front, false, false, getBlockState(front).getShape(this, front));
        var target = Vec3.atLowerCornerOf(front).add(.5, .9375, .75);
        var start = target.add(0, 2, 0);
        assertEquals(1, selection.select(original, start, target, _ -> false).shape().bounds().maxY);
        assertEquals(1.18, selection.select(original, start, target, front.above()::equals).shape().bounds().maxY, 1e-8);
    }

    @Test
    void bothVanillaActionsUseTheVerifiedPositionAndOnlyTheCorrectedMainHandPassEndsTheTurn() {
        subscribe(front, 0, 1);
        subscribe(back, 0, 1);
        var vanilla = cast(eye);
        var hit = pick(vanilla, eye);
        var dig = new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                hit.getBlockPos(), hit.getDirection(), 1);
        var use = new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, hit, 2);
        assertEquals(front, dig.getPos());
        assertEquals(Direction.UP, dig.getDirection());
        var encoded = new FriendlyByteBuf(Unpooled.buffer());
        try {
            ServerboundUseItemOnPacket.STREAM_CODEC.encode(encoded, use);
            assertEquals(InteractionHand.MAIN_HAND, InteractionHand.STREAM_CODEC.decode(encoded));
            assertEquals(front, encoded.readBlockPos());
            assertEquals(Direction.UP, Direction.STREAM_CODEC.decode(encoded));
        } finally {
            encoded.release();
        }
        assertTrue(selection.stopUseFallback(InteractionHand.MAIN_HAND, hit, InteractionResult.PASS));
        assertFalse(selection.stopUseFallback(InteractionHand.MAIN_HAND, vanilla, InteractionResult.PASS));
        assertFalse(selection.stopUseFallback(InteractionHand.OFF_HAND, hit, InteractionResult.PASS));
        assertFalse(selection.stopUseFallback(InteractionHand.MAIN_HAND, hit, InteractionResult.SUCCESS));
        assertFalse(selection.stopUseFallback(InteractionHand.MAIN_HAND, hit, InteractionResult.FAIL));
    }

    @Test
    void mainHandPlacementRecognizesVanillaStartersAndBothPluginIdentityKeys() {
        assertFalse(selection.keepPlacement(ItemStack.EMPTY));
        assertFalse(selection.keepPlacement(new ItemStack(Items.WHEAT_SEEDS)));
        assertFalse(selection.keepPlacement(new ItemStack(Items.DANDELION)));
        assertFalse(selection.keepPlacement(new ItemStack(Items.PAPER)));
        assertTrue(selection.keepPlacement(new ItemStack(Items.STONE)));
        assertTrue(selection.keepPlacement(new ItemStack(Items.TORCH)));
        var rack = new ItemStack(Items.OAK_FENCE_GATE);
        assertTrue(selection.keepPlacement(rack));
        var tag = new CompoundTag();
        var values = new CompoundTag();
        tag.put("PublicBukkitValues", values);
        values.putString("another:item/type", "custom");
        rack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        assertTrue(selection.keepPlacement(rack));
        values.putString("teanekomc:item/type", "teaneko:rack");
        rack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        assertFalse(selection.keepPlacement(rack));
        assertFalse(selection.keepPlacement(rack));
        values.remove("teanekomc:item/type");
        values.putInt("teanekomc:item/version", 1);
        rack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        assertFalse(selection.keepPlacement(rack));
        rack.remove(DataComponents.CUSTOM_DATA);
        assertTrue(selection.keepPlacement(rack));
    }

    @Test
    void opaquePlantInFrontOfOrdinaryTerrainDoesNotStealAHitThroughAnOpening() {
        subscribe(front, 0, 1);
        for (var background : List.of(Blocks.STONE, Blocks.FARMLAND, Blocks.GRASS_BLOCK)) {
            blocks.put(back, background.defaultBlockState());
            var hit = cast(eye);
            assertEquals(back, hit.getBlockPos());
            assertEquals(front, pick(hit, eye).getBlockPos());
            var gap = eye.add(.15, 0, 0);
            var behind = cast(gap);
            assertSame(behind, pick(behind, gap));
        }
    }

    @Test
    void secondRayCannotPassThroughASlabOrAPickableEntity() {
        subscribe(front, 0, 1);
        blocks.put(back, Blocks.FARMLAND.defaultBlockState());
        var hit = cast(eye);
        assertSame(hit, selection.pick(hit, eye, 4.5, this, CollisionContext.empty(), _ -> true, _ -> true));
        blocks.put(front.north().above(), Blocks.STONE_SLAB.defaultBlockState());
        var across = cast(eye);
        assertEquals(back, across.getBlockPos());
        assertSame(across, pick(across, eye));
        blocks.put(front.north().above(), Blocks.STONE.defaultBlockState());
        var stone = cast(eye);
        assertEquals(front.north().above(), stone.getBlockPos());
        assertSame(stone, pick(stone, eye));
    }

    @Test
    void outOfRangeUnloadedBorderInsideMissAndReplacedCarrierKeepTheOriginalResult() {
        subscribe(front, 0, 1);
        blocks.put(back, Blocks.FARMLAND.defaultBlockState());
        var hit = cast(eye);
        assertSame(hit, selection.pick(hit, eye, 3, this, CollisionContext.empty(), _ -> true, _ -> false));
        assertSame(hit, selection.pick(hit, eye, 4.5, this, CollisionContext.empty(),
                p -> p.getZ() >= 0, _ -> false));
        var border = hit.hitBorder();
        assertSame(border, pick(border, eye));
        var miss = BlockHitResult.miss(hit.getLocation(), Direction.UP, back);
        assertSame(miss, pick(miss, eye));
        var inside = new BlockHitResult(hit.getLocation(), Direction.UP, back, true);
        assertSame(inside, pick(inside, eye));
        blocks.put(front, Blocks.DIRT.defaultBlockState());
        assertSame(hit, pick(hit, eye));
    }

    @Test
    void unregisteredForegroundAndSubscribedMachinesKeepVanillaSelection() {
        blocks.put(front, Blocks.FARMLAND.defaultBlockState());
        subscribe(back, 0, 1);
        var unregistered = cast(eye);
        assertSame(unregistered, pick(unregistered, eye));
        subscribe(front, 0, 1);
        subscribe(back, 2, -1);
        var machine = cast(eye);
        assertSame(machine, pick(machine, eye));
    }

    @Test
    void replacementRepairAndUnloadInvalidateTheCorrectedTarget() {
        subscribe(front, 0, 1);
        subscribe(back, 0, -1);
        var hit = cast(eye);
        var old = pick(hit, eye);
        assertNotNull(selection.correctedCell(old));
        subscribe(front, 0, 1);
        assertNull(selection.correctedCell(old));
        var renewed = pick(hit, eye);
        assertNotNull(selection.correctedCell(renewed));
        assertTrue(state.apply(new IViewPacket.Layer(1, ++sequence, -1, front.getY(), -1,
                1, Map.of(255, state.cell(front)))));
        assertNull(selection.correctedCell(renewed));
        assertSame(hit, pick(hit, eye));
        state.unload(-1, -1);
        assertSame(hit, pick(hit, eye));
    }

    private static ViewCatalog.Model decoration(String form, ViewCatalog.Role role) {
        return new ViewCatalog.Model(new ViewCatalog.Key(form, -1, true, 0, 0), form, .9375f, ViewCatalog.ITEM, role);
    }

    private static ViewCatalog.Model model(String form, boolean detail) {
        return new ViewCatalog.Model(new ViewCatalog.Key(form, detail ? 7 : -1, detail, 0, 0),
                form, 0, ViewCatalog.ITEM);
    }

    private void subscribe(BlockPos pos, int base, int detail) {
        blocks.put(pos, (base == 2 ? Blocks.BARRIER : Blocks.FARMLAND).defaultBlockState());
        var instance = UUID.randomUUID();
        var cell = new ViewCell(instance, ++sequence, base, detail, instance, 0, 0);
        int index = (pos.getZ() & 15) * 16 + (pos.getX() & 15);
        assertFalse(state.apply(new IViewPacket.Layer(1, sequence, pos.getX() >> 4, pos.getY(),
                pos.getZ() >> 4, 0, Map.of(index, cell))));
    }

    private BlockHitResult cast(Vec3 start) {
        return clip(new ClipContext(start, start.add(Vec3.directionFromRotation(29, 0).scale(4.5)),
                ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, CollisionContext.empty()));
    }

    private BlockHitResult pick(BlockHitResult hit, Vec3 start) {
        return selection.pick(hit, start, 4.5, this, CollisionContext.empty(), _ -> true, _ -> false);
    }

    @Override
    public @Nullable BlockEntity getBlockEntity(BlockPos pos) {
        return null;
    }

    @Override
    public BlockState getBlockState(BlockPos pos) {
        return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState());
    }

    @Override
    public FluidState getFluidState(BlockPos pos) {
        return getBlockState(pos).getFluidState();
    }

    @Override
    public int getHeight() {
        return 384;
    }

    @Override
    public int getMinY() {
        return -64;
    }
}
