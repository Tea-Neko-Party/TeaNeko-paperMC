package org.zexnocs.folia.placement;

import ca.spottedleaf.moonrise.common.util.TickThread;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.event.Event.Result;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.folia.storage.FoliaTestRegistries;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementCost;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse.Interaction;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse.Rejection;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaRemoval;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import static net.minecraft.world.InteractionHand.MAIN_HAND;
import static net.minecraft.world.InteractionHand.OFF_HAND;
import static org.bukkit.event.Event.Result.ALLOW;
import static org.bukkit.event.Event.Result.DEFAULT;
import static org.bukkit.event.Event.Result.DENY;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过实际预测包和交互事件验证一次点击的生命周期。只替代联网玩家和原版游戏模式的事件分发。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
@Isolated
final class FoliaPlacementSequenceTest {
    private final FoliaPlacementSequence sequence = new FoliaPlacementSequence();
    private final ServerPlayer player = mock();
    private final ServerLevel level = mock();
    private final ServerPlayerGameMode mode = mock();
    private final CraftPlayer actor = mock();
    private final Inventory slots = mock();
    private final org.bukkit.inventory.ItemStack tool = mock();
    private final ItemStack stack = new ItemStack(Items.STICK);
    private final ItemStack offhand = new ItemStack(Items.GRASS_BLOCK, 2);
    private final BlockHitResult hit = new BlockHitResult(new Vec3(1.25, 65, -1.5), Direction.UP,
            new BlockPos(1, 64, -2), false);
    private final List<PlayerInteractEvent> actions = new ArrayList<>();
    private final List<Rejection> rejected = new ArrayList<>();

    @BeforeAll
    static void bootstrap() {
        assertNotNull(FoliaTestRegistries.REGISTRIES);
    }

    @BeforeEach
    void equip() {
        var world = mock(CraftWorld.class);
        var inventory = mock(PlayerInventory.class);
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(actor.getWorld()).thenReturn(world);
        when(actor.isConnected()).thenReturn(true);
        when(actor.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(tool);
        when(player.getBukkitEntity()).thenReturn(actor);
        when(player.getUUID()).thenReturn(UUID.randomUUID());
        when(player.level()).thenReturn(level);
        when(player.getInventory()).thenReturn(slots);
        when(player.getItemInHand(MAIN_HAND)).thenReturn(stack);
        when(player.getItemInHand(OFF_HAND)).thenReturn(offhand);
        player.containerMenu = mock(AbstractContainerMenu.class);
    }

    /** 一次真实命中只交接原栈的一件。监听器改槽、改栈或晚取消时不得运行预留。 */
    @ParameterizedTest
    @CsvSource({"MAIN_HAND,1,接管", "OFF_HAND,5,接管", "MAIN_HAND,3,取消", "OFF_HAND,1,撤权",
            "MAIN_HAND,2,换槽", "MAIN_HAND,1,换槽取消", "OFF_HAND,4,换物", "OFF_HAND,2,拒绝", "MAIN_HAND,3,普通"})
    void onlyTransfersAnApprovedOriginalStack(InteractionHand hand, int count, String action) {
        var held = spy(new ItemStack(Items.GLASS, count));
        when(player.getItemInHand(hand)).thenReturn(held);
        when(player.gameMode()).thenReturn(GameType.SURVIVAL);
        when(slots.getSelectedSlot()).thenReturn(4);
        player.connection = mock(ServerGamePacketListenerImpl.class);
        player.containerMenu = mock(InventoryMenu.class);
        var target = hit.getBlockPos().above();
        var block = mock(Block.class);
        when(block.getX()).thenReturn(target.getX());
        when(block.getY()).thenReturn(target.getY());
        when(block.getZ()).thenReturn(target.getZ());
        var world = (CraftWorld) actor.getWorld();
        when(block.getWorld()).thenReturn(world);
        when(level.getWorld()).thenReturn(world);
        var event = mock(BlockPlaceEvent.class);
        when(event.getPlayer()).thenReturn(actor);
        when(event.getBlockPlaced()).thenReturn(block);
        when(event.getHand()).thenReturn(hand == MAIN_HAND ? EquipmentSlot.HAND : EquipmentSlot.OFF_HAND);
        when(event.canBuild()).thenReturn(true);
        var reserved = new ArrayList<Integer>();
        when(event.callEvent()).thenAnswer(call -> {
            if (action.equals("普通")) {
                return true;
            }
            assertTrue(FoliaPlacementCost.reserve(event, slot -> {
                assertFalse(FoliaPlacementCost.reserve(event, ignored -> true));
                reserved.add(slot);
                return !action.equals("拒绝");
            }));
            assertTrue(FoliaPlacementCost.requested(event));
            assertFalse(FoliaPlacementCost.reserve(mock(BlockPlaceEvent.class), ignored -> true));
            assertTrue(reserved.isEmpty());
            switch (action) {
                case "取消" -> when(event.isCancelled()).thenReturn(true);
                case "撤权" -> when(event.canBuild()).thenReturn(false);
                case "换槽", "换槽取消" -> {
                    when(slots.getSelectedSlot()).thenReturn(6);
                    when(event.isCancelled()).thenReturn(action.equals("换槽取消"));
                }
                case "换物" -> doReturn(held.copy()).when(player).getItemInHand(hand);
            }
            return true;
        });
        doAnswer(call -> {
            UseOnContext context = call.getArgument(0);
            var success = InteractionResult.SUCCESS.configurePaper(c -> c.placedBlockAt(target));
            FoliaPlacementSequence.expectCost(context, count - 1, held.getComponentsPatch(), success);
            if (!FoliaBlockPlacement.dispatch(event)) {
                return InteractionResult.FAIL;
            }
            FoliaPlacementSequence.commitCount(held, context, count - 1);
            return success;
        }).when(held).useOn(any());
        doAnswer(call -> FoliaPlacementSequence.useStack(held, new UseOnContext(player, hand, hit), hit))
                .when(mode).useItemOn(player, level, held, hand, hit);
        var result = sequence.useItemOn(mode, player, level, held, hand, hit, 30);
        verify(event).callEvent();
        assertEquals(action.equals("接管") || action.equals("拒绝")
                ? List.of(hand == MAIN_HAND ? 4 : 40) : List.of(), reserved);
        assertEquals(action.equals("普通") ? count - 1 : count, held.getCount());
        if (action.equals("接管")) {
            assertInstanceOf(InteractionResult.Success.class, result);
            verify(player.containerMenu).forceHeldSlot(hand);
        } else if (!action.equals("普通")) {
            assertSame(InteractionResult.FAIL, result);
            verify(event).setCancelled(true);
            if (action.startsWith("换槽")) {
                verify(player.containerMenu).forceSlot(slots, 4);
            }
        }
    }

    /** 原生拒放未改服务器库存，仍需回正操作手。原命中和邻格由原版处理，附格从服务器重读。 */
    @ParameterizedTest
    @EnumSource(InteractionHand.class)
    void refusedRefillCorrectsOnlyTheRealHandAndExtraBlockAfterVanillaReturns(InteractionHand hand) {
        boolean door = hand == OFF_HAND;
        var held = new ItemStack(door ? Items.OAK_DOOR : Items.STONE, 2);
        when(player.getItemInHand(hand)).thenReturn(held);
        player.connection = mock(ServerGamePacketListenerImpl.class);
        var target = hit.getBlockPos().above();
        var extra = target.above();
        when(level.isLoadedAndInBounds(extra)).thenReturn(true);
        when(level.getBlockState(extra)).thenReturn(Blocks.AIR.defaultBlockState());
        doAnswer(call -> {
            mode.firedInteract = true;
            FoliaPlacementSequence.refusedRefill(new UseOnContext(player, hand, hit), target, door ? extra : null);
            verifyNoInteractions(player.containerMenu, player.connection);
            return InteractionResult.FAIL;
        }).when(mode).useItemOn(player, level, held, hand, hit);
        try (var threads = mockStatic(TickThread.class)) {
            threads.when(() -> TickThread.isTickThreadFor(level, extra)).thenReturn(true);
            assertSame(InteractionResult.FAIL, sequence.useItemOn(mode, player, level, held, hand, hit, 30));
        }
        verify(player.containerMenu).forceHeldSlot(hand);
        if (door) {
            verify(player.connection).send(argThat(packet -> packet instanceof ClientboundBlockUpdatePacket update
                    && update.getPos().equals(extra) && update.getBlockState().is(Blocks.AIR)));
        }
        verifyNoMoreInteractions(player.containerMenu, player.connection);
        assertTrue(mode.firedInteract);
        assertEquals(2, held.getCount());
        assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 31)));
    }

    /** 同步监听器换槽后要从原槽读当前实值，不能覆盖合法变更或把新手持槽当作预测槽。 */
    @Test
    void selectionChangeResendsTheOriginalSlotAndSkipsUnloadedDestinations() {
        player.connection = mock(ServerGamePacketListenerImpl.class);
        player.containerMenu = mock(InventoryMenu.class);
        var shifted = hit.getBlockPos().east(3);
        doAnswer(call -> {
            when(slots.getSelectedSlot()).thenReturn(4);
            FoliaPlacementSequence.refusedRefill(new UseOnContext(player, MAIN_HAND, hit), shifted, null);
            return InteractionResult.FAIL;
        }).when(mode).useItemOn(player, level, stack, MAIN_HAND, hit);
        try (var threads = mockStatic(TickThread.class)) {
            threads.when(() -> TickThread.isTickThreadFor(level, shifted)).thenReturn(true);
            sequence.useItemOn(mode, player, level, stack, MAIN_HAND, hit, 10);
        }
        verify(player.containerMenu).forceSlot(slots, 0);
        verifyNoMoreInteractions(player.containerMenu);
        verifyNoInteractions(player.connection);
        verify(level, never()).getBlockState(shifted);
    }

    /** 独立调用、同位置的嵌套使用和断开的旧连接均不得触发其他操作的库存同步。 */
    @Test
    void refusesOnlyThePacketThatOwnsThePrediction() {
        player.connection = mock(ServerGamePacketListenerImpl.class);
        var original = new UseOnContext(player, MAIN_HAND, hit);
        var target = hit.getBlockPos().above();
        FoliaPlacementSequence.refusedRefill(original, target, null);
        doAnswer(call -> {
            var nested = new BlockHitResult(new Vec3(1.25, 65, -1.5), Direction.UP, hit.getBlockPos(), false);
            FoliaPlacementSequence.refusedRefill(new UseOnContext(player, MAIN_HAND, nested), target, null);
            FoliaPlacementSequence.refusedRefill(new UseOnContext(player, OFF_HAND, hit), target, null);
            return InteractionResult.FAIL;
        }).doAnswer(call -> {
            FoliaPlacementSequence.refusedRefill(original, target, null);
            when(actor.isConnected()).thenReturn(false);
            return InteractionResult.FAIL;
        }).when(mode).useItemOn(player, level, stack, MAIN_HAND, hit);
        sequence.useItemOn(mode, player, level, stack, MAIN_HAND, hit, 11);
        sequence.useItemOn(mode, player, level, stack, MAIN_HAND, hit, 12);
        verifyNoInteractions(player.containerMenu, player.connection);
    }

    /** 沿用包入口先匹配后续动作、再在原游戏模式返回前核对保护决定的顺序。 */
    private PlayerInteractEvent click(int number, Result block, Result item) {
        return click(number, event -> {
            event.setUseInteractedBlock(block);
            event.setUseItemInHand(item);
        });
    }

    private PlayerInteractEvent click(int number, Consumer<PlayerInteractEvent> listeners) {
        return click(number, hit, listeners);
    }

    private PlayerInteractEvent click(int number, BlockHitResult hit, Consumer<PlayerInteractEvent> listeners) {
        var held = player.getItemInHand(MAIN_HAND);
        var packet = new ServerboundUseItemOnPacket(MAIN_HAND, hit, number);
        assertFalse(sequence.follows(player, packet));
        var target = mock(Block.class);
        var world = actor.getWorld();
        when(target.getWorld()).thenReturn(world);
        when(target.getX()).thenReturn(hit.getBlockPos().getX());
        when(target.getY()).thenReturn(hit.getBlockPos().getY());
        when(target.getZ()).thenReturn(hit.getBlockPos().getZ());
        var event = new PlayerInteractEvent(actor, Action.RIGHT_CLICK_BLOCK, held.isEmpty() ? null : tool, target,
                BlockFace.UP, EquipmentSlot.HAND);
        doAnswer(call -> {
            listeners.accept(event);
            FoliaPlacementSequence.afterInteraction(player, hit, event, Blocks.GLASS.defaultBlockState(), false);
            mode.firedInteract = true;
            return InteractionResult.SUCCESS;
        }).when(mode).useItemOn(player, level, held, MAIN_HAND, hit);
        assertSame(InteractionResult.SUCCESS, sequence.useItemOn(mode, player, level, held, packet.hand(),
                packet.hitResult(), packet.sequence()));
        return event;
    }

    @ParameterizedTest
    @ValueSource(strings = {"block", "item", "stack", "spectator"})
    void refusedRemovalConsumesTheRealClickWithoutBeginningOrUsingTheOffhand(String change) {
        var removal = mock(IFoliaRemoval.class);
        var nested = mock(IFoliaRemoval.class);
        var result = click(35, event -> {
            assertTrue(Interaction.deferRemoval(event, removal));
            assertTrue(Interaction.deferRemoval(new PlayerInteractEvent(actor, Action.RIGHT_CLICK_BLOCK, tool,
                    event.getClickedBlock(), BlockFace.UP, EquipmentSlot.HAND), nested));
            switch (change) {
                case "block" -> event.setUseInteractedBlock(DENY);
                case "item" -> event.setUseItemInHand(DENY);
                case "stack" -> when(player.getItemInHand(MAIN_HAND)).thenReturn(stack.copy());
                case "spectator" -> when(player.gameMode()).thenReturn(net.minecraft.world.level.GameType.SPECTATOR);
            }
        });
        verify(removal).denied(change.equals("block") || change.equals("item"));
        verifyNoMoreInteractions(removal, nested);
        assertSame(DENY, result.useInteractedBlock());
        assertSame(DENY, result.useItemInHand());
        assertTrue(sequence.follows(player, new ServerboundUseItemPacket(MAIN_HAND, 36, 0, 0)));
        assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 37)));
        assertTrue(sequence.follows(player, new ServerboundUseItemPacket(OFF_HAND, 38, 0, 0)));
        assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 39)));
    }

    @ParameterizedTest
    @CsvSource({"DENY,ALLOW", "ALLOW,DENY"})
    void eitherFinalDenialVetoesTheWandAndTheOffhand(Result block, Result item) {
        try (var binding = FoliaPlacementUse.bind(tool::equals, actions::add, (sender, reason) -> {
            assertSame(actor, sender);
            rejected.add(reason);
        })) {
            var event = click(40, block, item);
            assertTrue(actions.isEmpty());
            assertEquals(List.of(Rejection.INTERACTION_DENIED), rejected);
            assertSame(DENY, event.useInteractedBlock());
            assertSame(DENY, event.useItemInHand());
            assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 41)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"slot", "stack", "count", "components", "offhand", "offCount", "offComponents"})
    void changedHandsTakePrecedenceOverAnExplicitDenial(String change) {
        try (var binding = FoliaPlacementUse.bind(tool::equals, actions::add, (sender, reason) -> rejected.add(reason))) {
            click(50, event -> {
                switch (change) {
                    case "slot" -> when(slots.getSelectedSlot()).thenReturn(1);
                    case "stack" -> when(player.getItemInHand(MAIN_HAND)).thenReturn(stack.copy());
                    case "count" -> stack.grow(1);
                    case "components" -> stack.set(DataComponents.CUSTOM_NAME, Component.literal("已改名"));
                    case "offhand" -> when(player.getItemInHand(OFF_HAND)).thenReturn(offhand.copy());
                    case "offCount" -> offhand.shrink(1);
                    case "offComponents" -> offhand.set(DataComponents.CUSTOM_NAME, Component.literal("已改名"));
                }
                if (change.equals("slot")) {
                    event.setUseItemInHand(DENY);
                }
            });
            assertTrue(actions.isEmpty());
            assertEquals(List.of(Rejection.CHANGED), rejected);
            assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 51)));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void staleClickCannotSendFeedbackToAnotherConnectionOrWorld(boolean disconnected) {
        try (var binding = FoliaPlacementUse.bind(tool::equals, actions::add, (sender, reason) -> rejected.add(reason))) {
            click(53, event -> {
                event.setUseInteractedBlock(DENY);
                if (disconnected) {
                    when(actor.isConnected()).thenReturn(false);
                } else {
                    var other = mock(ServerLevel.class);
                    when(player.level()).thenReturn(other);
                }
            });
            assertTrue(actions.isEmpty());
            assertTrue(rejected.isEmpty());
        }
    }

    @Test
    void lastWandIsUsedOnceAndAllThreeFollowupsCanCrossTicks() {
        try (var binding = FoliaPlacementUse.bind(tool::equals, event -> {
            actions.add(event);
            stack.shrink(1);
            when(tool.isEmpty()).thenReturn(true);
        }, (sender, reason) -> fail("合法点击不能被拒绝"))) {
            var event = click(80, DEFAULT, DEFAULT);
            assertTrue(stack.isEmpty());
            assertSame(DENY, event.useInteractedBlock());
            assertSame(DENY, event.useItemInHand());
            assertFalse(mode.firedInteract);
            verify(player.containerMenu).forceHeldSlot(MAIN_HAND);
            verify(player.containerMenu).forceHeldSlot(OFF_HAND);
            player.tickCount++;
            assertTrue(sequence.follows(player, new ServerboundUseItemPacket(MAIN_HAND, 81, 0, 0)));
            player.tickCount++;
            assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 82)));
            assertTrue(sequence.follows(player, new ServerboundUseItemPacket(OFF_HAND, 83, 0, 0)));
            assertFalse(sequence.follows(player, new ServerboundUseItemPacket(OFF_HAND, 84, 0, 0)));
            assertEquals(List.of(event), actions);
            verify(mode).useItemOn(player, level, stack, MAIN_HAND, hit);
        }
    }

    @Test
    void serverSlotChangeKeepsThePendingOffhandButExplicitSelectionResetsIt() {
        try (var binding = FoliaPlacementUse.bind(tool::equals, event -> {
            actions.add(event);
            when(slots.getSelectedSlot()).thenReturn(3);
        }, (sender, reason) -> fail("实际执行后的换槽不能追溯拒绝"))) {
            var first = click(10, DEFAULT, DEFAULT);
            player.tickCount++;
            assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 11)));
            assertTrue(sequence.follows(player, new ServerboundUseItemPacket(OFF_HAND, 12, 0, 0)));
            var second = click(13, DEFAULT, DEFAULT);
            sequence.reset();
            assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 14)));
            assertEquals(List.of(first, second), actions);
        }
    }

    @Test
    void rejectsReusedNumbersAndDifferentFacesAndLetsTheNextMainClickStartAgain() {
        try (var binding = FoliaPlacementUse.bind(tool::equals, actions::add,
                (sender, reason) -> fail("合法点击不能被拒绝"))) {
            var first = click(20, DEFAULT, DEFAULT);
            assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 20)));
            var second = click(21, DEFAULT, DEFAULT);
            var side = hit.withDirection(Direction.EAST);
            assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, side, 22)));
            var third = click(23, DEFAULT, DEFAULT);
            var fourth = click(24, DEFAULT, DEFAULT);
            assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 25)));
            assertEquals(List.of(first, second, third, fourth), actions);
        }
    }

    @Test
    void emptyMainHandCanClaimFourDistinctTargetsOnlyAfterApproval() {
        when(player.getItemInHand(MAIN_HAND)).thenReturn(ItemStack.EMPTY);
        var expected = new ArrayList<PlayerInteractEvent>();
        for (int x = 0; x < 4; x++) {
            var target = new BlockHitResult(new Vec3(x + 0.25, 65, -1.5), Direction.UP,
                    new BlockPos(x, 64, -2), false);
            int number = 80 + x * 2;
            var result = click(number, target, event -> {
                assertFalse(Interaction.dispatch(event, failure -> fail(failure), () ->
                        Interaction.defer(actor, event.getClickedBlock(), () -> actions.add(event))));
                assertEquals(expected, actions);
            });
            expected.add(result);
            assertEquals(expected, actions);
            assertSame(DENY, result.useInteractedBlock());
            assertSame(DENY, result.useItemInHand());
            assertFalse(mode.firedInteract);
            assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, target, number + 1)));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"ordinary", "block", "item", "slot", "stack", "stale"})
    void emptyMainHandWithoutAClaimLeavesVanillaAndOffhandIntact(String change) {
        when(player.getItemInHand(MAIN_HAND)).thenReturn(ItemStack.EMPTY);
        var result = click(90, event -> {
            if (change.equals("ordinary")) {
                return;
            }
            assertFalse(Interaction.dispatch(event, failure -> fail(failure), () ->
                    Interaction.defer(actor, event.getClickedBlock(),
                            () -> !change.equals("stale") && actions.add(event))));
            switch (change) {
                case "block" -> event.setUseInteractedBlock(DENY);
                case "item" -> event.setUseItemInHand(DENY);
                case "slot" -> when(slots.getSelectedSlot()).thenReturn(1);
                case "stack" -> when(player.getItemInHand(MAIN_HAND)).thenReturn(stack);
            }
        });
        assertTrue(actions.isEmpty());
        assertSame(change.equals("block") ? DENY : ALLOW, result.useInteractedBlock());
        assertSame(change.equals("item") ? DENY : DEFAULT, result.useItemInHand());
        assertTrue(mode.firedInteract);
        assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 91)));
        verifyNoInteractions(player.containerMenu);
    }

    @Test
    void emptyOffhandPassesThroughWithoutRegisteringACandidate() {
        var target = mock(Block.class);
        var event = new PlayerInteractEvent(actor, Action.RIGHT_CLICK_BLOCK, null, target,
                BlockFace.UP, EquipmentSlot.OFF_HAND);
        doAnswer(call -> {
            Interaction.dispatch(event, failure -> fail(failure), () -> {
                assertFalse(Interaction.defer(actor, target, () -> actions.add(event)));
                return false;
            });
            return InteractionResult.PASS;
        }).when(mode).useItemOn(player, level, ItemStack.EMPTY, OFF_HAND, hit);
        assertSame(InteractionResult.PASS, sequence.useItemOn(mode, player, level, ItemStack.EMPTY, OFF_HAND, hit, 92));
        verifyNoInteractions(player.containerMenu, slots);
    }

    @Test
    void approvedFieldConsumesOnlyItsOwnFollowupsAndKeepsTheNextClickIndependent() {
        stack.setItem(Items.IRON_SHOVEL);
        var result = click(100, event -> {
            var target = event.getClickedBlock();
            assertFalse(Interaction.dispatch(event, failure -> fail(failure), () ->
                    Interaction.defer(actor, target, () -> actions.add(event))));
            assertEquals(ALLOW, event.useInteractedBlock());
            assertEquals(DEFAULT, event.useItemInHand());
            var nested = new PlayerInteractEvent(actor, Action.RIGHT_CLICK_BLOCK, tool, target,
                    BlockFace.UP, EquipmentSlot.HAND);
            assertFalse(Interaction.dispatch(nested, failure -> fail(failure), () ->
                    Interaction.defer(actor, target, () -> actions.add(nested))));
            assertTrue(actions.isEmpty());
        });
        assertEquals(List.of(result), actions);
        assertSame(DENY, result.useInteractedBlock());
        assertSame(DENY, result.useItemInHand());
        assertFalse(mode.firedInteract);
        verify(player.containerMenu).forceHeldSlot(MAIN_HAND);
        verify(player.containerMenu).forceHeldSlot(OFF_HAND);
        assertTrue(sequence.follows(player, new ServerboundUseItemPacket(MAIN_HAND, 101, 0, 0)));
        player.tickCount++;
        assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 102)));
        assertTrue(sequence.follows(player, new ServerboundUseItemPacket(OFF_HAND, 103, 0, 0)));
        var next = click(104, DEFAULT, DEFAULT);
        assertEquals(DEFAULT, next.useInteractedBlock());
        assertTrue(mode.firedInteract);
        assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 105)));
        verifyNoMoreInteractions(player.containerMenu);
    }

    @Test
    void deferredFailureConsumesThisClickAndDoesNotRepeatTheOperation() {
        stack.setItem(Items.IRON_SHOVEL);
        var failure = new IllegalStateException("还田后反馈失败");
        var reported = new ArrayList<RuntimeException>();
        var result = click(158, event -> {
            assertFalse(Interaction.dispatch(event, reported::add,
                    () -> Interaction.defer(actor, event.getClickedBlock(), () -> {
                        actions.add(event);
                        throw failure;
                    })));
            assertTrue(reported.isEmpty());
        });
        assertEquals(List.of(result), actions);
        assertEquals(List.of(failure), reported);
        assertEquals(DENY, result.useInteractedBlock());
        assertEquals(DENY, result.useItemInHand());
        assertFalse(mode.firedInteract);
        assertTrue(sequence.follows(player, new ServerboundUseItemPacket(MAIN_HAND, 159, 0, 0)));
        assertTrue(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 160)));
        assertTrue(sequence.follows(player, new ServerboundUseItemPacket(OFF_HAND, 161, 0, 0)));
        assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 162)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"block", "item", "slot", "stack", "type", "count", "components", "world", "position",
            "otherEvent", "stale", "panel"})
    void unclaimedFieldsKeepVanillaInteractionAndHaveNoPendingOffhand(String change) {
        stack.setItem(Items.IRON_SHOVEL);
        var result = click(220, event -> {
            var target = event.getClickedBlock();
            if (change.equals("panel")) {
                assertTrue(Interaction.dispatch(event, failure -> fail(failure), () -> true));
                return;
            }
            var candidate = change.equals("otherEvent")
                    ? new PlayerInteractEvent(actor, Action.RIGHT_CLICK_BLOCK, tool, target,
                    BlockFace.UP, EquipmentSlot.HAND) : event;
            assertFalse(Interaction.dispatch(candidate, failure -> fail(failure),
                    () -> Interaction.defer(actor, target, () -> !change.equals("stale") && actions.add(candidate))));
            switch (change) {
                case "block" -> event.setUseInteractedBlock(DENY);
                case "item" -> event.setUseItemInHand(DENY);
                case "slot" -> when(slots.getSelectedSlot()).thenReturn(1);
                case "stack" -> {
                    var other = stack.copy();
                    when(player.getItemInHand(MAIN_HAND)).thenReturn(other);
                }
                case "type" -> {
                    var components = stack.getComponentsPatch();
                    stack.setItem(Items.IRON_PICKAXE);
                    assertEquals(components, stack.getComponentsPatch());
                    assertEquals(1, stack.getCount());
                }
                case "count" -> stack.grow(1);
                case "components" -> stack.set(DataComponents.CUSTOM_NAME, Component.literal("已改名"));
                case "world" -> {
                    var other = mock(ServerLevel.class);
                    when(player.level()).thenReturn(other);
                }
                case "position" -> when(target.getX()).thenReturn(2);
            }
        });
        assertTrue(actions.isEmpty());
        assertTrue(mode.firedInteract);
        assertSame(change.equals("block") ? DENY : ALLOW, result.useInteractedBlock());
        assertSame(change.equals("item") ? DENY : DEFAULT, result.useItemInHand());
        verifyNoInteractions(player.containerMenu);
        assertFalse(sequence.follows(player, new ServerboundUseItemOnPacket(OFF_HAND, hit, 221)));
    }

    @Test
    void closedBindingCannotDispatchOrRemoveItsReplacement() {
        FoliaPlacementUse old;
        PlayerInteractEvent event;
        try (var binding = FoliaPlacementUse.bind(tool::equals, actions::add,
                (sender, reason) -> fail("旧绑定不应再发反馈"))) {
            old = binding;
            event = click(30, DEFAULT, DEFAULT);
        }
        assertNull(FoliaPlacementUse.forTool(tool));
        var received = new ArrayList<PlayerInteractEvent>();
        try (var current = FoliaPlacementUse.bind(tool::equals, received::add,
                (sender, reason) -> fail("新绑定不应收到旧反馈"))) {
            old.dispatch(event);
            old.reject(actor, Rejection.CHANGED);
            old.close();
            assertSame(current, FoliaPlacementUse.forTool(tool));
            var next = click(31, DEFAULT, DEFAULT);
            assertEquals(List.of(event), actions);
            assertEquals(List.of(next), received);
        }
    }
}
