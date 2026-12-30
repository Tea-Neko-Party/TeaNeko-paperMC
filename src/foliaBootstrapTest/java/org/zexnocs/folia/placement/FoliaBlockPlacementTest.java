package org.zexnocs.folia.placement;

import ca.spottedleaf.moonrise.common.util.TickThread;
import io.papermc.paper.configuration.WorldConfiguration;
import io.papermc.paper.threadedregions.RegionizedWorldData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerChunkCache;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.PlayerEquipment;
import net.minecraft.world.flag.FeatureFlags;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemCooldowns;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.border.WorldBorder;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.block.CraftBlockState;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.persistence.CraftPersistentDataTypeRegistry;
import org.bukkit.craftbukkit.persistence.DirtyCraftPersistentDataContainer;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.folia.storage.FoliaTestRegistries;
import org.zexnocs.folia.storage.FoliaTestWeaver;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementCost;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementEvents;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.same;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

/**
 * 从引导服务入口使用原版方块实现和命中上下文，替代在线世界与原生栈的最终使用。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
@Isolated
final class FoliaBlockPlacementTest {
    private final IFoliaBlockPlacement bridge = ServiceLoader.load(IFoliaBlockPlacement.class)
            .findFirst().orElseThrow();
    private final ServerLevel level = mock(ServerLevel.class);
    private final ServerPlayer handle = mock(ServerPlayer.class);
    private final CraftPlayer player = mock(CraftPlayer.class);
    private final Block support = mock(Block.class);
    private final CraftWorld world = mock(CraftWorld.class);
    private final BlockPos base = new BlockPos(-1, 64, 0);
    private final BlockPos target = base.east();
    private final Vector hit = new Vector(1, 0.25, 0.75);

    @BeforeAll
    static void bootstrap() throws Throwable {
        assertNotNull(FoliaTestRegistries.REGISTRIES);
        FoliaTestWeaver.transform(Map.of("net.minecraft.world.item.BlockItem", "FoliaBlockItemMixin",
                "net.minecraft.world.item.ItemStack", "FoliaPlacementStackMixin",
                "net.minecraft.world.item.SolidBucketItem", "FoliaSolidBucketPlacementMixin",
                "org.bukkit.craftbukkit.event.CraftEventFactory", "FoliaPlacementEventMixin"));
    }

    /** 复载后仅依赖新容器读出的原标，清标即时解除。直接写区块时不经世界重新取块。 */
    @Test
    void refillProtectionFollowsTheLoadedChunkMarkerUntilErasure() throws IOException {
        var chunk = mock(LevelChunk.class);
        var data = new DirtyCraftPersistentDataContainer(new CraftPersistentDataTypeRegistry());
        chunk.persistentDataContainer = data;
        var field = new NamespacedKey("test", "site");
        var key = FoliaRefillGuard.keyAt(field, base.getX(), base.getY(), base.getZ());
        new FoliaRefillGuard(field, "retired|").register();
        data.set(key, PersistentDataType.STRING, "retired|1");
        try (var threads = mockStatic(TickThread.class)) {
            threads.when(() -> TickThread.isTickThreadFor(level, base)).thenReturn(true);
            threads.when(() -> TickThread.isTickThreadFor(level, target)).thenReturn(true);
            assertTrue(FoliaNativeRemoval.protectedAt(level, base, chunk));
            assertFalse(FoliaNativeRemoval.blocksChange(level, base, chunk, Blocks.AIR.defaultBlockState()));
            verify(level, never()).getChunkIfLoadedImmediately(-1, 0);
            var reloaded = mock(LevelChunk.class);
            reloaded.persistentDataContainer = new DirtyCraftPersistentDataContainer(new CraftPersistentDataTypeRegistry());
            reloaded.persistentDataContainer.readFromBytes(data.serializeToBytes(), true);
            when(level.getChunkIfLoadedImmediately(-1, 0)).thenReturn(reloaded);
            assertTrue(FoliaNativeRemoval.protectedAt(level, base, null));
            assertFalse(FoliaNativeRemoval.protectedAt(level, target, null));
            reloaded.persistentDataContainer.remove(key);
            assertFalse(FoliaNativeRemoval.protectedAt(level, base, null));
        }
    }

    /** 清空和恢复都须绑定同一待办。普通破坏、直接写区块和物理回调不能借用本次上格许可。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void pairedMarkerAllowsOnlyOneExactUpperWrite(boolean clearing) {
        var chunk = mock(LevelChunk.class);
        var data = new DirtyCraftPersistentDataContainer(new CraftPersistentDataTypeRegistry());
        chunk.persistentDataContainer = data;
        when(level.getChunkIfLoadedImmediately(-1, 0)).thenReturn(chunk);
        var field = new NamespacedKey("test", "pair");
        var key = FoliaRefillGuard.keyAt(field, base.getX(), base.getY(), base.getZ());
        var guard = new FoliaRefillGuard(field, "pair|", true);
        guard.register();
        data.set(key, PersistentDataType.STRING, "pair|1");
        var top = base.above();
        var upper = mock(Block.class);
        var exposed = mock(Chunk.class);
        when(world.isChunkLoaded(-1, 0)).thenReturn(true);
        when(upper.getWorld()).thenReturn(world);
        when(upper.getX()).thenReturn(top.getX());
        when(upper.getY()).thenReturn(top.getY());
        when(upper.getZ()).thenReturn(top.getZ());
        when(upper.getChunk()).thenReturn(exposed);
        when(exposed.getPersistentDataContainer()).thenReturn(data);
        var air = Blocks.AIR.defaultBlockState();
        var light = Blocks.LIGHT.defaultBlockState();
        var state = clearing ? air : light;
        var expected = state.asBlockData();
        when(upper.getBlockData()).thenReturn(expected);
        doAnswer(call -> {
            assertTrue(FoliaNativeRemoval.protectedAir(level, top));
            assertTrue(FoliaNativeRemoval.blocksChange(level, base, null, state));
            assertTrue(FoliaNativeRemoval.blocksChange(level, top, chunk, state));
            assertTrue(FoliaNativeRemoval.blocksChange(level, top, null, clearing ? light : air));
            assertFalse(FoliaNativeRemoval.blocksChange(level, top, null, state));
            assertTrue(FoliaNativeRemoval.blocksChange(level, top, null, state));
            assertFalse(FoliaNativeRemoval.blocksChange(level, top, chunk, state));
            assertTrue(FoliaNativeRemoval.blocksChange(level, top, chunk, state));
            return null;
        }).when(upper).setBlockData(expected, false);
        try (var threads = mockStatic(TickThread.class); var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, -1, 0)).thenReturn(true);
            for (var pos : List.of(base, top, top.above())) {
                threads.when(() -> TickThread.isTickThreadFor(level, pos)).thenReturn(true);
            }
            assertTrue(FoliaNativeRemoval.blocksChange(level, base, null, air));
            assertTrue(FoliaNativeRemoval.blocksChange(level, top, chunk, light));
            assertFalse(FoliaNativeRemoval.protectedAir(level, top.above()));
            assertThrows(IllegalStateException.class, () -> guard.replaceUpper(upper, "pair|2", expected));
            guard.replaceUpper(upper, "pair|1", expected);
            verify(upper).setBlockData(expected, false);
            assertTrue(FoliaNativeRemoval.blocksChange(level, top, null, state));
            data.remove(key);
            assertFalse(FoliaNativeRemoval.protectedAir(level, base));
            assertFalse(FoliaNativeRemoval.blocksChange(level, top, chunk, state));
        }
    }

    @BeforeEach
    void equip() {
        when(player.getHandle()).thenReturn(handle);
        when(player.isValid()).thenReturn(true);
        when(player.isConnected()).thenReturn(true);
        when(handle.getUUID()).thenReturn(UUID.randomUUID());
        when(handle.mayBuild()).thenReturn(true);
        when(handle.gameMode()).thenReturn(GameType.SURVIVAL);
        when(handle.level()).thenReturn(level);
        when(handle.getCooldowns()).thenReturn(mock(ItemCooldowns.class));
        var inventory = mock(Inventory.class);
        var main = new ItemStack(Items.STICK);
        when(handle.getInventory()).thenReturn(inventory);
        when(inventory.getItem(0)).thenReturn(main);
        when(handle.getMainHandItem()).thenReturn(main);
        when(level.enabledFeatures()).thenReturn(FeatureFlags.DEFAULT_FLAGS);
    }

    @Test
    void registryOnlyExcludesTheTwoIndependentWaterRayItemsWhenAllFeaturesAndPermissionsAreEnabled() {
        var equipment = new PlayerEquipment(handle);
        var off = net.minecraft.world.entity.EquipmentSlot.OFFHAND;
        when(handle.getItemInHand(InteractionHand.OFF_HAND)).thenAnswer(call -> equipment.get(off));
        when(level.enabledFeatures()).thenReturn(FeatureFlags.REGISTRY.allFlags());
        when(handle.gameMode()).thenReturn(GameType.CREATIVE);
        when(handle.canUseGameMasterBlocks()).thenReturn(true);
        var excluded = new TreeSet<String>();
        int accepted = 0;
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            for (var item : BuiltInRegistries.ITEM) {
                if (!(item instanceof BlockItem)) {
                    continue;
                }
                equipment.set(off, new ItemStack(item));
                if (bridge.supports(player)) {
                    accepted++;
                } else {
                    excluded.add(BuiltInRegistries.ITEM.getKey(item).toString());
                }
            }
        }
        System.out.printf("全特性及权限下共 %d 种 BlockItem，可尝试放置 %d 种，例外 %s。%n",
                accepted + excluded.size(), accepted, excluded);
        assertEquals(Set.of("minecraft:lily_pad", "minecraft:frogspawn"), excluded);
    }

    @Test
    void survivalRejectsNonBlockAndPrivilegedItems() {
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            for (var item : List.of(Items.WATER_BUCKET, Items.STICK, Items.COMMAND_BLOCK)) {
                when(handle.getItemInHand(InteractionHand.OFF_HAND)).thenReturn(new ItemStack(item));
                assertFalse(bridge.supports(player), item::toString);
            }
        }
    }

    /** 在负坐标区块边界构造一处可替换的目标。 */
    private RegionizedWorldData prepareEdge(ItemStack stack) {
        when(handle.getItemInHand(InteractionHand.OFF_HAND)).thenReturn(stack);
        when(level.getWorld()).thenReturn(world);
        when(support.getWorld()).thenReturn(world);
        when(support.getX()).thenReturn(-1);
        when(support.getY()).thenReturn(64);
        var config = mock(WorldConfiguration.class);
        config.hopper = mock(WorldConfiguration.Hopper.class);
        when(level.paperConfig()).thenReturn(config);
        var region = new RegionizedWorldData(level, null);
        when(level.getCurrentWorldData()).thenReturn(region);
        when(level.isInWorldBounds(any())).thenReturn(true);
        when(level.isLoadedAndInBounds(base)).thenReturn(true);
        when(level.hasChunksAt(-2, -2, 2, 2)).thenReturn(true);
        when(handle.mayInteract(level, base)).thenReturn(true);
        when(handle.mayInteract(level, target)).thenReturn(true);
        when(handle.mayUseItemAt(target, Direction.EAST, stack)).thenReturn(true);
        when(level.getBlockState(base)).thenReturn(Blocks.STONE.defaultBlockState());
        var replaceable = mock(BlockState.class);
        when(replaceable.canBeReplaced(any(BlockPlaceContext.class))).thenReturn(true);
        when(level.getBlockState(target)).thenReturn(replaceable);
        return region;
    }

    /** 原点击结束后独立续放的一格仍由真实副手事件移交扣件。 */
    @Test
    void deferredWandCellRetainsItsOriginalStackUntilPayment() {
        var stack = spy(new ItemStack(Items.OAK_FENCE_GATE, 3));
        prepareEdge(stack);
        handle.connection = mock(ServerGamePacketListenerImpl.class);
        when(handle.getBukkitEntity()).thenReturn(player);
        when(handle.getDirection()).thenReturn(Direction.EAST);
        when(level.getBlockState(target.north())).thenReturn(Blocks.AIR.defaultBlockState());
        when(level.getBlockState(target.south())).thenReturn(Blocks.AIR.defaultBlockState());
        when(level.checkEntityCollision(any(), eq(handle), any(CollisionContext.class), eq(target), eq(true)))
                .thenReturn(true);
        var event = mock(BlockPlaceEvent.class);
        var old = mock(org.bukkit.block.BlockState.class);
        var block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getY()).thenReturn(64);
        when(old.getWorld()).thenReturn(world);
        when(old.getY()).thenReturn(64);
        when(event.getBlockPlaced()).thenReturn(block);
        when(event.getBlockReplacedState()).thenReturn(old);
        when(event.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
        when(event.getPlayer()).thenReturn(player);
        when(event.canBuild()).thenReturn(true);
        var slots = new ArrayList<Integer>();
        when(event.callEvent()).thenAnswer(call -> {
            assertTrue(FoliaPlacementCost.reserve(event, slots::add));
            FoliaPlacementEvents.after(event, approved -> assertTrue(slots.isEmpty()));
            return true;
        });
        doAnswer(invocation -> {
            UseOnContext context = invocation.getArgument(0);
            var success = InteractionResult.SUCCESS.configurePaper(c -> c.placedBlockAt(target));
            FoliaBlockPlacement.expectEvent(context);
            FoliaPlacementSequence.expectCost(context, 2, stack.getComponentsPatch(), success);
            if (!FoliaBlockPlacement.dispatch(event)) {
                return InteractionResult.FAIL;
            }
            FoliaPlacementSequence.commitCount(stack, context, 2);
            return success;
        }).when(stack).useOn(any());
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, -1, 0, 8)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, 0, 0, 8)).thenReturn(true);
            var expected = bridge.preview(player, support, BlockFace.EAST, hit);
            assertNotNull(expected);
            assertTrue(bridge.place(player, support, BlockFace.EAST, hit, expected));
            assertEquals(List.of(40), slots);
            assertEquals(3, stack.getCount());
        }
    }

    @Test
    void crossingChunkEdgeRequiresOwnershipAndOnlyThePredictedOffHandPlacementCounts() {
        var stack = spy(new ItemStack(Items.OAK_LOG, 4));
        var region = prepareEdge(stack);
        var log = Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        when(level.checkEntityCollision(eq(log), eq(handle), any(CollisionContext.class), eq(target), eq(true)))
                .thenReturn(true);
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, -1, 0, 8)).thenReturn(true);
            assertNull(bridge.preview(player, support, BlockFace.EAST, hit));
            // 原生上下文必须先读已归属的底格判断叠合，不能读取尚未归属的相邻目标。
            verify(level, never()).getBlockState(target);
            ticks.when(() -> TickThread.isTickThreadFor(level, 0, 0, 8)).thenReturn(true);
            var expected = bridge.preview(player, support, BlockFace.EAST, hit);
            assertNotNull(expected);
            assertEquals(log.asBlockData(), expected.state());
            assertFalse(expected.replacesSupport());
            assertNotNull(bridge.preview(player, support, BlockFace.EAST, new Vector(1, 1.5, 0.75)));
            assertNull(bridge.preview(player, support, BlockFace.EAST, new Vector(1, 1.51, 0.75)));
            assertNull(bridge.preview(player, support, BlockFace.EAST, new Vector(1, Double.NaN, 0.75)));
            region.captureBlockStates = true;
            assertFalse(bridge.place(player, support, BlockFace.EAST, hit, expected));
            region.captureBlockStates = false;
            verify(stack, never()).useOn(any());
            doReturn(InteractionResult.SUCCESS.configurePaper(c -> c.placedBlockAt(base)))
                    .doAnswer(invocation -> {
                        UseOnContext context = invocation.getArgument(0);
                        assertSame(stack, context.getItemInHand());
                        assertSame(handle, context.getPlayer());
                        assertEquals(InteractionHand.OFF_HAND, context.getHand());
                        assertEquals(base, context.getClickedPos());
                        assertEquals(new Vec3(0, 64.25, 0.75), context.getClickLocation());
                        assertFalse(bridge.supports(player));
                        assertTrue(FoliaBlockPlacement.owns(context));
                        var event = mock(BlockPlaceEvent.class);
                        var old = mock(org.bukkit.block.BlockState.class);
                        when(old.getWorld()).thenReturn(world);
                        when(old.getY()).thenReturn(64);
                        when(event.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
                        when(event.getPlayer()).thenReturn(player);
                        when(event.canBuild()).thenReturn(true);
                        when(event.getBlockReplacedState()).thenReturn(old);
                        when(event.callEvent()).thenAnswer(call -> {
                            verify(event, never()).setCancelled(true);
                            stack.set(DataComponents.CUSTOM_NAME, Component.literal("监听器改名"));
                            // 同一玩家、手、命中点、目标与原栈，嵌套放置仍是另一个使用上下文。
                            var nested = new UseOnContext(handle, InteractionHand.OFF_HAND,
                                    new BlockHitResult(context.getClickLocation(), Direction.EAST, base, false));
                            var other = mock(BlockPlaceEvent.class);
                            when(other.getPlayer()).thenReturn(player);
                            when(other.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
                            when(other.getBlockReplacedState()).thenReturn(old);
                            when(other.canBuild()).thenReturn(true);
                            when(other.callEvent()).thenReturn(true);
                            FoliaBlockPlacement.expectEvent(nested);
                            assertTrue(FoliaBlockPlacement.dispatch(other));
                            verify(other, never()).setCancelled(true);
                            return true;
                        });
                        FoliaBlockPlacement.expectEvent(context);
                        assertFalse(FoliaBlockPlacement.dispatch(event));
                        verify(event).callEvent();
                        verify(event).setCancelled(true);
                        return InteractionResult.FAIL;
                    })
                    .doReturn(InteractionResult.SUCCESS.configurePaper(c -> c.placedBlockAt(target)))
                    .when(stack).useOn(any());
            assertFalse(bridge.place(player, support, BlockFace.EAST, hit, expected));
            assertFalse(bridge.place(player, support, BlockFace.EAST, hit, expected));
            assertTrue(bridge.place(player, support, BlockFace.EAST, hit, expected));
        }
    }

    @Test
    void slabMergeUsesTheOriginalSupportEvenWhenTheAdjacentChunkIsNotOwned() {
        var slab = new ItemStack(Items.OAK_SLAB);
        prepareEdge(slab);
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, -1, 0, 8)).thenReturn(true);
            when(level.getBlockState(base)).thenReturn(Blocks.OAK_SLAB.defaultBlockState());
            when(level.hasChunksAt(-3, -2, 1, 2)).thenReturn(true);
            when(handle.mayUseItemAt(base, Direction.UP, slab)).thenReturn(true);
            var combined = Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, SlabType.DOUBLE);
            when(level.checkEntityCollision(eq(combined), eq(handle), any(CollisionContext.class), eq(base), eq(true)))
                    .thenReturn(true);
            var merged = bridge.preview(player, support, BlockFace.UP, new Vector(0.5, 0.5, 0.5));
            assertNotNull(merged);
            assertTrue(merged.replacesSupport());
            assertEquals(combined.asBlockData(), merged.state());
        }
    }

    @Test
    void bedRequiresBothPermissionsAndAcceptsHeadFirstInNativeCapture() {
        var stack = spy(new ItemStack(Items.BED.white()));
        prepareEdge(stack);
        var head = target.east();
        var border = mock(WorldBorder.class);
        when(level.getWorldBorder()).thenReturn(border);
        when(border.isWithinBounds(head)).thenReturn(true);
        when(handle.getDirection()).thenReturn(Direction.EAST);
        var replaceable = level.getBlockState(target);
        when(level.getBlockState(head)).thenReturn(replaceable);
        when(level.checkEntityCollision(any(), eq(handle), any(CollisionContext.class), any(), eq(true)))
                .thenReturn(true);
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, -1, 0, 8)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, 0, 0, 8)).thenReturn(true);
            assertNull(bridge.preview(player, support, BlockFace.EAST, hit));
            when(handle.mayInteract(level, head)).thenReturn(true);
            var prediction = bridge.preview(player, support, BlockFace.EAST, hit);
            assertNotNull(prediction);
            assertEquals(BlockFace.EAST, prediction.extension());
            assertNotNull(prediction.extraState());
            var event = mock(BlockMultiPlaceEvent.class);
            when(event.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
            when(event.getPlayer()).thenReturn(player);
            when(event.canBuild()).thenReturn(true);
            when(event.callEvent()).thenReturn(true);
            var first = mock(org.bukkit.block.BlockState.class);
            var second = mock(org.bukkit.block.BlockState.class);
            when(first.getWorld()).thenReturn(world);
            when(second.getWorld()).thenReturn(world);
            when(first.getY()).thenReturn(64);
            when(second.getY()).thenReturn(64);
            when(first.getX()).thenReturn(1);
            when(event.getReplacedBlockStates()).thenReturn(List.of(first, second));
            doAnswer(invocation -> {
                FoliaBlockPlacement.expectEvent(invocation.getArgument(0));
                return FoliaBlockPlacement.dispatch(event)
                        ? InteractionResult.SUCCESS.configurePaper(c -> c.placedBlockAt(target))
                        : InteractionResult.FAIL;
            }).when(stack).useOn(any());
            assertTrue(bridge.place(player, support, BlockFace.EAST, hit, prediction));
            when(first.getX()).thenReturn(2);
            assertFalse(bridge.place(player, support, BlockFace.EAST, hit, prediction));
        }
    }

    @ParameterizedTest
    @CsvSource({"SURVIVAL,false", "SURVIVAL,true", "CREATIVE,false"})
    void powderSnowOnlyReturnsTheNativeBucketToTheUnchangedOriginalSlot(GameType mode, boolean replaced) {
        var stack = spy(new ItemStack(Items.POWDER_SNOW_BUCKET));
        prepareEdge(stack);
        when(handle.gameMode()).thenReturn(mode);
        when(handle.hasInfiniteMaterials()).thenReturn(mode == GameType.CREATIVE);
        var equipment = new PlayerEquipment(handle);
        var off = net.minecraft.world.entity.EquipmentSlot.OFFHAND;
        equipment.set(off, stack);
        when(handle.getItemInHand(InteractionHand.OFF_HAND)).thenAnswer(call -> equipment.get(off));
        when(level.checkEntityCollision(any(), eq(handle), any(CollisionContext.class), eq(target), eq(true)))
                .thenReturn(true);
        var bucket = BucketItem.getEmptySuccessItem(stack, handle);
        doAnswer(invocation -> {
            stack.consume(1, handle);
            assertTrue(FoliaBlockPlacement.deferBucket(invocation.getArgument(0), bucket));
            verify(handle, never()).setItemInHand(any(), any());
            if (replaced) {
                equipment.set(off, new ItemStack(Items.GLASS));
            }
            return InteractionResult.SUCCESS.configurePaper(c -> c.placedBlockAt(target));
        }).when(stack).useOn(any());
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, -1, 0, 8)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, 0, 0, 8)).thenReturn(true);
            var prediction = bridge.preview(player, support, BlockFace.EAST, hit);
            assertNotNull(prediction);
            assertTrue(bridge.place(player, support, BlockFace.EAST, hit, prediction));
            if (replaced || mode == GameType.CREATIVE) {
                verify(handle, never()).setItemInHand(any(), any());
            } else {
                verify(handle).setItemInHand(eq(InteractionHand.OFF_HAND), same(bucket));
            }
            assertEquals(mode == GameType.CREATIVE ? 1 : 0, stack.getCount());
        }
    }

    @ParameterizedTest
    @CsvSource({"true,true", "true,false", "false,true"})
    void powderSnowOnlyBroadcastsOtherCapturedChangesOnEarlyRejection(boolean duringFirstEvent, boolean granted) {
        var stack = spy(new ItemStack(Items.POWDER_SNOW_BUCKET));
        var region = prepareEdge(stack);
        var chunks = mock(ServerChunkCache.class);
        var neighbor = target.east();
        var unloaded = target.east(32);
        var foreign = target.east(256);
        when(level.getChunkSource()).thenReturn(chunks);
        when(level.isLoadedAndInBounds(neighbor)).thenReturn(true);
        var bucket = BucketItem.getEmptySuccessItem(stack, handle);
        var old = mock(CraftBlockState.class);
        when(old.getWorld()).thenReturn(world);
        when(old.getY()).thenReturn(64);
        when(level.checkEntityCollision(any(), eq(handle), any(CollisionContext.class), eq(target), eq(true)))
                .thenReturn(true);
        var event = mock(BlockPlaceEvent.class);
        when(event.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
        when(event.getPlayer()).thenReturn(player);
        when(event.getBlockReplacedState()).thenReturn(old);
        when(event.canBuild()).thenReturn(true);
        var finished = new ArrayList<Boolean>();
        when(event.callEvent()).thenAnswer(call -> {
            if (duringFirstEvent) {
                region.capturedBlockStates.put(neighbor, old);
                region.capturedBlockStates.put(unloaded, old);
                region.capturedBlockStates.put(foreign, old);
            }
            FoliaPlacementEvents.after(event, changed -> {
                verify(changed, atLeastOnce()).setCancelled(true);
                finished.add(true);
            });
            return granted;
        });
        doAnswer(invocation -> {
            UseOnContext context = invocation.getArgument(0);
            var placed = new BlockPlaceContext(context);
            FoliaBlockPlacement.bindPlacement(context, placed);
            region.capturedBlockStates.put(target, old);
            FoliaBlockPlacement.expectEvent(placed);
            if (duringFirstEvent) {
                assertFalse(FoliaBlockPlacement.dispatch(event));
                assertEquals(Set.of(target, neighbor, unloaded, foreign), region.capturedBlockStates.keySet());
                region.capturedBlockStates.clear();
                return InteractionResult.FAIL;
            }
            assertTrue(FoliaBlockPlacement.dispatch(event));
            assertTrue(finished.isEmpty());
            assertTrue(FoliaBlockPlacement.deferBucket(context, bucket));
            region.capturedBlockStates.clear();
            var multiple = mock(BlockMultiPlaceEvent.class);
            when(multiple.getPlayer()).thenReturn(player);
            when(multiple.getHand()).thenReturn(EquipmentSlot.OFF_HAND);
            when(multiple.canBuild()).thenReturn(true);
            when(multiple.callEvent()).thenReturn(true);
            FoliaBlockPlacement.expectEvent(context);
            assertFalse(FoliaBlockPlacement.dispatch(multiple));
            return InteractionResult.FAIL;
        }).when(stack).useOn(any());
        try (var ticks = mockStatic(TickThread.class)) {
            ticks.when(() -> TickThread.isTickThreadFor(handle)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, -1, 0, 8)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, 0, 0, 8)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, target)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, neighbor)).thenReturn(true);
            ticks.when(() -> TickThread.isTickThreadFor(level, unloaded)).thenReturn(true);
            when(level.isLoadedAndInBounds(target)).thenReturn(true);
            var prediction = bridge.preview(player, support, BlockFace.EAST, hit);
            assertNotNull(prediction);
            assertFalse(bridge.place(player, support, BlockFace.EAST, hit, prediction));
            assertEquals(List.of(true), finished);
            verify(handle, never()).setItemInHand(any(), any());
            if (duringFirstEvent) {
                verify(chunks).blockChanged(neighbor);
            }
            verifyNoMoreInteractions(chunks);
            verify(level, never()).isLoadedAndInBounds(foreign);
        }
    }
}
