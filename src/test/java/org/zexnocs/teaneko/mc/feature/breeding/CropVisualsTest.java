package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockType;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
 * @date 2026/12/24
 * @since MC-1.2.0
 * @version MC-1.4.0
 */
class CropVisualsTest {
    private final World world = mock(World.class);
    private final Block block = mock(Block.class);
    private final FoliaBlockInstance soil = new FoliaBlockInstance(
            NekoCrops.FIELD, UUID.randomUUID(), Material.FARMLAND);
    private final CropBreeding breeding = new CropBreeding(List.of(new NekoCrops()));
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final ILogger logger = mock(ILogger.class);
    private final FoliaRenderService service = new FoliaRenderService(execution, mock(FoliaPlayerDirectory.class), logger);
    private final CropVisuals visuals = new CropVisuals(breeding, service, logger);
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final List<ItemDisplay> displays = new ArrayList<>();
    private MockedStatic<Bukkit> ownership;
    private MockedStatic<ItemStack> factory;

    /** 原生材质会缓存首次查询的方块类型，展示先于放置测试运行时也要能识别杂交架。 */
    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        doReturn(mock(BlockType.class)).when(Registry.BLOCK).get(NamespacedKey.minecraft("oak_fence_gate"));
    }

    @BeforeEach
    void prepare() {
        when(block.getWorld()).thenReturn(world);
        when(block.getLocation()).thenAnswer(call -> new Location(world, 3, 65, 8));
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(block.getX()).thenReturn(3);
        when(block.getY()).thenReturn(65);
        when(block.getZ()).thenReturn(8);
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        service.initialize(plugin);
        ownership = mockStatic(Bukkit.class);
        ownership.when(() -> Bukkit.isOwnedByCurrentRegion(any(ItemDisplay.class))).thenReturn(true);
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        when(world.getEntity(any(UUID.class))).thenAnswer(call -> displays.stream()
                .filter(entity -> entity.getUniqueId().equals(call.getArgument(0, UUID.class)))
                .findFirst().orElse(null));
        when(world.spawn(any(Location.class), eq(ItemDisplay.class),
                ArgumentMatchers.<Consumer<? super ItemDisplay>>any())).thenAnswer(call -> {
            Consumer<? super ItemDisplay> setup = call.getArgument(2);
            var display = mock(ItemDisplay.class);
            when(display.getLocation()).thenReturn(call.getArgument(0, Location.class));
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
        service.close();
        verify(world, never()).getNearbyEntitiesByType(eq(ItemDisplay.class), any(Location.class), anyDouble());
        if (factory != null) {
            factory.close();
        }
        if (ownership != null) {
            ownership.close();
        }
        verify(logger, atLeastOnce()).info(eq("方块渲染"), anyString());
        verifyNoMoreInteractions(logger);
    }

    @Test
    void aClosedRendererCannotPreventRebuildingFromTheOriginalFieldState() {
        var strain = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var plant = CropPlant.start(breeding.species(strain.species()), strain, 5, null);
        var state = CropFieldState.empty(0).planted(plant);
        var saved = CropData.field(state);
        service.close();
        visuals.render(block, soil, state, 5, false);
        assertTrue(displays.isEmpty());
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        service.initialize(plugin);
        var restored = CropData.field(saved, breeding, 5);
        visuals.render(block, soil, restored, plant.matureAt(), false);
        assertEquals(2, displays.size());
        assertEquals(state, restored);
        assertArrayEquals(saved, CropData.field(restored));
        verifyNoInteractions(execution);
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
        var anchor = ArgumentCaptor.forClass(Location.class);
        verify(world).spawn(anchor.capture(), eq(ItemDisplay.class),
                ArgumentMatchers.<Consumer<? super ItemDisplay>>any());
        assertEquals(66, anchor.getValue().getY());
        assertEquals(block.getY(), anchor.getValue().getY() + matrix.getValue().m31() - 0.5, 0.0001);
        verifyNoInteractions(execution);
    }

    @Test
    void supportUsesTheSingleRackModelAndRespectsTheBlocksAxis() {
        var support = new FoliaBlockInstance(NekoCrops.RACK, UUID.randomUUID(), Material.OAK_FENCE_GATE);
        visuals.rack(block, support, true);
        verify(block, never()).getBlockData();
        verify(block, never()).setBlockData(any(), anyBoolean());
        var frame = displays.getFirst();
        var model = ArgumentCaptor.forClass(ItemStack.class);
        verify(frame).setItemStack(model.capture());
        verify(model.getValue().getItemMeta()).setItemModel(parse(NekoCrops.SINGLE_MODEL, "杂交架"));
        var matrix = ArgumentCaptor.forClass(Matrix4f.class);
        verify(frame).setTransformationMatrix(matrix.capture());
        assertEquals(0, matrix.getValue().m00(), 0.0001);
        assertEquals(1, Math.abs(matrix.getValue().m02()), 0.0001);
        verifyNoInteractions(execution);
    }

    static Stream<CropStrain> seedlingForms() {
        return new NekoCrops().species().stream().flatMap(type -> {
            var initial = type.initial();
            var other = new CropStrain(initial.species(), 0, initial.baseSeconds(), 5, 5, 5,
                    Map.of(type.exclusive().id(), 1));
            return Stream.of(initial, other);
        });
    }

    @ParameterizedTest
    @MethodSource("seedlingForms")
    void seedlingsUseAllEightFixedStagesFromPlantingThroughChunkReload(CropStrain strain) {
        var plant = CropPlant.start(breeding.species(strain.species()), strain, 1, null);
        var field = CropFieldState.empty(0).planted(plant);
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
            assertEquals(15.0 / 16, crop.getLocation().getY() - block.getY() + pose.getValue().m31() - 0.5, 0.0001);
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

    @ParameterizedTest
    @CsvSource({"1,weed", "2,vine", "3,bramble"})
    void weedsReplaceOnlyThePlantAtActualHalfGrowthAndKeepTheirModelOnReload(int level, String model) {
        var initial = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
        var strain = new CropStrain(initial.species(), 21, 120, 200, 200, 200, Map.of());
        var plant = new CropPlant(UUID.randomUUID(), strain, 0, null, strain.growthMillis(), level, 0, 0, 0)
                .affected(2, 10_000);
        long at = plant.weedAt();
        var field = CropFieldState.empty(0).planted(plant);
        visuals.render(block, soil, field, at - 1, false);
        var crop = displays.getLast();
        var sprite = ArgumentCaptor.forClass(ItemStack.class);
        verify(crop).setItemStack(sprite.capture());
        var before = breeding.species(strain.species()).model(strain).asString() + "/3";
        verify(sprite.getValue().getItemMeta()).setItemModel(parse(before, "半程前"));
        clearInvocations(crop);
        var changed = field.planted(plant.stopped());
        visuals.render(block, soil, changed, at, true);
        assertEquals(2, displays.size());
        verify(crop).setItemStack(sprite.capture());
        var expected = parse("teaneko:crops/" + model, "变草后");
        verify(sprite.getValue().getItemMeta()).setItemModel(expected);
        displays.clear();
        var restored = CropData.field(CropData.field(changed), breeding, at + 100_000);
        visuals.render(block, soil, restored, at + 100_000, false);
        verify(displays.getLast()).setItemStack(sprite.capture());
        verify(sprite.getValue().getItemMeta()).setItemModel(expected);
        assertEquals(changed, restored);
    }

    @Test
    void onlyThePlantSwingsAndCollectingItLeavesTheFrameUntilRemoval() {
        var strain = breeding.species(NekoCrops.CAT_TAIL).initial();
        var first = new CropParent(0, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(), 0);
        var second = new CropParent(8, breeding.starter(Material.DANDELION).orElseThrow(), 0);
        var history = new CropPedigree(first, second, 5, 5, 5, strain);
        var plant = CropPlant.start(breeding.species(strain.species()), strain, 1, history);
        var growing = CropFieldState.empty(0).planted(plant);
        visuals.render(block, soil, growing, 1, false);
        assertEquals(2, displays.size());
        var frame = displays.getFirst();
        var crop = displays.getLast();
        verify(crop).setBillboard(Display.Billboard.FIXED);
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
        verify(crop).setTransformationMatrix(stages.capture());
        for (var transform : stages.getAllValues()) {
            assertEquals(1.0f, transform.m11(), 0.0001);
            double root = (crop.getLocation().getY() - block.getY() + transform.m31() - transform.m11() / 2) * 16;
            assertEquals(15, root, 0.0001);
        }
        assertEquals(3, animation.size());
        animation.getFirst().accept(block);
        verify(crop).setInterpolationDuration(4);
        visuals.render(block, soil, CropFieldState.empty(plant.matureAt()), plant.matureAt(), false);
        assertEquals(List.of(frame), displays);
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
        var unrelated = mock(ItemDisplay.class);
        when(unrelated.getUniqueId()).thenReturn(UUID.randomUUID());
        displays.add(unrelated);
        var other = new FoliaBlockInstance(soil.type(), UUID.randomUUID(), soil.carrier());
        visuals.render(block, other, empty, 1, false);
        visuals.remove(block, soil);
        assertEquals(List.of(restored, unrelated), displays);
        visuals.remove(block, other);
        assertEquals(List.of(unrelated), displays);
        verify(unrelated, never()).remove();
    }
}
