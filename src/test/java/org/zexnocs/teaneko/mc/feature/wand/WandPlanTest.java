package org.zexnocs.teaneko.mc.feature.wand;

import io.papermc.paper.registry.RegistryKey;
import io.papermc.paper.registry.TypedKey;
import io.papermc.paper.registry.keys.tags.ItemTypeTagKeys;
import io.papermc.paper.registry.tag.Tag;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaPaidPlacement;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.placement.FoliaPlacementBatch;
import org.zexnocs.teaneko.mc.core.placement.FoliaPlacementService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaBlockPlacement.Prediction;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopMachine;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.bukkit.block.BlockFace.EAST;
import static org.bukkit.block.BlockFace.UP;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从同一次选面的预览和原生放置请求核对顺序、区域边界及两手结算。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.13.0
 */
class WandPlanTest {
    private static final Vector HIT = new Vector(0.25, 1, 0.75);
    private final Player player = mock();
    private final PlayerInventory inventory = mock();
    private final World world = mock();
    private final IFoliaBlockPlacement placement = mock();
    private final Map<Vector, Block> terrain = new HashMap<>();
    private final List<Block> attempts = new ArrayList<>();
    private final Set<Block> denied = new HashSet<>();
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private ItemStack main = stacks.stack(Material.ECHO_SHARD, 1, new HashMap<>());
    private ItemStack offhand = stacks.stack(Material.GLASS, 3, new HashMap<>());
    private MockedStatic<Bukkit> ownership;

    @BeforeEach
    void prepare() {
        FoliaMenuTypeFixture.initialize();
        Tag<ItemType> signs = mock();
        Tag<ItemType> hanging = mock();
        when(signs.contains(TypedKey.create(RegistryKey.ITEM, Material.OAK_SIGN.getKey()))).thenReturn(true);
        when(hanging.contains(TypedKey.create(RegistryKey.ITEM, Material.OAK_HANGING_SIGN.getKey()))).thenReturn(true);
        doReturn(signs).when(Registry.ITEM).getTag(ItemTypeTagKeys.SIGNS);
        doReturn(hanging).when(Registry.ITEM).getTag(ItemTypeTagKeys.HANGING_SIGNS);
        ownership = mockStatic(Bukkit.class);
        ownership.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
        ownership.when(() -> Bukkit.isOwnedByCurrentRegion(eq(world), anyInt(), anyInt())).thenReturn(true);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        var air = mock(Block.class);
        when(air.getType()).thenReturn(Material.AIR);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call ->
                terrain.getOrDefault(new Vector(call.getArgument(0, Integer.class), call.getArgument(1, Integer.class),
                        call.getArgument(2, Integer.class)), air));
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getWorld()).thenReturn(world);
        when(player.isOnline()).thenReturn(true);
        when(player.isValid()).thenReturn(true);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getInventory()).thenReturn(inventory);
        var view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(mock(Inventory.class));
        when(player.getOpenInventory()).thenReturn(view);
        when(inventory.getItemInMainHand()).thenAnswer(call -> main);
        when(inventory.getItem(0)).thenAnswer(call -> main.isEmpty() ? null : main);
        when(inventory.getItemInOffHand()).thenAnswer(call -> offhand);
        doAnswer(call -> {
            ItemStack replacement = call.getArgument(1);
            main = replacement == null ? stacks.stack(Material.AIR, 0, new HashMap<>()) : replacement;
            return null;
        }).when(inventory).setItem(eq(0), nullable(ItemStack.class));

        var glass = mock(BlockData.class);
        when(glass.clone()).thenReturn(glass);
        when(placement.supports(player)).thenReturn(true);
        var prediction = new Prediction(glass, null, null, false);
        when(placement.preview(eq(player), any(), eq(UP), eq(HIT))).thenReturn(prediction);
        when(placement.place(eq(player), any(), eq(UP), eq(HIT), any(Prediction.class))).thenAnswer(call -> {
            Block support = call.getArgument(1);
            attempts.add(support);
            if (denied.contains(support)) {
                return false;
            }
            if (player.getGameMode() == GameMode.SURVIVAL) {
                offhand.setAmount(offhand.getAmount() - 1);
            }
            return true;
        });
    }

    @AfterEach
    void close() {
        if (ownership != null) {
            ownership.close();
        }
    }

    /** 在同一高度放一格石台，底格与上方格保留独立状态，便于模拟事件修改现场。 */
    private Block stone(int x, int z) {
        var block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(64);
        when(block.getZ()).thenReturn(z);
        when(block.getType()).thenReturn(Material.STONE);
        when(block.getBlockData()).thenReturn(mock(BlockData.class));
        var target = mock(Block.class);
        when(target.getBlockData()).thenReturn(mock(BlockData.class));
        when(block.getRelative(UP)).thenReturn(target);
        terrain.put(new Vector(x, 64, z), block);
        return block;
    }

    @Test
    void clickUsesLiveHandsAndTheConfiguredLimitWithoutAnyPreviewChannel(@TempDir Path directory) throws IOException {
        Files.writeString(directory.resolve("config.yml"), "building-wand:\n  limit: 2\n");
        var content = new WandContent(directory.toString());
        var items = mock(IFoliaItemRegistry.class);
        when(items.keyOf(same(main))).thenReturn(Optional.of(WandContent.DUSK_BELL_WAND));
        var nativeService = mock(FoliaPlacementService.class);
        when(nativeService.placement()).thenReturn(placement);
        var machine = mock(WorkshopMachine.class);
        var machineKey = new NamespacedKey("test", "machine");
        when(machine.key()).thenReturn(machineKey);
        var rack = mock(IFoliaBlockDefinition.class);
        var rackKey = new NamespacedKey("test", "rack");
        when(rack.key()).thenReturn(rackKey);
        var logger = mock(ILogger.class);
        var wands = new WandService(content, items, () -> List.of(machine, rack), nativeService,
                mock(FoliaPlayerDirectory.class), mock(FoliaExecutionService.class), logger);
        var anchor = stone(0, 0);
        var next = stone(1, 0);
        stone(2, 0);
        var interaction = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, main, anchor, UP,
                EquipmentSlot.HAND, HIT.clone());
        try {
            wands.initialize(mock(JavaPlugin.class));
            var binding = FoliaPlacementUse.forTool(main);
            assertNotNull(binding);
            assertNull(FoliaPlacementUse.forTool(stacks.stack(Material.STICK, 1, new HashMap<>())));
            assertNull(FoliaPlacementUse.forTool(stacks.stack(Material.ECHO_SHARD, 1, new HashMap<>())));
            binding.reject(player, FoliaPlacementUse.Rejection.INTERACTION_DENIED);
            verify(player).sendActionBar(Component.text(content.messages.text("wand.teaneko.interaction_denied")));
            binding.reject(player, FoliaPlacementUse.Rejection.CHANGED);
            verify(player).sendActionBar(Component.text(content.messages.text("wand.teaneko.changed")));
            verifyNoInteractions(placement);
            when(items.keyOf(same(offhand))).thenReturn(Optional.of(machineKey));
            assertNull(wands.preview(player, anchor, UP, HIT));
            binding.dispatch(interaction);
            assertTrue(attempts.isEmpty());
            verify(player).sendActionBar(Component.text(content.messages.text("wand.teaneko.material")));
            when(items.keyOf(same(offhand))).thenReturn(Optional.of(rackKey));
            var shown = wands.preview(player, anchor, UP, HIT);
            assertNotNull(shown);
            assertEquals(2, shown.targets().size());
            assertTrue(attempts.isEmpty());

            when(items.keyOf(same(offhand))).thenReturn(Optional.empty());
            when(player.getGameMode()).thenReturn(GameMode.ADVENTURE);
            binding.dispatch(interaction);
            assertTrue(attempts.isEmpty());
            when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
            denied.add(next);
            binding.dispatch(interaction);
            assertEquals(List.of(anchor, next), attempts);
            assertTrue(main.isEmpty());
            assertEquals(2, offhand.getAmount());
            verify(player).sendActionBar(Component.text(content.messages.format("wand.teaneko.partial",
                    Map.of("placed", 1))));
            verifyNoInteractions(logger);
        } finally {
            wands.close();
        }
        assertNull(FoliaPlacementUse.forTool(interaction.getItem()));
    }

    @Test
    void previewCannotAuthorizeAStaleOrNewlyBlockedTarget(@TempDir Path directory) {
        var content = new WandContent(directory.toString());
        var items = mock(IFoliaItemRegistry.class);
        when(items.keyOf(same(main))).thenReturn(Optional.of(WandContent.DUSK_BELL_WAND));
        var nativeService = mock(FoliaPlacementService.class);
        when(nativeService.placement()).thenReturn(placement);
        var wands = new WandService(content, items, List::of, nativeService, mock(FoliaPlayerDirectory.class),
                mock(FoliaExecutionService.class), mock(ILogger.class));
        var anchor = stone(0, 0);
        var interaction = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, main, anchor, UP,
                EquipmentSlot.HAND, HIT.clone());
        try {
            wands.initialize(mock(JavaPlugin.class));
            var binding = FoliaPlacementUse.forTool(main);
            assertNotNull(binding);
            assertEquals(1, wands.preview(player, anchor, UP, HIT).targets().size());
            when(placement.preview(player, anchor, UP, HIT)).thenReturn(null);
            binding.dispatch(interaction);
            assertTrue(attempts.isEmpty());
            assertEquals(1, main.getAmount());
            assertEquals(3, offhand.getAmount());
            verify(player).sendActionBar(Component.text(content.messages.text("wand.teaneko.no_target")));
            wands.close();
            binding.dispatch(interaction);
            verify(player, times(1)).sendActionBar(any(Component.class));
        } finally {
            wands.close();
        }
    }

    /** 首格受保护，第二格才合扣工具。余下原预算只在上一格正式激活后执行。 */
    @ParameterizedTest
    @CsvSource({"true,false,false", "false,false,false", "true,true,false", "true,false,true"})
    void paidPlacementWaitsForActivationAndKeepsTheOriginalBudget(boolean success, boolean switched, boolean closed,
                                                                 @TempDir Path directory) {
        var anchor = stone(0, 0);
        var second = stone(1, 0);
        var third = stone(2, 0);
        stone(3, 0);
        var items = mock(IFoliaItemRegistry.class);
        var rack = mock(IFoliaPaidPlacement.class);
        var key = new NamespacedKey("test", "paid");
        when(rack.key()).thenReturn(key);
        when(items.keyOf(same(main))).thenReturn(Optional.of(WandContent.DUSK_BELL_WAND));
        when(items.keyOf(same(offhand))).thenReturn(Optional.of(key));
        var service = mock(FoliaPlacementService.class);
        when(service.placement()).thenReturn(placement);
        var players = mock(FoliaPlayerDirectory.class);
        var actor = new FoliaOnlinePlayerRef(player.getUniqueId(), "tester", UUID.randomUUID());
        when(players.referenceOf(player)).thenReturn(actor);
        var execution = mock(FoliaExecutionService.class);
        when(execution.supplyForPlayer(eq(actor), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            return CompletableFuture.completedFuture(action.apply(player));
        });
        var first = new CompletableFuture<Boolean>();
        var last = new CompletableFuture<Boolean>();
        var reserved = new ArrayList<FoliaPlacementBatch>();
        doAnswer(call -> {
            Block support = call.getArgument(1);
            attempts.add(support);
            var batch = FoliaPlacementBatch.current();
            assertNotNull(batch);
            assertEquals(0, batch.anchor().x());
            assertEquals(support != third, batch.first());
            assertEquals(support == third, batch.tool().isEmpty());
            if (support == anchor) {
                return false;
            }
            reserved.add(batch);
            batch.defer(support == second ? first : last);
            return true;
        }).when(placement).place(eq(player), any(), eq(UP), eq(HIT), any(Prediction.class));
        var logger = mock(ILogger.class);
        var wands = new WandService(new WandContent(directory.toString()), items, () -> List.of(rack), service,
                players, execution, logger);
        var interaction = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, main, anchor, UP,
                EquipmentSlot.HAND, HIT.clone());
        try {
            wands.initialize(mock(JavaPlugin.class, RETURNS_DEEP_STUBS));
            var binding = FoliaPlacementUse.forTool(main);
            assertNotNull(binding);
            binding.dispatch(interaction);
            binding.dispatch(interaction);
            assertEquals(List.of(anchor, second), attempts);
            assertNull(FoliaPlacementBatch.current());
            assertEquals(1, main.getAmount());
            assertEquals(3, offhand.getAmount());
            assertTrue(reserved.getFirst().valid(player));
            if (success) {
                main = stacks.stack(Material.AIR, 0, new HashMap<>());
                offhand.setAmount(2);
            }
            if (switched) {
                when(inventory.getHeldItemSlot()).thenReturn(1);
            }
            if (closed) {
                wands.close();
            }
            assertEquals(!switched && !closed, reserved.getFirst().valid(player));
            first.complete(success);
            assertEquals(success && !switched && !closed
                    ? List.of(anchor, second, third) : List.of(anchor, second), attempts);
            last.complete(true);
            assertTrue(attempts.size() <= 3);
            verify(inventory, never()).setItem(anyInt(), nullable(ItemStack.class));
            verifyNoInteractions(logger);
        } finally {
            wands.close();
        }
    }

    @Test
    void platformLeavesSouthwestCornerAndConsumesOnlyOneWand() {
        main.setAmount(64);
        offhand.setAmount(30);
        for (int x = -2; x <= 2; x++) {
            for (int z = -2; z <= 2; z++) {
                stone(x, z);
            }
        }
        var center = terrain.get(new Vector(0, 64, 0));
        var plan = WandPlan.plan(player, center, UP, HIT, 24, placement);
        var preview = List.copyOf(plan.targets().keySet());
        assertEquals(24, preview.size());
        assertEquals(List.of(center.getRelative(UP), terrain.get(new Vector(0, 64, -1)).getRelative(UP),
                terrain.get(new Vector(1, 64, 0)).getRelative(UP)), preview.subList(0, 3));
        assertFalse(preview.contains(terrain.get(new Vector(-2, 64, 2)).getRelative(UP)));
        int placed = plan.place(player, placement);
        assertEquals(24, placed);
        assertFalse(plan.partial(placed));
        assertEquals(preview, attempts.stream().map(block -> block.getRelative(UP)).toList());
        assertEquals(63, main.getAmount());
        assertEquals(6, offhand.getAmount());
    }

    @Test
    void lastWandContinuesPastCancellationButDoesNotExtendThePlan() {
        var first = stone(0, 0);
        var second = stone(1, 0);
        var third = stone(2, 0);
        stone(3, 0);
        denied.add(second);
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(3, plan.targets().size());
        int placed = plan.place(player, placement);
        assertEquals(List.of(first, second, third), attempts);
        assertEquals(2, placed);
        assertTrue(plan.partial(placed));
        assertTrue(main.isEmpty());
        assertEquals(1, offhand.getAmount());
    }

    @Test
    void allDeniedLeavesBothHandsUntouched() {
        var first = stone(0, 0);
        denied.addAll(List.of(first, stone(1, 0), stone(2, 0)));
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(0, plan.place(player, placement));
        assertEquals("wand.teaneko.blocked", plan.failureKey());
        assertEquals(3, attempts.size());
        assertEquals(1, main.getAmount());
        assertEquals(3, offhand.getAmount());
    }

    @Test
    void changedMaterialBeforeFirstAttemptIsDistinctFromPlacementDenial() {
        var first = stone(0, 0);
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        offhand = stacks.stack(Material.GRASS_BLOCK, 3, new HashMap<>());
        assertEquals(0, plan.place(player, placement));
        assertEquals("wand.teaneko.changed", plan.failureKey());
        assertTrue(attempts.isEmpty());
        assertEquals(1, main.getAmount());
        assertEquals(3, offhand.getAmount());
    }

    @Test
    void exhaustingMaterialCountsAsPartialEvenWhenEveryPreviewedBlockSucceeds() {
        offhand.setAmount(1);
        var first = stone(0, 0);
        stone(1, 0);
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        int placed = plan.place(player, placement);
        assertEquals(1, placed);
        assertTrue(plan.partial(placed));
        assertTrue(offhand.isEmpty());
    }

    @Test
    void cancelledPlacementThatChangesTheHeldSlotStopsTheBatch() {
        var first = stone(0, 0);
        stone(1, 0);
        doAnswer(call -> {
            when(inventory.getHeldItemSlot()).thenReturn(1);
            return false;
        }).when(placement).place(eq(player), eq(first), eq(UP), eq(HIT), any());
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(0, plan.place(player, placement));
        verify(placement).place(eq(player), any(), eq(UP), eq(HIT), any());
        assertEquals(1, main.getAmount());
        assertEquals(3, offhand.getAmount());
    }

    @Test
    void firstSuccessChargesTheOriginalSlotAndStopsWhenSelectionChanges() {
        main.setAmount(2);
        var first = stone(0, 0);
        stone(1, 0);
        doAnswer(call -> {
            offhand.setAmount(2);
            when(inventory.getHeldItemSlot()).thenReturn(1);
            return true;
        }).when(placement).place(eq(player), eq(first), eq(UP), eq(HIT), any());
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(1, plan.place(player, placement));
        assertEquals(1, main.getAmount());
        assertEquals(2, offhand.getAmount());
        verify(inventory, never()).setItem(eq(1), nullable(ItemStack.class));
    }

    @Test
    void firstSuccessDoesNotOverwriteAReplacementInTheOriginalSlot() {
        var first = stone(0, 0);
        stone(1, 0);
        var replacement = stacks.stack(Material.APPLE, 1, new HashMap<>());
        doAnswer(call -> {
            main = replacement;
            offhand.setAmount(2);
            return true;
        }).when(placement).place(eq(player), eq(first), eq(UP), eq(HIT), any());
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(1, plan.place(player, placement));
        assertSame(replacement, main);
        assertEquals(2, offhand.getAmount());
    }

    @Test
    void unknownShapeStillUsesTheNativePlacementPath() {
        var first = stone(0, 0);
        var unknown = new Prediction(null, null, null, false);
        when(placement.preview(player, first, UP, HIT)).thenReturn(unknown);
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertTrue(plan.targets().isEmpty());
        assertEquals(1, plan.place(player, placement));
        verify(placement).place(player, first, UP, HIT, unknown);
    }

    @ParameterizedTest
    @CsvSource({"false,false,1", "true,false,1", "true,true,0"})
    void overlappingBedsOnlyReserveSuccessfulPlacements(boolean denyFirst, boolean denySecond, int successes) {
        offhand = stacks.stack(Material.WHITE_BED, 2, new HashMap<>());
        var first = stone(0, 0);
        var second = stone(1, 0);
        var third = stone(2, 0);
        if (denyFirst) {
            denied.add(first);
        }
        if (denySecond) {
            denied.add(second);
        }
        var foot = mock(BlockData.class);
        var head = mock(BlockData.class);
        when(foot.clone()).thenReturn(foot);
        when(head.clone()).thenReturn(head);
        var bed = new Prediction(foot, EAST, head, false);
        when(placement.preview(eq(player), any(), eq(UP), eq(HIT))).thenReturn(bed);
        var firstHead = second.getRelative(UP);
        var secondHead = third.getRelative(UP);
        when(first.getRelative(UP).getRelative(EAST)).thenReturn(firstHead);
        when(firstHead.getRelative(EAST)).thenReturn(secondHead);
        var plan = WandPlan.plan(player, first, UP, HIT, 2, placement);
        assertEquals(List.of(first.getRelative(UP), firstHead), List.copyOf(plan.targets().keySet()));
        assertEquals(successes, plan.place(player, placement));
        assertEquals(denyFirst ? List.of(first, second) : List.of(first), attempts);
        assertEquals(2 - successes, offhand.getAmount());
        assertEquals(1 - successes, main.getAmount());
        verify(placement, never()).preview(player, third, UP, HIT);
    }

    @Test
    void slabMergesIntoTheOriginalSupportAtBuildHeight() {
        when(world.getMaxHeight()).thenReturn(65);
        var slab = stone(0, 0);
        when(slab.getType()).thenReturn(Material.STONE_SLAB);
        var state = mock(BlockData.class);
        when(state.clone()).thenReturn(state);
        var merged = new Prediction(state, null, null, true);
        when(placement.preview(player, slab, UP, HIT)).thenReturn(merged);
        var plan = WandPlan.plan(player, slab, UP, HIT, 24, placement);
        assertEquals(Map.of(slab, state), plan.targets());
        assertEquals(1, plan.place(player, placement));
        verify(placement).place(player, slab, UP, HIT, merged);
        verify(slab, never()).getRelative(UP);
    }

    @Test
    void twoDoorsFitTwoAttemptsAndAChangedUpperHalfSkipsTheWholeDoor() {
        var first = stone(0, 0);
        var second = stone(1, 0);
        var lower = mock(BlockData.class);
        var upper = mock(BlockData.class);
        when(lower.clone()).thenReturn(lower);
        when(upper.clone()).thenReturn(upper);
        var door = new Prediction(lower, UP, upper, false);
        when(placement.preview(eq(player), any(), eq(UP), eq(HIT))).thenReturn(door);
        for (var support : List.of(first, second)) {
            var top = mock(Block.class);
            when(top.getBlockData()).thenReturn(mock(BlockData.class));
            when(support.getRelative(UP).getRelative(UP)).thenReturn(top);
        }
        var plan = WandPlan.plan(player, first, UP, HIT, 2, placement);
        assertEquals(List.of(lower, upper, lower, upper), List.copyOf(plan.targets().values()));
        when(second.getRelative(UP).getRelative(UP).getBlockData()).thenReturn(mock(BlockData.class));
        assertEquals(1, plan.place(player, placement));
        assertEquals(List.of(first), attempts);
        assertEquals(2, offhand.getAmount());
    }

    @ParameterizedTest
    @EnumSource(value = Material.class, names = {"OAK_SIGN", "OAK_HANGING_SIGN"})
    void signShowsOnePreviewAndFinishesNormallyOnFirstSuccess(Material sign) {
        offhand = stacks.stack(sign, 3, new HashMap<>());
        var first = stone(0, 0);
        var second = stone(1, 0);
        stone(2, 0);
        stone(3, 0);
        denied.add(first);
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(List.of(first.getRelative(UP)), List.copyOf(plan.targets().keySet()));
        int placed = plan.place(player, placement);
        assertEquals(1, placed);
        assertFalse(plan.partial(placed));
        assertEquals(List.of(first, second), attempts);
        assertTrue(main.isEmpty());
        assertEquals(2, offhand.getAmount());
    }

    @Test
    void openingAnotherInventoryDuringPlacementStopsAfterChargingTheWand() {
        var first = stone(0, 0);
        stone(1, 0);
        var opened = mock(InventoryView.class);
        when(opened.getTopInventory()).thenReturn(mock(Inventory.class));
        doAnswer(call -> {
            when(player.getOpenInventory()).thenReturn(opened);
            offhand.setAmount(2);
            return true;
        }).when(placement).place(eq(player), eq(first), eq(UP), eq(HIT), any());
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(1, plan.place(player, placement));
        assertTrue(main.isEmpty());
        assertEquals(2, offhand.getAmount());
    }

    @Test
    void creativeSampleStopsAtAnObstructionAndSkipsChangedTargets() {
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        offhand.setAmount(1);
        var first = stone(0, 0);
        var second = stone(1, 0);
        var third = stone(2, 0);
        var covered = stone(3, 0);
        stone(4, 0);
        when(placement.preview(player, covered, UP, HIT)).thenReturn(null);
        var plan = WandPlan.plan(player, first, UP, HIT, 24, placement);
        assertEquals(3, plan.targets().size());
        when(second.getRelative(UP).getBlockData()).thenReturn(mock(BlockData.class));
        assertEquals(2, plan.place(player, placement));
        assertEquals(List.of(first, third), attempts);
        assertEquals(1, main.getAmount());
        assertEquals(1, offhand.getAmount());
    }

    @Test
    void neverReadsAnUnownedSupportOrAnUnloadedTargetAcrossTheChunkEdge() {
        var last = stone(15, 0);
        ownership.when(() -> Bukkit.isOwnedByCurrentRegion(world, 1, 0)).thenReturn(false);
        assertEquals(1, WandPlan.plan(player, last, UP, HIT, 24, placement).targets().size());
        verify(world, never()).isChunkLoaded(1, 0);
        verify(world, never()).getBlockAt(16, 64, 0);
        ownership.when(() -> Bukkit.isOwnedByCurrentRegion(world, 1, 0)).thenReturn(true);
        when(world.isChunkLoaded(1, 0)).thenReturn(false);
        var eastHit = new Vector(1, 0.5, 0.5);
        when(placement.preview(player, last, EAST, eastHit)).thenReturn(new Prediction(null, null, null, false));
        assertTrue(WandPlan.plan(player, last, EAST, eastHit, 24, placement).targets().isEmpty());
        verify(last, never()).getRelative(EAST);
    }
}
