package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.packs.ResourcePack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatchers;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewSwing;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridModel;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.ElementSeedAppearance;
import org.zexnocs.teaneko.view.ViewCatalog.Role;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static java.util.Objects.requireNonNull;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.LEFT;
import static org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation.NONE;

/**
 * 从区域发布入口核对混种、边界、批量更新及单格动画。保存回调以复现取消后仍有旧任务返回的情况。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
class FoliaGridBatchTest {
    private static final NamespacedKey SOIL = new NamespacedKey("teaneko", "crops/breeding_field");
    private static final NamespacedKey GRAIN = new NamespacedKey("teaneko", "crops/wheat_seedling");
    private static final NamespacedKey FLOWER = new NamespacedKey("teaneko", "crops/dandelion_tuft");
    private static final NamespacedKey RACK = new NamespacedKey("teaneko", "crops/rack_single");
    private final FoliaDisplayAtlas atlas = new FoliaDisplayAtlas();
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final IFoliaDisplayOutput output = mock(IFoliaDisplayOutput.class, CALLS_REAL_METHODS);
    private final ILogger logger = mock(ILogger.class);
    private final World world = mock(World.class);
    private final UUID worldId = UUID.randomUUID();
    private final UUID soil = UUID.randomUUID();
    private final List<Callback> callbacks = new ArrayList<>();
    private final List<Callback> crossings = new ArrayList<>();
    private final Map<FoliaDisplayKey, FoliaDisplayImage> sent = new HashMap<>();
    private final Map<FoliaDisplayKey, FoliaDisplayKey> anchors = new HashMap<>();
    private FoliaRenderScene scene;
    private MockedStatic<Bukkit> ticks;

    /**
     * 测试按相对延迟依次执行已提交的区域回调。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.3.2
     * @version MC-1.6.0
     */
    private record Callback(long delay, Runnable action, CompletableFuture<Void> task) {
        void run() {
            action.run();
            task.complete(null);
        }
    }

    @BeforeEach
    void prepare() {
        when(world.getUID()).thenReturn(worldId);
        when(world.getMaxHeight()).thenReturn(320);
        var clear = mock(Block.class);
        var air = mock(BlockData.class);
        when(clear.getBlockData()).thenReturn(air);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(clear);
        ticks = mockStatic(Bukkit.class);
        when(execution.runAtBlock(any(), any())).thenAnswer(call -> {
            FoliaBlockPosition position = call.getArgument(0);
            Consumer<Block> action = call.getArgument(1);
            var target = block(position.x(), position.y(), position.z());
            var task = new CompletableFuture<Void>();
            crossings.add(new Callback(0, () -> action.accept(target), task));
            return task;
        });
        when(execution.runAtBlockLater(any(), anyLong(), any())).thenAnswer(call -> {
            Block block = call.getArgument(0);
            Consumer<Block> action = call.getArgument(2);
            var callback = new Callback(call.getArgument(1), () -> action.accept(block), new CompletableFuture<>());
            callbacks.add(callback);
            return callback.task();
        });
        doAnswer(call -> {
            FoliaDisplayKey target = call.getArgument(1);
            var logical = new FoliaDisplayKey(target.origin(), target.size(), target.detail());
            assertEquals(target, anchors.getOrDefault(logical, target), "切换取光位置前应先回收原展示");
            anchors.put(logical, target);
            sent.put(logical, call.getArgument(2));
            return null;
        }).when(output).put(any(), any(), any());
        doAnswer(call -> {
            FoliaDisplayKey target = call.getArgument(1);
            var logical = new FoliaDisplayKey(target.origin(), target.size(), target.detail());
            if (anchors.remove(logical, target)) {
                sent.remove(logical);
            }
            return null;
        }).when(output).remove(any(), any());
        doAnswer(call -> {
            FoliaViewChunk chunk = call.getArgument(0);
            anchors.keySet().removeIf(key -> FoliaViewChunk.of(key.origin()).equals(chunk));
            sent.keySet().removeIf(key -> FoliaViewChunk.of(key.origin()).equals(chunk));
            return null;
        }).when(output).unload(any());
    }

    @AfterEach
    void close() {
        ticks.close();
        if (scene != null) {
            scene.close();
        }
        verifyNoMoreInteractions(logger);
    }

    private Block block(int x, int y, int z) {
        var block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getBlockData()).thenReturn(mock(BlockData.class));
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(y);
        when(block.getZ()).thenReturn(z);
        return block;
    }

    private FoliaBlockView plant(NamespacedKey form, int stage) {
        return new FoliaBlockView(soil, SOIL, NONE, new FoliaBlockView.Detail(UUID.randomUUID(), form, stage, NONE));
    }

    private FoliaBlockView bloom(int tier, int water, int fire) {
        return ElementSeedAppearance.view(soil, UUID.randomUUID(), tier, 7, List.of(BigDecimal.ZERO,
                BigDecimal.valueOf(water), BigDecimal.valueOf(fire), BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO));
    }

    private FoliaDisplayKey key(int x, int y, int z, int width, boolean top) {
        var origin = new FoliaBlockPosition(worldId, x, y, z);
        return new FoliaDisplayKey(origin, FoliaGridSize.parse(Integer.toString(width)), top);
    }

    @Test
    void mergedDecorationsKeepTheirSlotsAcrossRemovalAndSplit() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.SQUARE, output, execution, logger));
        var left = block(3, 65, 3);
        var right = block(4, 65, 3);
        var south = block(3, 65, 4);
        var east = block(4, 65, 4);
        var corner = block(7, 65, 7);
        var single = bloom(0, 7, 3);
        var split = bloom(3, 5, 5);
        var first = requireNonNull(single.detail());
        var last = requireNonNull(split.detail());
        var leftCode = atlas.resolve(requireNonNull(first.extraA()), true, NONE).code();
        var rightCode = atlas.resolve(requireNonNull(first.extraB()), true, NONE).code();
        var lastCode = atlas.resolve(requireNonNull(last.extraB()), true, NONE).code();
        scene.show(left, single, null);
        scene.show(right, plant(GRAIN, 6), null);
        scene.show(corner, split, null);
        callbacks.removeFirst().run();
        var strip = new FoliaDisplayKey(key(0, 65, 0, 4, false).origin(), FoliaGridSize.WIDE, false);
        var separate = key(4, 65, 4, 4, false);
        var before = Map.copyOf(sent);
        assertEquals(Set.of(strip, separate), before.keySet());
        assertEquals(lastCode, before.get(separate).slots().get(63));
        scene.show(south, plant(FLOWER, 1), null);
        scene.show(east, plant(GRAIN, 2), null);
        callbacks.removeFirst().run();
        var square = key(0, 65, 0, 8, false);
        assertEquals(Set.of(square), sent.keySet());
        var merged = sent.get(square).slots();
        assertEquals(256, merged.size());
        assertEquals(leftCode, merged.get(128 + 27));
        assertEquals(rightCode, merged.get(192 + 27));
        assertEquals(lastCode, merged.get(255));
        assertEquals("_", merged.get(192 + 28));

        scene.remove(south, soil);
        scene.remove(east, soil);
        callbacks.removeFirst().run();
        assertEquals(before, sent);
        var onlyRight = new FoliaBlockView.Detail(first.instance(), first.form(), null, NONE, null, first.extraB());
        scene.show(left, new FoliaBlockView(soil, SOIL, NONE, onlyRight), null);
        callbacks.removeFirst().run();
        var reduced = sent.get(strip).slots();
        assertEquals("_", reduced.get(64 + 27));
        assertEquals(rightCode, reduced.get(96 + 27));
        scene.show(left, new FoliaBlockView(soil, SOIL, NONE, null), null);
        callbacks.removeFirst().run();
        var cleared = sent.get(strip).slots();
        assertEquals(64, cleared.size());
        assertEquals("_", cleared.get(32 + 27));
        assertEquals(merged.get(64 + 28), cleared.get(32 + 28));
        assertEquals(before.get(separate), sent.get(separate));
    }

    @Test
    void aSingleDecorationUsesOneUpperItemAndRejectsMisplacedPartsBeforeReplacement() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, null,
                FoliaGridMerge.FIXED, output, execution, logger));
        var target = block(1, 65, 1);
        var view = bloom(2, 7, 3);
        var part = requireNonNull(view.detail());
        var a = requireNonNull(part.extraA());
        var b = requireNonNull(part.extraB());
        var base = key(1, 65, 1, 1, false);
        var top = key(1, 65, 1, 1, true);
        scene.show(target, view, null);
        assertEquals(Set.of(base, top), sent.keySet());
        var image = sent.get(top);
        assertEquals(FoliaGridSize.DETAIL_ITEM, image.model());
        assertEquals(0, image.lift());
        assertEquals(List.of(atlas.resolve(part.form(), true, NONE).code(), atlas.resolve(a, true, NONE).code(),
                atlas.resolve(b, true, NONE).code()), image.slots());

        var swapped = new FoliaBlockView.Detail(part.instance(), part.form(), null, NONE, b, a);
        var invalid = new FoliaBlockView(UUID.randomUUID(), RACK, NONE, swapped);
        assertThrows(IllegalArgumentException.class, () -> scene.show(target, invalid, null));
        assertSame(image, sent.get(top));
        scene.remove(target, soil);
        assertTrue(sent.isEmpty());
    }

    @Test
    void glassIsMaskedOnlyAfterTheExactBodyIsCommitted() {
        var glass = mock(FoliaGlassProjection.class);
        doReturn(glass).when(output).glass();
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var carrier = block(-3, 71, 16);
        when(carrier.getType()).thenReturn(Material.GLASS);
        var position = FoliaBlockPosition.capture(carrier);
        var first = new FoliaBlockView(UUID.randomUUID(), SOIL, NONE, null, true);
        var second = new FoliaBlockView(UUID.randomUUID(), SOIL, NONE, null, true);
        var failure = new IllegalStateException("机身提交失败");
        doThrow(failure).doCallRealMethod().when(output).commit(any(), any(), anySet(), anyMap());
        scene.show(carrier, first, null);
        verifyNoInteractions(glass);
        var pending = callbacks.removeFirst();
        var thrown = assertThrows(IllegalStateException.class, pending::run);
        assertSame(failure, thrown);
        pending.task().completeExceptionally(thrown);
        verify(logger).warn(eq("方块渲染"), contains("提交区块展示失败"), same(failure));
        verifyNoInteractions(glass);
        scene.show(carrier, first, null);
        scene.show(carrier, second, null);
        callbacks.removeFirst().run();
        verify(glass).update(position, second.instance());
        scene.remove(carrier, first.instance());
        verifyNoMoreInteractions(glass);
        scene.remove(carrier, second.instance());
        verify(glass).withdraw(carrier, position);
        callbacks.removeFirst().run();
        verifyNoMoreInteractions(glass);
    }

    @Test
    void onlyShippedGridSizesAndFourByFourMergingAreSelectable() {
        for (var size : FoliaGridSize.values()) {
            assertEquals(size, FoliaGridSize.parse(size.toString()));
            assertEquals(FoliaGridMerge.FIXED, FoliaGridMerge.parse("fixed", size));
            if (size != FoliaGridSize.FOUR) {
                assertThrows(IllegalArgumentException.class, () -> FoliaGridMerge.parse("rectangle", size));
                assertThrows(IllegalArgumentException.class, () -> FoliaGridMerge.parse("square", size));
            }
        }
        assertEquals(FoliaGridMerge.RECTANGLE, FoliaGridMerge.parse("rectangle", FoliaGridSize.FOUR));
        assertEquals(FoliaGridMerge.SQUARE, FoliaGridMerge.parse("square", FoliaGridSize.FOUR));
        assertThrows(IllegalArgumentException.class, () -> FoliaGridMerge.parse("chunk", FoliaGridSize.FOUR));
        assertThrows(IllegalArgumentException.class, () -> FoliaGridSize.parse("16"));
        assertThrows(IllegalArgumentException.class, () -> FoliaGridSize.parse("16x16"));
    }

    @Test
    void autoUsesBatchedWorldDisplaysOnlyWhenTheAnnouncedPackMatches() {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var pack = mock(ResourcePack.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getServerResourcePack()).thenReturn(pack);
        when(server.getPluginManager()).thenReturn(manager);
        when(pack.getHash()).thenReturn("0".repeat(40), atlas.digest());
        var renderer = new FoliaRenderService(execution, mock(FoliaPlayerDirectory.class), logger);
        var origin = block(1, 2, 3);
        try {
            var failure = assertThrows(IllegalStateException.class, () -> renderer.initialize(plugin));
            assertTrue(failure.getMessage().contains("resource-pack-sha1"));
            verifyNoInteractions(manager);
            renderer.initialize(plugin);
            renderer.show(origin, plant(GRAIN, 0), null);
            renderer.show(block(2, 2, 3), plant(FLOWER, 5), null);
            assertEquals(1, callbacks.size());
            verify(logger, atLeastOnce()).info(eq("方块渲染"), anyString());
        } finally {
            renderer.close();
        }
        assertTrue(callbacks.getFirst().task().isCancelled());
        callbacks.getFirst().run();
        verify(world, never()).spawn(any(), eq(ItemDisplay.class),
                ArgumentMatchers.<Consumer<? super ItemDisplay>>any());
    }

    @ParameterizedTest
    @EnumSource(value = FoliaGridSize.class, names = {"WIDE", "DEEP"})
    void rectanglesAlignBothAxesAndKeepEveryLayerAtItsOwnSlot(FoliaGridSize size) {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, size,
                FoliaGridMerge.FIXED, output, execution, logger));
        int w = size.width();
        int d = size.depth();
        var target = new FoliaDisplayKey(new FoliaBlockPosition(worldId, -w, 65, -d), size, false);
        scene.show(block(-w, 65, -d), plant(GRAIN, 0), null);
        callbacks.removeFirst().run();
        var offset = anchors.get(target);
        assertEquals(-w + 0.5, offset.x());
        assertEquals(-d + 0.5, offset.z());
        assertTrue(offset.bounds() >= 2 * Math.max(w - 0.5, d - 0.5));
        assertTrue(offset.range() * 64 >= 32 + Math.hypot(w - 0.5, d - 0.5));
        for (int i = 0; i < w * d; i++) {
            scene.show(block(i % w - w, 65, i / w - d), plant(GRAIN, i % 8), null);
        }
        callbacks.removeFirst().run();
        assertEquals(Map.of(target, target), anchors);
        assertEquals(-w * 0.5, target.x());
        assertEquals(-d * 0.5, target.z());
        var image = sent.get(target);
        assertEquals("teaneko:render/grid_" + w + "x" + d, image.model().toString());
        assertEquals(64, image.slots().size());
        var edges = atlas.connections(atlas.resolve(SOIL, false, NONE));
        for (int i = 0; i < w * d; i++) {
            int mask = (i / w > 0 ? 1 : 0) | (i % w < w - 1 ? 2 : 0)
                    | (i / w < d - 1 ? 4 : 0) | (i % w > 0 ? 8 : 0);
            assertEquals(edges.get(mask).code(), image.slots().get(i));
            var form = new NamespacedKey("teaneko", "crops/wheat_seedling/" + i % 8);
            assertEquals(atlas.resolve(form, true, NONE).code(), image.slots().get(32 + i));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4})
    void mixedTilesKeepHolesAndOnlyPublishTheLastRevision(int width) {
        var shape = FoliaGridSize.parse(Integer.toString(width));
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, shape,
                FoliaGridMerge.FIXED, output, execution, logger));
        var first = block(-width, 65, -width);
        var last = block(-1, 65, -1);
        var group = key(-width, 65, -width, width, false);
        scene.show(first, plant(GRAIN, 0), null);
        scene.show(first, plant(GRAIN, 3), null);
        if (width > 1) {
            scene.show(last, plant(FLOWER, 7), null);
        }
        assertEquals(1, callbacks.size());
        assertTrue(sent.isEmpty());
        assertEquals(1, callbacks.getFirst().delay());
        callbacks.removeFirst().run();
        var initial = sent.get(group);
        assertEquals("teaneko:render/grid_" + width, initial.model().toString());
        int size = width * width;
        assertEquals(2 * size, initial.slots().size());
        var soilModel = atlas.resolve(SOIL, false, NONE);
        String expected = width == 2 ? atlas.connections(soilModel).get(FoliaGridModel.DIAGONAL).code()
                : soilModel.code();
        assertEquals(expected, initial.slots().getFirst());
        assertEquals(atlas.resolve(new NamespacedKey("teaneko", "crops/wheat_seedling/3"), true, NONE).code(),
                initial.slots().get(size));
        if (width > 1) {
            assertEquals("_", initial.slots().get(1));
            assertEquals("_", initial.slots().get(size + 1));
            assertEquals(atlas.resolve(new NamespacedKey("teaneko", "crops/dandelion_tuft/7"), true, NONE).code(),
                    initial.slots().getLast());
            scene.remove(last, soil);
            callbacks.removeFirst().run();
            assertEquals(soilModel.code(), sent.get(group).slots().getFirst());
            assertEquals("_", sent.get(group).slots().getLast());
            assertNotEquals("_", initial.slots().getLast());
        }
        scene.show(first, new FoliaBlockView(soil, SOIL, NONE, null), null);
        callbacks.removeFirst().run();
        assertEquals("_", sent.get(group).slots().get(size));
        assertNotEquals("_", sent.get(group).slots().getFirst());
        scene.remove(first, soil);
        callbacks.removeFirst().run();
        assertTrue(sent.isEmpty());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void onlyASharedOccupiedEdgeJoinsAndLosingItSplitsInEitherDirection(boolean vertical) {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.RECTANGLE, output, execution, logger));
        var first = block(2, 65, 2);
        var bridge = block(vertical ? 2 : 3, 65, vertical ? 3 : 2);
        var far = block(vertical ? 2 : 4, 65, vertical ? 4 : 2);
        var diagonal = block(3, 65, 3);
        var left = key(0, 65, 0, 4, false);
        var right = key(vertical ? 0 : 4, 65, vertical ? 4 : 0, 4, false);
        var shape = vertical ? FoliaGridSize.DEEP : FoliaGridSize.WIDE;
        var combined = new FoliaDisplayKey(left.origin(), shape, false);
        var view = plant(GRAIN, 1);
        scene.show(first, view, null);
        scene.show(far, plant(FLOWER, 6), null);
        scene.show(diagonal, view, null);
        callbacks.removeFirst().run();
        assertEquals(Set.of(left, right), sent.keySet());
        var before = Map.copyOf(sent);
        scene.show(bridge, view, null);
        callbacks.removeFirst().run();
        assertEquals(Set.of(combined), sent.keySet());
        var merged = sent.get(combined);
        assertEquals(8, merged.slots().stream().filter(code -> !code.equals("_")).count());
        assertEquals(before.get(right).slots().get(vertical ? 18 : 24),
                merged.slots().get(vertical ? 50 : 52));
        scene.remove(bridge, soil);
        scene.show(bridge, view, null);
        clearInvocations(output);
        callbacks.removeFirst().run();
        verify(output, never()).remove(any(), any());
        assertEquals(Map.of(combined, merged), sent);
        scene.remove(bridge, soil);
        callbacks.removeFirst().run();
        assertEquals(before, sent);
        for (var block : List.of(first, diagonal, far)) {
            scene.remove(block, soil);
        }
        callbacks.removeFirst().run();
        assertTrue(sent.isEmpty());
        assertTrue(anchors.isEmpty());
    }

    @ParameterizedTest
    @EnumSource(value = FoliaGridMerge.class, names = {"RECTANGLE", "SQUARE"})
    void repeatedEditsKeepOneCopyOfEachOccupiedCellAcrossAnEntireNegativeChunk(FoliaGridMerge mode) {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                mode, output, execution, logger));
        var blocks = new Block[256];
        var alive = new boolean[256];
        var expected = new String[256];
        var random = new Random(117);
        for (int i = 0; i < blocks.length; i++) {
            blocks[i] = block(i % 16 - 16, 65, i / 16 - 16);
            var stage = new NamespacedKey("teaneko", "crops/wheat_seedling/" + i % 8);
            expected[i] = atlas.resolve(stage, true, NONE).code();
        }
        for (int round = 0; round < 40; round++) {
            for (int i = 0; i < blocks.length; i++) {
                if (round != 0 && random.nextInt(8) != 0) {
                    continue;
                }
                alive[i] = !alive[i];
                if (alive[i]) {
                    scene.show(blocks[i], plant(GRAIN, i % 8), null);
                } else {
                    scene.remove(blocks[i], soil);
                }
            }
            assertEquals(1, callbacks.size());
            callbacks.removeFirst().run();
            if (round == 0) {
                assertEquals(mode == FoliaGridMerge.SQUARE ? 4 : 8, sent.size());
            }
            var covered = new boolean[256];
            sent.forEach((key, image) -> {
                var size = key.size();
                assertEquals(size.item(), image.model());
                assertEquals(size.area() * 2, image.slots().size());
                assertEquals(-1, key.origin().chunkX());
                assertEquals(-1, key.origin().chunkZ());
                assertTrue(key.origin().x() + size.width() <= 0);
                assertTrue(key.origin().z() + size.depth() <= 0);
                for (int cell = 0; cell < size.area(); cell++) {
                    int x = key.origin().x() + cell % size.width() + 16;
                    int z = key.origin().z() + cell / size.width() + 16;
                    int i = z * 16 + x;
                    assertEquals(alive[i], !image.slots().get(cell).equals("_"));
                    assertEquals(alive[i] ? expected[i] : "_", image.slots().get(size.area() + cell));
                    assertFalse(covered[i], "同一格不能由两个组合重复负责");
                    covered[i] = true;
                }
            });
            for (int i = 0; i < alive.length; i++) {
                assertTrue(!alive[i] || covered[i], "占用格缺失 " + i);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void squarePromotesTwoIndependentRectanglesAndRestoresASwingToTheNewOwner(boolean vertical) {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.SQUARE, output, execution, logger));
        var stem = block(7, 65, 7);
        var bridge = block(vertical ? 8 : 7, 65, vertical ? 7 : 8);
        var view = plant(GRAIN, 4);
        scene.show(stem, view, null);
        scene.show(block(vertical ? 7 : 8, 65, vertical ? 8 : 7), view, null);
        scene.show(block(vertical ? 9 : 7, 65, vertical ? 7 : 9), view, null);
        scene.show(block(vertical ? 9 : 8, 65, vertical ? 8 : 9), view, null);
        callbacks.removeFirst().run();
        var shape = vertical ? FoliaGridSize.DEEP : FoliaGridSize.WIDE;
        var origin = new FoliaBlockPosition(worldId, 4, 65, 4);
        var first = new FoliaDisplayKey(origin, shape, false);
        var second = new FoliaDisplayKey(
                new FoliaBlockPosition(worldId, vertical ? 8 : 4, 65, vertical ? 4 : 8), shape, false);
        var square = new FoliaDisplayKey(origin, FoliaGridSize.EIGHT, false);
        assertEquals(Set.of(first, second), sent.keySet());
        var before = sent.get(second);
        scene.show(bridge, view, null);
        callbacks.removeFirst().run();
        assertEquals(Set.of(square), sent.keySet());
        assertEquals(10, sent.get(square).slots().stream().filter(code -> !code.equals("_")).count());
        var top = key(7, 65, 7, 1, true);
        scene.show(stem, plant(GRAIN, 7), new FoliaViewSwing(0.2f, 4));
        callbacks.removeFirst().run();
        assertEquals(Set.of(square, top), sent.keySet());
        assertEquals("_", sent.get(square).slots().get(64 + 27));
        var phases = List.copyOf(callbacks);
        callbacks.clear();
        scene.remove(bridge, soil);
        callbacks.removeFirst().run();
        assertEquals(Set.of(first, second, top), sent.keySet());
        assertEquals(before, sent.get(second));
        phases.forEach(Callback::run);
        callbacks.removeFirst().run();
        assertEquals(Set.of(first, second), sent.keySet());
        var mature = atlas.resolve(new NamespacedKey("teaneko", "crops/wheat_seedling/7"), true, NONE);
        assertEquals(mature.code(), sent.get(first).slots().get(32 + 3 * shape.width() + 3));
        assertEquals(before, sent.get(second));
    }

    @Test
    void aLateAnimationCannotUndoAReplantInAMergedSquare() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.SQUARE, output, execution, logger));
        var stem = block(4, 65, 4);
        var moving = plant(GRAIN, 7);
        scene.show(stem, moving, new FoliaViewSwing(0.2f, 4));
        callbacks.removeFirst().run();
        var late = List.copyOf(callbacks);
        callbacks.clear();
        for (int i = 0; i < 3; i++) {
            scene.show(block(3 + i % 2, 65, 3 + i / 2), plant(GRAIN, 2), null);
        }
        callbacks.removeFirst().run();
        var merged = key(0, 65, 0, 8, false);
        assertEquals(Set.of(merged, key(4, 65, 4, 1, true)), sent.keySet());
        var replanted = new FoliaBlockView(UUID.randomUUID(), SOIL, NONE,
                new FoliaBlockView.Detail(UUID.randomUUID(), FLOWER, 0, NONE));
        scene.show(stem, replanted, null);
        scene.remove(stem, soil);
        callbacks.removeFirst().run();
        late.forEach(Callback::run);
        assertTrue(callbacks.isEmpty());
        assertEquals(Set.of(merged), sent.keySet());
        var replacement = atlas.resolve(new NamespacedKey("teaneko", "crops/dandelion_tuft/0"), true, NONE);
        assertEquals(replacement.code(), sent.get(merged).slots().get(64 + 36));
    }

    @Test
    void shiftedPairsStayInOneLayerAndSurviveCompetingCandidates() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.RECTANGLE, output, execution, logger));
        var view = plant(GRAIN, 3);
        var west = block(-9, 65, 3);
        var east = block(-8, 65, 3);
        var south = block(-9, 65, 4);
        var westKey = key(-12, 65, 0, 4, false);
        var eastKey = key(-8, 65, 0, 4, false);
        var vertical = new FoliaDisplayKey(westKey.origin(), FoliaGridSize.DEEP, false);
        scene.show(south, view, null);
        scene.show(west, view, null);
        callbacks.removeFirst().run();
        assertEquals(Set.of(vertical), sent.keySet());
        scene.show(east, view, null);
        callbacks.removeFirst().run();
        assertEquals(Set.of(vertical, eastKey), sent.keySet());
        scene.remove(south, soil);
        callbacks.removeFirst().run();
        var horizontal = new FoliaDisplayKey(westKey.origin(), FoliaGridSize.WIDE, false);
        assertEquals(Set.of(horizontal), sent.keySet());
        scene.show(block(-9, 66, 3), view, null);
        scene.show(block(15, 65, 3), view, null);
        scene.show(block(16, 65, 3), view, null);
        crossings.forEach(Callback::run);
        callbacks.forEach(Callback::run);
        assertEquals(Set.of(horizontal, key(-12, 66, 0, 4, false), key(12, 65, 0, 4, false),
                key(16, 65, 0, 4, false)), sent.keySet());
    }

    @Test
    void boundariesAndRackHeightAreSeparateAndOldInstancesCannotEraseNewOnes() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var west = block(-1, 65, 0);
        var east = block(0, 65, 0);
        var above = block(0, 66, 0);
        var rack = new FoliaBlockView(UUID.randomUUID(), RACK, NONE, null);
        scene.show(west, plant(GRAIN, 1), null);
        scene.show(east, new FoliaBlockView(soil, SOIL, NONE, null), null);
        scene.show(above, rack, null);
        scene.remove(above, soil);
        assertEquals(2, callbacks.size());
        assertEquals(1, crossings.size());
        crossings.removeFirst().run();
        callbacks.forEach(Callback::run);
        callbacks.clear();
        assertEquals(3, sent.size());
        var tiles = atlas.connections(atlas.resolve(SOIL, false, NONE));
        assertEquals(tiles.get(FoliaGridModel.EAST).code(), sent.get(key(-4, 65, 0, 4, false)).slots().get(3));
        assertEquals(tiles.get(FoliaGridModel.WEST).code(), sent.get(key(0, 65, 0, 4, false)).slots().getFirst());
        assertEquals(atlas.resolve(RACK, false, NONE).code(), sent.get(key(0, 66, 0, 4, false)).slots().getFirst());
        scene.remove(above, rack.instance());
        callbacks.removeFirst().run();
        assertEquals(2, sent.size());
        assertTrue(sent.containsKey(key(0, 65, 0, 4, false)));
    }

    @Test
    void aStackOverAnotherMemberMovesOnlyTheSharedLightSampleAndNeverJoinsWorlds() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.SQUARE, output, execution, logger));
        var view = new FoliaBlockView(soil, RACK, NONE, null);
        for (int i = 0; i < 4; i++) {
            scene.show(block(3 + i % 2, 65, 3 + i / 2), view, null);
        }
        var other = mock(World.class);
        var otherId = UUID.randomUUID();
        when(other.getUID()).thenReturn(otherId);
        when(other.getMaxHeight()).thenReturn(320);
        var independent = block(4, 65, 4);
        when(independent.getWorld()).thenReturn(other);
        when(other.getBlockAt(anyInt(), anyInt(), anyInt())).thenReturn(independent);
        scene.show(independent, view, null);
        callbacks.forEach(Callback::run);
        callbacks.clear();
        var square = key(0, 65, 0, 8, false);
        var foreign = new FoliaDisplayKey(new FoliaBlockPosition(otherId, 4, 65, 4), FoliaGridSize.FOUR, false);
        assertEquals(Set.of(square, foreign), sent.keySet());
        var initial = Map.copyOf(sent);
        assertEquals(square, anchors.get(square));
        var above = block(4, 66, 4);
        var stone = above.getBlockData();
        when(stone.isOccluding()).thenReturn(true);
        when(stone.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        when(world.getBlockAt(4, 66, 4)).thenReturn(above);
        scene.show(above, view, null);
        callbacks.removeFirst().run();
        assertEquals(Set.of(square, foreign, key(4, 66, 4, 4, false)), sent.keySet());
        assertEquals(initial.get(foreign), sent.get(foreign));
        assertEquals(initial.get(square), sent.get(square));
        var anchor = anchors.get(square);
        assertNotEquals(square, anchor);
        assertEquals(square.x(), anchor.x() + sent.get(square).matrix(anchor).m30());
        assertEquals(square.z(), anchor.z() + sent.get(square).matrix(anchor).m32());
    }

    @Test
    void coveredGridCenterAndEmptySlotsCannotChangeTheWorldPoseOrLeaveAnOldDisplay() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var corner = block(-16, 65, -4);
        var center = block(-14, 65, -2);
        var covered = mock(Block.class);
        var stone = mock(BlockData.class);
        when(stone.isOccluding()).thenReturn(true);
        when(stone.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        when(covered.getBlockData()).thenReturn(stone);
        when(world.getBlockAt(-14, 66, -2)).thenReturn(covered);
        var view = new FoliaBlockView(soil, RACK, NONE, null);
        var group = key(-16, 65, -4, 4, false);
        scene.show(corner, view, null);
        scene.show(center, view, null);
        callbacks.removeFirst().run();
        var shifted = anchors.get(group);
        assertEquals(-15.5, shifted.x());
        assertEquals(-3.5, shifted.z());
        assertEquals(group.x(), shifted.x() + sent.get(group).matrix(shifted).m30());
        assertEquals(group.z(), shifted.z() + sent.get(group).matrix(shifted).m32());
        assertTrue(shifted.range() > group.range());
        assertTrue(shifted.bounds() >= 7);
        // 镂空载体虽然声明可遮挡，但取光高度没有完整的实心表面。
        when(stone.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(false);
        scene.show(center, view, null);
        callbacks.removeFirst().run();
        assertEquals(group, anchors.get(group));

        var above = block(-14, 66, -2);
        when(above.getBlockData()).thenReturn(stone);
        when(stone.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        scene.show(above, view, null);
        callbacks.removeFirst().run();
        assertEquals(shifted, anchors.get(group));
        scene.remove(above, soil);
        scene.remove(center, soil);
        callbacks.removeFirst().run();
        assertEquals(shifted, anchors.get(group));
        scene.remove(corner, soil);
        callbacks.removeFirst().run();
        assertTrue(anchors.isEmpty());
    }

    @Test
    void removingOrReplacingTheMiddleOfAStackLeavesBothNeighborsIntact() {
        var body = new NamespacedKey("fixture", "body");
        var light = new NamespacedKey("fixture", "indicator");
        var models = mock(FoliaDisplayAtlas.class);
        for (var face : FoliaViewRotation.values()) {
            var image = new FoliaDisplayImage(body, Material.PAPER, 0, face, 0, 0, List.of());
            when(models.resolve(body, false, face)).thenReturn(
                    new FoliaDisplayAtlas.Entry(face.name(), image, face.ordinal(), Role.NORMAL));
        }
        var lamp = new FoliaDisplayImage(light, Material.PAPER, 0.25f, NONE, 0, 0, List.of());
        when(models.resolve(light, true, NONE)).thenReturn(new FoliaDisplayAtlas.Entry("on", lamp, 4, Role.NORMAL));
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(models, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var middle = block(-16, 0, -17);
        for (int y = -1; y <= 1; y++) {
            var view = new FoliaBlockView(y == 0 ? soil : UUID.randomUUID(), body,
                    FoliaViewRotation.values()[y + 1], new FoliaBlockView.Detail(UUID.randomUUID(), light, null, NONE));
            scene.show(y == 0 ? middle : block(-16, y, -17), view, null);
        }
        assertEquals(1, callbacks.size());
        callbacks.removeFirst().run();
        assertEquals(3, sent.size());
        var lower = key(-16, -1, -20, 4, false);
        var current = key(-16, 0, -20, 4, false);
        var upper = key(-16, 1, -20, 4, false);
        var before = Map.copyOf(sent);
        assertEquals("LEFT", sent.get(current).slots().get(12));
        assertEquals("on", sent.get(current).slots().get(28));
        scene.remove(middle, soil);
        var replaced = new FoliaBlockView(UUID.randomUUID(), body, FoliaViewRotation.RIGHT, null);
        scene.show(middle, replaced, null);
        scene.remove(middle, soil);
        assertEquals(1, callbacks.size());
        callbacks.removeFirst().run();
        assertEquals("RIGHT", sent.get(current).slots().get(12));
        assertEquals("_", sent.get(current).slots().get(28));
        scene.remove(middle, replaced.instance());
        callbacks.removeFirst().run();
        assertEquals(2, sent.size());
        assertSame(before.get(lower), sent.get(lower));
        assertSame(before.get(upper), sent.get(upper));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 1, 2, 4})
    void perimeterMatchesAllSixteenShapesAndHolesInAnyBackend(int width) {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas,
                width == 0 ? null : FoliaGridSize.parse(Integer.toString(width)), FoliaGridMerge.FIXED,
                output, execution, logger));
        var center = block(8, 65, 8);
        var sides = List.of(block(8, 65, 7), block(9, 65, 8), block(8, 65, 9), block(7, 65, 8));
        var body = new FoliaBlockView(soil, SOIL, NONE, null);
        var tiles = atlas.connections(atlas.resolve(SOIL, false, NONE));
        int span = Math.max(1, width);
        var group = key(8, 65, 8, span, false);
        scene.show(center, body, null);
        // 同一列更高一格也有相同外观，不参与当前层的边框判断。
        scene.show(block(8, 66, 8), body, null);
        for (int mask = 0; mask < 16; mask++) {
            for (int i = 0; i < sides.size(); i++) {
                if ((mask & (1 << i)) == 0) {
                    scene.remove(sides.get(i), soil);
                } else {
                    scene.show(sides.get(i), body, null);
                }
            }
            assertTrue(callbacks.size() <= 1);
            callbacks.forEach(Callback::run);
            callbacks.clear();
            if (width == 0) {
                assertEquals(tiles.get(mask).image(), sent.get(group));
            } else {
                assertEquals(tiles.get(mask).code(), sent.get(group).slots().getFirst());
                assertEquals(tiles.getFirst().code(), sent.get(key(8, 66, 8, span, false)).slots().getFirst());
            }
        }
        scene.remove(center, soil);
        callbacks.forEach(Callback::run);
        if (span == 1) {
            assertFalse(sent.containsKey(group));
        } else {
            assertEquals("_", sent.get(group).slots().getFirst());
        }
    }

    @ParameterizedTest
    @CsvSource({"2, false", "4, false", "2, true", "4, true"})
    void irregularFootprintsKeepHolesAndCornersThroughEditsInFourChunks(int width, boolean frame) {
        var model = frame ? RACK : SOIL;
        var shape = FoliaGridSize.parse(Integer.toString(width));
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, shape,
                FoliaGridMerge.FIXED, output, execution, logger));
        var ring = List.of(
                "###.....",
                "#.####.#",
                "###..##.",
                "..#..#..",
                ".######.",
                "#...#..#",
                "....#...",
                "#...####");
        var cut = List.of(
                ".##.....",
                "#.##...#",
                "###..##.",
                "..#..#..",
                ".#....#.",
                "#...#...",
                "....#...",
                "#...####");
        var empty = Collections.nCopies(8, "........");
        var placed = new HashMap<FoliaBlockPosition, FoliaBlockView>();
        var order = new ArrayList<FoliaBlockPosition>();
        for (int i = 0; i < 64; i++) {
            order.add(new FoliaBlockPosition(worldId, i % 8 - 4, 65, i / 8 - 4));
        }
        var random = new Random(422);
        for (var layout : List.of(ring, cut, ring, empty)) {
            Collections.shuffle(order, random);
            for (var position : order) {
                var current = placed.get(position);
                boolean present = layout.get(position.z() + 4).charAt(position.x() + 4) == '#';
                if (present && current == null) {
                    var view = new FoliaBlockView(UUID.randomUUID(), model, NONE, null);
                    placed.put(position, view);
                    scene.show(block(position.x(), 65, position.z()), view, null);
                } else if (!present && current != null) {
                    placed.remove(position);
                    scene.remove(block(position.x(), 65, position.z()), current.instance());
                }
            }
            // 边界消息到达前可以先提交本地批次。两种次序都应收敛到相同的轮廓。
            if (layout == cut) {
                callbacks.forEach(Callback::run);
                callbacks.clear();
            }
            crossings.reversed().forEach(Callback::run);
            crossings.clear();
            callbacks.forEach(Callback::run);
            callbacks.clear();
            assertFootprint(layout, width, model);
        }
        assertTrue(sent.isEmpty());
    }

    /** 直接从玩家摆放图读取邻接关系，独立核对每一个输出槽位和省略的空网格。 */
    private void assertFootprint(List<String> layout, int width, NamespacedKey model) {
        var tiles = atlas.connections(atlas.resolve(model, false, NONE));
        assertEquals(model.equals(RACK) ? 256 : 17, tiles.size());
        String blank = "..........";
        var padded = new ArrayList<String>();
        padded.add(blank);
        layout.forEach(row -> padded.add("." + row + "."));
        padded.add(blank);
        for (int z = 0; z < 8; z++) {
            for (int x = 0; x < 8; x++) {
                String code = "_";
                if (layout.get(z).charAt(x) == '#') {
                    var north = padded.get(z).substring(x, x + 3);
                    var middle = padded.get(z + 1).substring(x, x + 3);
                    var south = padded.get(z + 2).substring(x, x + 3);
                    int mask = (north.charAt(1) == '#' ? 1 : 0) | (middle.charAt(2) == '#' ? 2 : 0)
                            | (south.charAt(1) == '#' ? 4 : 0) | (middle.charAt(0) == '#' ? 8 : 0);
                    if (model.equals(RACK)) {
                        mask |= (north.charAt(2) == '#' ? 16 : 0) | (south.charAt(2) == '#' ? 32 : 0)
                                | (south.charAt(0) == '#' ? 64 : 0) | (north.charAt(0) == '#' ? 128 : 0);
                    } else if (mask == 0 && (north.contains("#") || south.contains("#"))) {
                        mask = 16;
                    }
                    code = tiles.get(mask).code();
                }
                var image = sent.get(key(x - x % width - 4, 65, z - z % width - 4, width, false));
                String actual = image == null ? "_" : image.slots().get(z % width * width + x % width);
                assertEquals(code, actual, "平面位置 " + x + "，" + z);
            }
        }
    }

    @Test
    void twoLoadedChunksOwnedByOneRegionPublishTheCorrectBorderOnTheFirstTurn() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var west = block(-1, 65, 0);
        var east = block(0, 65, 0);
        ticks.when(() -> Bukkit.isOwnedByCurrentRegion(world, -1, 0)).thenReturn(true);
        var position = FoliaBlockPosition.capture(west);
        when(execution.visitLoadedBlock(eq(world), eq(position), any())).thenAnswer(call -> {
            Consumer<Block> refresh = call.getArgument(2);
            refresh.accept(west);
            return true;
        });
        var view = new FoliaBlockView(soil, SOIL, NONE, null);
        scene.show(west, view, null);
        scene.show(east, view, null);
        assertTrue(crossings.isEmpty());
        assertEquals(2, callbacks.size());
        callbacks.forEach(Callback::run);
        var tiles = atlas.connections(atlas.resolve(SOIL, false, NONE));
        assertEquals(tiles.get(FoliaGridModel.EAST).code(), sent.get(key(-4, 65, 0, 4, false)).slots().get(3));
        assertEquals(tiles.get(FoliaGridModel.WEST).code(), sent.get(key(0, 65, 0, 4, false)).slots().getFirst());
    }

    @Test
    void unloadingAtTheNegativeBoundaryRecomputesOnlyLiveTiles() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var left = block(-1, 65, -1);
        var right = block(0, 65, -1);
        var view = new FoliaBlockView(soil, SOIL, NONE, null);
        var target = key(-4, 65, -4, 4, false);
        var tiles = atlas.connections(atlas.resolve(SOIL, false, NONE));
        scene.show(left, view, null);
        scene.show(right, view, null);
        scene.show(block(0, 65, -2), view, null);
        assertEquals(1, crossings.size());
        crossings.removeFirst().run();
        callbacks.forEach(Callback::run);
        callbacks.clear();
        assertEquals(tiles.get(FoliaGridModel.EAST).code(), sent.get(target).slots().get(15));
        var unload = mock(ChunkUnloadEvent.class);
        var neighbor = mock(Chunk.class);
        when(neighbor.getWorld()).thenReturn(world);
        when(neighbor.getZ()).thenReturn(-1);
        when(unload.getChunk()).thenReturn(neighbor);
        scene.onUnload(unload);
        assertEquals(1, crossings.size());
        crossings.removeFirst().run();
        callbacks.removeFirst().run();
        assertEquals(tiles.getFirst().code(), sent.get(target).slots().get(15));

        scene.show(right, view, null);
        var stale = crossings.removeFirst();
        scene.remove(left, soil);
        assertTrue(stale.task().isCancelled());
        scene.show(left, new FoliaBlockView(UUID.randomUUID(), RACK, NONE, null), null);
        stale.run();
        callbacks.forEach(Callback::run);
        assertEquals(atlas.resolve(RACK, false, NONE).code(), sent.get(target).slots().get(15));
    }

    @Test
    void simultaneousSwingsShareTurnsAndFinishAgainstTheCurrentBorder() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var one = block(2, 65, 2);
        var two = block(3, 65, 2);
        var group = key(0, 65, 0, 4, false);
        var swing = new FoliaViewSwing(0.22f, 4);
        scene.show(one, plant(GRAIN, 7), swing);
        scene.show(two, plant(FLOWER, 7), swing);
        assertEquals(List.of(1L, 2L, 6L, 10L, 14L), callbacks.stream().map(Callback::delay).toList());
        callbacks.removeFirst().run();
        var phases = List.copyOf(callbacks);
        callbacks.clear();
        clearInvocations(output);
        phases.getFirst().run();
        verify(output).commit(any(), eq(new FoliaViewChunk(worldId, 0, 0)), eq(Set.of()),
                argThat(images -> images.keySet().equals(Set.of(key(2, 65, 2, 1, true), key(3, 65, 2, 1, true)))));
        scene.remove(two, soil);
        callbacks.removeFirst().run();
        assertTrue(phases.stream().noneMatch(phase -> phase.task().isCancelled()));
        phases.subList(1, phases.size()).forEach(Callback::run);
        callbacks.removeFirst().run();
        assertEquals(atlas.resolve(SOIL, false, NONE).code(), sent.get(group).slots().get(10));
        assertNotEquals("_", sent.get(group).slots().get(26));
        assertEquals("_", sent.get(group).slots().get(27));
        assertEquals(1, sent.size());
    }

    @Test
    void schedulingFailureRestoresThePartInTheSamePendingGrid() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.TWO,
                FoliaGridMerge.FIXED, output, execution, logger));
        var origin = block(0, 65, 0);
        var failure = new IllegalStateException("区域拒绝调度");
        doReturn(CompletableFuture.failedFuture(failure))
                .when(execution).runAtBlockLater(eq(origin), eq(6L), any());
        scene.show(origin, plant(GRAIN, 7), new FoliaViewSwing(0.22f, 4));
        assertEquals(2, callbacks.size());
        assertTrue(callbacks.getLast().task().isCancelled());
        callbacks.forEach(Callback::run);
        var group = key(0, 65, 0, 2, false);
        assertEquals(1, sent.size());
        assertNotEquals("_", sent.get(group).slots().get(4));
        verify(logger).warn(eq("方块渲染"), contains("摆动调度失败"), same(failure));
    }

    @Test
    void explicitRefreshAfterACancelledEndCannotLeaveTheTemporaryDisplay() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.TWO,
                FoliaGridMerge.FIXED, output, execution, logger));
        var origin = block(0, 65, 0);
        var view = plant(GRAIN, 7);
        scene.show(origin, view, new FoliaViewSwing(0.22f, 4));
        callbacks.removeFirst().run();
        assertEquals(2, sent.size());
        callbacks.removeLast().task().cancel(false);
        scene.show(origin, view, null);
        callbacks.forEach(Callback::run);
        assertEquals(1, sent.size());
        assertNotEquals("_", sent.get(key(0, 65, 0, 2, false)).slots().get(4));
    }

    @Test
    void swingingOnlyTemporarilyReplacesOneTopAndRejoinsTheLatestGrid() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.TWO,
                FoliaGridMerge.FIXED, output, execution, logger));
        var origin = block(0, 65, 0);
        var other = block(1, 65, 0);
        var group = key(0, 65, 0, 2, false);
        var moving = key(0, 65, 0, 1, true);
        var mature = plant(GRAIN, 7);
        scene.show(origin, mature, new FoliaViewSwing(0.22f, 4));
        scene.show(origin, mature, new FoliaViewSwing(0.22f, 4));
        scene.show(other, plant(FLOWER, 1), null);
        callbacks.removeFirst().run();
        assertEquals("_", sent.get(group).slots().get(4));
        assertNotEquals("_", sent.get(group).slots().get(5));
        assertEquals(2, sent.size());
        var turns = List.copyOf(callbacks);
        callbacks.clear();
        turns.getFirst().run();
        assertNotEquals(0, sent.get(moving).angle());
        assertEquals(0, sent.get(group).angle());
        scene.show(other, plant(FLOWER, 5), null);
        callbacks.removeFirst().run();
        var neighbor = sent.get(group).slots().get(5);
        assertNotEquals(0, sent.get(moving).angle());
        turns.subList(1, turns.size()).forEach(Callback::run);
        callbacks.removeFirst().run();
        assertFalse(sent.containsKey(moving));
        assertNotEquals("_", sent.get(group).slots().get(4));
        assertEquals(neighbor, sent.get(group).slots().get(5));
    }

    @Test
    void fastReloadRetiresOnlyOurUntrackedWorldDisplays() {
        var first = mock(ItemDisplay.class);
        var restored = mock(ItemDisplay.class);
        var foreign = mock(ItemDisplay.class);
        var data = mock(PersistentDataContainer.class);
        var tags = new HashMap<NamespacedKey, String>();
        doAnswer(call -> tags.put(call.getArgument(0), call.getArgument(2)))
                .when(data).set(any(), eq(PersistentDataType.STRING), anyString());
        when(data.get(any(), eq(PersistentDataType.STRING))).thenAnswer(call -> tags.get(call.getArgument(0)));
        for (var display : List.of(first, restored, foreign)) {
            when(display.getUniqueId()).thenReturn(UUID.randomUUID());
            when(display.getPersistentDataContainer()).thenReturn(
                    display == foreign ? mock(PersistentDataContainer.class) : data);
            ticks.when(() -> Bukkit.isOwnedByCurrentRegion(display)).thenReturn(true);
        }
        var created = List.of(first, restored).iterator();
        when(world.spawn(any(), eq(ItemDisplay.class), ArgumentMatchers.<Consumer<? super ItemDisplay>>any()))
                .thenAnswer(call -> {
                    var display = created.next();
                    call.<Consumer<? super ItemDisplay>>getArgument(2).accept(display);
                    return display;
                });
        var load = mock(EntitiesLoadEvent.class);
        var chunk = mock(Chunk.class);
        when(chunk.getWorld()).thenReturn(world);
        when(load.getChunk()).thenReturn(chunk);
        when(load.getEntities()).thenReturn(List.of(first, restored, foreign));
        var origin = block(1, 65, 1);
        var key = key(0, 65, 0, 8, false);
        var image = mock(FoliaDisplayImage.class);
        try (var displays = new FoliaWorldDisplays(null)) {
            displays.put(origin, key, image);
            displays.unload(FoliaViewChunk.of(key.origin()));
            displays.put(origin, key, image);
            displays.onLoad(load);
            verify(first).remove();
            verify(restored, never()).remove();
            verify(foreign, never()).remove();
        }
    }

    @Test
    void unloadingWithAPendingPromotionCannotReplaceTheReloadedChunk() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.SQUARE, output, execution, logger));
        var first = block(3, 65, 3);
        var plant = plant(GRAIN, 2);
        scene.show(first, plant, null);
        scene.show(block(4, 65, 3), plant, null);
        callbacks.removeFirst().run();
        assertEquals(FoliaGridSize.WIDE, sent.keySet().iterator().next().size());

        scene.show(block(3, 65, 4), plant, null);
        scene.show(block(4, 65, 4), plant, null);
        var pending = callbacks.removeFirst();
        var unload = mock(ChunkUnloadEvent.class);
        var chunk = mock(Chunk.class);
        when(unload.getChunk()).thenReturn(chunk);
        when(chunk.getWorld()).thenReturn(world);
        scene.onUnload(unload);
        assertTrue(pending.task().isCancelled());
        assertTrue(sent.isEmpty());

        scene.show(first, plant(FLOWER, 1), null);
        callbacks.removeFirst().run();
        var reloaded = Map.copyOf(sent);
        assertEquals(Set.of(key(0, 65, 0, 4, false)), reloaded.keySet());
        pending.run();
        assertEquals(reloaded, sent);
        assertEquals(reloaded.keySet(), anchors.keySet());
    }

    @Test
    void replantAndUnloadRetireEvenLateCallbacks() {
        scene = new FoliaRenderScene(new FoliaVanillaRenderer(atlas, FoliaGridSize.FOUR,
                FoliaGridMerge.FIXED, output, execution, logger));
        var block = block(0, 65, 0);
        scene.show(block, plant(GRAIN, 7), new FoliaViewSwing(0.22f, 4));
        callbacks.removeFirst().run();
        var old = List.copyOf(callbacks);
        callbacks.clear();
        scene.show(block, plant(FLOWER, 0), null);
        assertTrue(old.stream().allMatch(callback -> callback.task().isCancelled()));
        callbacks.removeFirst().run();
        var latest = Map.copyOf(sent);
        assertEquals(1, latest.size());
        old.forEach(Callback::run);
        assertEquals(latest, sent);

        scene.show(block, plant(GRAIN, 7), new FoliaViewSwing(0.22f, 4));
        var unload = mock(ChunkUnloadEvent.class);
        var chunk = mock(Chunk.class);
        when(unload.getChunk()).thenReturn(chunk);
        when(chunk.getWorld()).thenReturn(world);
        scene.onUnload(unload);
        verify(output).unload(new FoliaViewChunk(worldId, 0, 0));
        assertTrue(callbacks.stream().allMatch(callback -> callback.task().isCancelled()));
        callbacks.forEach(Callback::run);
        assertTrue(sent.isEmpty());
        assertTrue(anchors.isEmpty());
    }

    @Test
    void unregisteredOrMissingStagesNeverTurnIntoAnEmptyCell() {
        assertThrows(IllegalArgumentException.class, () -> atlas.resolve(SOIL, false, LEFT));
        assertThrows(IllegalArgumentException.class,
                () -> atlas.resolve(new NamespacedKey("teaneko", "crops/wheat_seedling/8"), true, NONE));
        assertThrows(IllegalArgumentException.class, () -> FoliaGridSize.parse("3"));
    }
}
