package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Gate;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropGenes;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.item.utils.FoliaItemModelUtils.parse;

/**
 * 通过区域内的实体集合观察土面、支撑架和植株的创建、复用、变换与回收。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.2.0
 * @version MC-1.3.1
 */
class CropVisualsTest {
    private final World world = mock(World.class);
    private final Block block = mock(Block.class);
    private final Gate gate = mock(Gate.class);
    private final FoliaBlockInstance soil = new FoliaBlockInstance(
            NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND);
    private final CropBreeding breeding = new CropBreeding(List.of(new NekoCrops()));
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final ILogger logger = mock(ILogger.class);
    private final CropVisuals visuals = new CropVisuals(breeding, execution, logger);
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final List<ItemDisplay> displays = new ArrayList<>();
    private MockedStatic<Bukkit> ownership;
    private MockedStatic<ItemStack> factory;
    private boolean open;

    /** 双尾麦的成熟音效会触发原生注册表初始化，单独运行时也需要先准备注册表。 */
    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
    }

    @BeforeEach
    void prepare() {
        when(block.getWorld()).thenReturn(world);
        when(block.getLocation()).thenAnswer(call -> new Location(world, 3, 65, 8));
        when(block.getBlockData()).thenReturn(gate);
        when(gate.getFacing()).thenReturn(BlockFace.SOUTH);
        when(gate.isOpen()).thenAnswer(call -> open);
        doAnswer(call -> {
            open = call.getArgument(0);
            return null;
        }).when(gate).setOpen(anyBoolean());
        ownership = mockStatic(Bukkit.class);
        ownership.when(() -> Bukkit.isOwnedByCurrentRegion(any(ItemDisplay.class))).thenReturn(true);
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        when(world.getNearbyEntitiesByType(eq(ItemDisplay.class), any(Location.class), anyDouble()))
                .thenAnswer(call -> List.copyOf(displays));
        when(world.spawn(any(Location.class), eq(ItemDisplay.class),
                ArgumentMatchers.<Consumer<? super ItemDisplay>>any())).thenAnswer(call -> {
            Consumer<? super ItemDisplay> setup = call.getArgument(2);
            var display = mock(ItemDisplay.class);
            var data = stacks.stack(Material.PAPER, 1, new HashMap<>()).getItemMeta().getPersistentDataContainer();
            when(display.getPersistentDataContainer()).thenReturn(data);
            when(display.getUniqueId()).thenReturn(UUID.randomUUID());
            doAnswer(ignored -> {
                displays.remove(display);
                return null;
            }).when(display).remove();
            setup.accept(display);
            displays.add(display);
            return display;
        });
    }

    @AfterEach
    void release() {
        if (factory != null) {
            factory.close();
        }
        if (ownership != null) {
            ownership.close();
        }
        verifyNoInteractions(logger);
    }

    @Test
    void soilOnlyUsesTheFixedFieldTextureAndNeverModifiesTheRealBlock() {
        var single = CropFieldState.empty(0);
        visuals.render(block, soil, single, 0, false);
        visuals.render(block, soil, single, 1, false);
        assertEquals(1, displays.size());
        var frame = displays.getFirst();
        verify(frame).setPersistent(false);
        verify(frame).setBillboard(Display.Billboard.FIXED);
        verify(frame).setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
        verify(frame).setItemStack(any());
        verify(block, never()).setBlockData(any(), anyBoolean());

        var model = ArgumentCaptor.forClass(ItemStack.class);
        verify(frame).setItemStack(model.capture());
        verify(model.getValue().getItemMeta()).setItemModel(parse(NekoCrops.FIELD_MODEL, "育种田"));
        var matrix = ArgumentCaptor.forClass(Matrix4f.class);
        verify(frame).setTransformationMatrix(matrix.capture());
        assertEquals(1, matrix.getValue().m00(), 0.0001);
        assertEquals(-0.45, matrix.getValue().m31(), 0.0001);
        verifyNoInteractions(execution);
    }

    @Test
    void supportUsesTheSingleRackModelAndRespectsTheBlocksAxis() {
        var support = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.OAK_FENCE_GATE);
        var mounted = new CropFieldState(true, 0, -1, null);
        when(gate.getFacing()).thenReturn(BlockFace.WEST);
        open = true;
        visuals.render(block, support, mounted, 2, false);
        assertFalse(open);
        verify(block).setBlockData(gate, false);
        var frame = displays.getFirst();
        var model = ArgumentCaptor.forClass(ItemStack.class);
        verify(frame).setItemStack(model.capture());
        verify(model.getValue().getItemMeta()).setItemModel(parse(NekoCrops.SINGLE_MODEL, "作物架"));
        var matrix = ArgumentCaptor.forClass(Matrix4f.class);
        verify(frame).setTransformationMatrix(matrix.capture());
        assertEquals(0, matrix.getValue().m00(), 0.0001);
        assertEquals(1, Math.abs(matrix.getValue().m02()), 0.0001);
        verifyNoInteractions(execution);
    }

    static Stream<CropStrain> seedlingForms() {
        return new NekoCrops().species().stream().flatMap(type -> {
            var initial = type.initial();
            var genes = initial.genes().form() == CropGenes.Pair.RECESSIVE
                    ? CropGenes.parse("GG yy RR TT") : CropGenes.parse("gg YY rr tt");
            var other = new CropStrain(initial.species(), 5, 5, 5, initial.traits(), genes);
            return Stream.of(initial, other);
        });
    }

    @ParameterizedTest
    @MethodSource("seedlingForms")
    void seedlingsUseAllEightFixedStagesFromPlantingThroughChunkReload(CropStrain strain) {
        var plant = new CropPlant(UUID.randomUUID(), strain, 1, null);
        var field = new CropFieldState(false, 0, -1, plant);
        var model = breeding.species(strain.species()).model(strain);
        long now = plant.plantedAt();
        for (int stage = 0; stage <= 7; stage++) {
            // 区块卸载时世界会回收展示实体，重新加载时只能从植株的品系恢复。
            displays.clear();
            visuals.render(block, soil, field, now, false);
            assertEquals(2, displays.size());
            var crop = displays.getLast();
            verify(crop).setBillboard(Display.Billboard.FIXED);
            verify(crop).setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            var sprite = ArgumentCaptor.forClass(ItemStack.class);
            verify(crop).setItemStack(sprite.capture());
            verify(sprite.getValue().getItemMeta()).setItemModel(parse(model.asString() + "/" + stage, "生长阶段"));
            var pose = ArgumentCaptor.forClass(Matrix4f.class);
            verify(crop).setTransformationMatrix(pose.capture());
            assertEquals(1.0f, pose.getValue().m11(), 0.0001);
            assertEquals(15.0 / 16, 0.95 + pose.getValue().m31() - 0.5, 0.0001);
            if (stage < 7) {
                now = plant.nextStageAt(now);
                assertEquals(stage, plant.stage(now - 1));
            }
        }
        assertEquals(plant.matureAt(), now);
        assertEquals(7, plant.stage(now + 1_000_000));
        assertEquals("阶段 7/7 · 100% · 已成熟", plant.progress(now));
        verifyNoInteractions(execution);
    }

    @Test
    void onlyThePlantSwingsAndCollectingItLeavesTheFrameUntilRemoval() {
        var strain = breeding.species(NekoCrops.CAT_TAIL).initial();
        var first = new CropParent(0, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        var second = new CropParent(8, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        var history = new CropPedigree(first, second, 5, 5, 5, strain);
        var plant = new CropPlant(UUID.randomUUID(), strain, 1, history);
        var growing = new CropFieldState(false, 0, -1, plant);
        visuals.render(block, soil, growing, 1, false);
        assertEquals(2, displays.size());
        var frame = displays.getFirst();
        var crop = displays.getLast();
        verify(crop).setBillboard(Display.Billboard.FIXED);
        when(world.getEntity(crop.getUniqueId())).thenReturn(crop);
        var animation = new ArrayList<Consumer<Block>>();
        when(execution.runAtBlockLater(eq(block), anyLong(), any())).thenAnswer(call -> {
            animation.add(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        visuals.render(block, soil, growing, plant.matureAt(), true);
        var sprites = ArgumentCaptor.forClass(ItemStack.class);
        verify(crop, times(2)).setItemStack(sprites.capture());
        verify(sprites.getAllValues().getFirst().getItemMeta()).setItemModel(parse(NekoCrops.TAIL_MODEL + "/0", "幼苗"));
        verify(sprites.getAllValues().getLast().getItemMeta()).setItemModel(parse(NekoCrops.TAIL_MODEL + "/7", "成熟"));
        for (var sprite : sprites.getAllValues()) {
            assertFalse(sprite.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        }
        var stages = ArgumentCaptor.forClass(Matrix4f.class);
        verify(crop, times(2)).setTransformationMatrix(stages.capture());
        for (var transform : stages.getAllValues()) {
            assertEquals(1.0f, transform.m11(), 0.0001);
            double root = (0.95 + transform.m31() - transform.m11() / 2) * 16;
            assertEquals(15, root, 0.0001);
        }
        assertEquals(3, animation.size());
        animation.getFirst().accept(block);
        verify(crop).setInterpolationDuration(4);
        visuals.render(block, soil, CropFieldState.empty(plant.matureAt()), plant.matureAt(), false);
        assertEquals(List.of(frame), displays);
        when(world.getEntity(crop.getUniqueId())).thenReturn(null);
        animation.getLast().accept(block);
        verify(frame).setTransformationMatrix(any());
        verify(frame, never()).setInterpolationDuration(anyInt());
        visuals.remove(block, soil);
        assertTrue(displays.isEmpty());
    }

    @Test
    void reloadingRebuildsTheMissingFrameAndDoesNotClaimOtherInstances() {
        var empty = CropFieldState.empty(0);
        visuals.render(block, soil, empty, 0, false);
        var removed = displays.removeFirst();
        visuals.render(block, soil, empty, 1, false);
        var restored = displays.getFirst();
        assertNotSame(removed, restored);
        displays.add(removed);
        var other = new FoliaBlockInstance(soil.type(), UUID.randomUUID(), soil.carrier());
        visuals.render(block, other, empty, 1, false);
        var neighbor = displays.getLast();
        visuals.render(block, soil, empty, 2, false);
        assertEquals(List.of(restored, neighbor), displays);
        verify(removed).remove();
        visuals.remove(block, soil);
        assertEquals(List.of(neighbor), displays);
        verify(neighbor, never()).remove();
    }
}
