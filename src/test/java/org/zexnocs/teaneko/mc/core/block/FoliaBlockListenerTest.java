package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockGuard;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementEvents;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaPlacementUse;
import org.zexnocs.teaneko.mc.core.placement.bridge.IFoliaRemoval;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Handler;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 用实际注册的监听器和 Bukkit 取消分派规则验证放置、破坏与交互的权限边界。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.0.0
 * @version MC-1.12.0
 */
class FoliaBlockListenerTest {
    private static final NamespacedKey TYPE = new NamespacedKey("test", "component");
    private static final NamespacedKey GUARDED = new NamespacedKey("test", "guarded");
    private final FoliaItemService items = mock(FoliaItemService.class);
    private final IFoliaBlockDefinition definition = mock(IFoliaBlockDefinition.class);
    private final IFoliaBlockDefinition protectedBlock = mock(IFoliaBlockDefinition.class,
            withSettings().extraInterfaces(IFoliaBlockGuard.class));
    private final IFoliaBlockGuard guard = (IFoliaBlockGuard) protectedBlock;
    private final Material carrier = mock(Material.class);
    private ItemStack item;
    private ItemStack machine;
    private final Player player = mock(Player.class);
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private FoliaChunkDataFixture fixture;
    private MockedStatic<Material> materials;
    private FoliaBlockService service;
    private FoliaBlockListener listener;
    private Block block;

    @BeforeEach
    void prepare(@TempDir Path directory) throws IOException {
        var language = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("block.json");
        Files.writeString(language, """
                {"block.teaneko.unrecognized":"无法识别这件物品。"}
                """);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        fixture = new FoliaChunkDataFixture(0, 0);
        when(carrier.name()).thenReturn("STONE");
        when(carrier.isBlock()).thenReturn(true);
        when(carrier.isItem()).thenReturn(true);
        materials = mockStatic(Material.class, CALLS_REAL_METHODS);
        materials.when(() -> Material.valueOf("STONE")).thenReturn(carrier);
        block = fixture.block(1, 64, 2, carrier);
        when(definition.key()).thenReturn(TYPE);
        when(definition.carrier()).thenReturn(carrier);
        item = stack(1, 0);
        when(definition.drops(any(), any(), any())).thenCallRealMethod();
        when(items.create(TYPE, 1)).thenReturn(item);
        when(items.hasIdentity(item)).thenReturn(true);
        when(items.keyOf(item)).thenReturn(Optional.of(TYPE));
        when(protectedBlock.key()).thenReturn(GUARDED);
        when(guard.breakTool()).thenReturn(TYPE);
        when(protectedBlock.carrier()).thenReturn(carrier);
        when(protectedBlock.drops(any(), any(), any())).thenCallRealMethod();
        machine = stack(1, 0);
        when(items.create(GUARDED, 1)).thenReturn(machine);
        when(items.hasIdentity(machine)).thenReturn(true);
        when(items.keyOf(machine)).thenReturn(Optional.of(GUARDED));
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn("玩家");
        when(plugin.getName()).thenReturn("TeaNekoMC");
        when(plugin.namespace()).thenReturn("teanekomc");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        Server server = mock(Server.class);
        PluginManager manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        var execution = mock(FoliaExecutionService.class);
        when(execution.forEachLoadedChunk(any())).thenReturn(CompletableFuture.completedFuture(null));
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition, protectedBlock), items,
                execution, mock(FoliaBlockViews.class));
        service.initialize(plugin);
        var registered = ArgumentCaptor.forClass(Listener.class);
        verify(manager).registerEvents(registered.capture(), eq(plugin));
        listener = assertInstanceOf(FoliaBlockListener.class, registered.getValue());
    }

    @AfterEach
    void release() {
        service.close();
        materials.close();
        fixture.close();
    }

    @Test
    void placementRequiresFinalPermissionAndOnlyThenCreatesAnInstance() throws Exception {
        var cancelled = placement(item);
        cancelled.setCancelled(true);
        dispatch("validatePlacement", cancelled);
        dispatch("placed", cancelled);
        assertTrue(service.find(block).isEmpty());

        var deniedBuild = placement(item);
        deniedBuild.setBuild(false);
        dispatch("validatePlacement", deniedBuild);
        dispatch("placed", deniedBuild);
        assertTrue(service.find(block).isEmpty());

        var allowed = placement(item);
        dispatch("validatePlacement", allowed);
        dispatch("placed", allowed);
        assertFalse(allowed.isCancelled());
        var instance = service.find(block).orElseThrow();
        var placedItem = ArgumentCaptor.forClass(ItemStack.class);
        verify(definition).onPlaced(eq(block), eq(instance), placedItem.capture());
        assertNotSame(item, placedItem.getValue());
        assertEquals(1, placedItem.getValue().getAmount());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void nativePlacementWaitsForTheActualFinalStackCheck(boolean allowed) {
        var event = spy(new BlockPlaceEvent(block, mock(BlockState.class), block, item, player,
                true, EquipmentSlot.OFF_HAND));
        var checks = new AtomicInteger();
        doAnswer(call -> {
            dispatch("validatePlacement", event);
            dispatch("placed", event);
            assertTrue(service.find(block).isEmpty());
            verify(definition, never()).onPlaced(any(), any(), any());
            return true;
        }).when(event).callEvent();
        assertEquals(allowed, FoliaPlacementEvents.dispatch(event, () -> checks.incrementAndGet() == 1 || allowed));
        verify(event).callEvent();
        assertEquals(2, checks.get());
        assertEquals(!allowed, event.isCancelled());
        assertEquals(allowed, service.find(block).isPresent());
        verify(definition, times(allowed ? 1 : 0)).onPlaced(eq(block), any(), any());
    }

    @Test
    void finalDenialReleasesOnlyTheOuterReservationAndNeverPublishesAnIdentity() {
        when(guard.beginPlacement(eq(block), eq(player), any())).thenReturn(true);
        var event = spy(placement(machine));
        var nested = placement(item);
        var checks = new AtomicInteger();
        doAnswer(call -> {
            dispatch("validatePlacement", event);
            dispatch("placed", event);
            dispatch("placed", nested);
            verify(guard, never()).abortPlacement(any(), any(), anyBoolean());
            return true;
        }).when(event).callEvent();
        assertFalse(FoliaPlacementEvents.dispatch(event, () -> checks.incrementAndGet() == 1));
        verify(guard).abortPlacement(eq(FoliaBlockPosition.capture(block)), any(), eq(false));
        verify(protectedBlock, never()).onPlaced(any(), any(), any());
        assertTrue(service.find(block).isEmpty());
    }

    @Test
    void activePlacementToolTakesPriorityOverOpeningAnExtensionPanel() throws Exception {
        var instance = service.attach(block, TYPE, item);
        when(definition.onInteract(eq(block), eq(instance), any())).thenReturn(true);
        try (var binding = FoliaPlacementUse.bind(item::equals, event -> fail("只有原生事件返回后才能执行"),
                (player, reason) -> fail("方块监听器不能代替原生交互作出裁定"))) {
            var intercepted = interaction(EquipmentSlot.HAND);
            dispatch("interacted", intercepted);
            verify(definition, never()).onInteract(any(), any(), any());
            assertNotEquals(Event.Result.DENY, intercepted.useInteractedBlock());
        }
        dispatch("interacted", interaction(EquipmentSlot.HAND));
        verify(definition).onInteract(eq(block), eq(instance), any());
    }

    @Test
    void guardedPlacementRejectsBeforeAnyWriteAndCompletesOnlyAfterFinalAcceptance() throws Exception {
        var denied = placement(machine);
        dispatch("validatePlacement", denied);
        dispatch("placed", denied);
        assertTrue(denied.isCancelled());
        assertTrue(service.find(block).isEmpty());
        verify(protectedBlock, never()).onPlaced(any(), any(), any());
        verify(guard, never()).abortPlacement(any(), any(), anyBoolean());

        when(guard.beginPlacement(eq(block), eq(player), any())).thenReturn(true);
        var allowed = placement(machine);
        dispatch("validatePlacement", allowed);
        assertFalse(allowed.isCancelled());
        assertTrue(service.find(block).isEmpty());
        dispatch("placed", allowed);
        var instance = service.find(block).orElseThrow();
        assertEquals(GUARDED, instance.type());
        verify(protectedBlock).onPlaced(eq(block), eq(instance), any(ItemStack.class));
        verify(guard, never()).abortPlacement(any(), any(), anyBoolean());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void cancelledPlacementReleasesTheOriginalTicketWithoutMarkingItUncertain(boolean cancel) throws Exception {
        when(guard.beginPlacement(eq(block), eq(player), any())).thenReturn(true);
        var event = placement(machine);
        dispatch("validatePlacement", event);
        var ticket = ArgumentCaptor.forClass(UUID.class);
        verify(guard).beginPlacement(eq(block), eq(player), ticket.capture());
        if (cancel) {
            event.setCancelled(true);
        } else {
            event.setBuild(false);
        }
        dispatch("placed", event);
        verify(guard).abortPlacement(FoliaBlockPosition.capture(block), ticket.getValue(), false);
        assertTrue(service.find(block).isEmpty());
        verify(protectedBlock, never()).onPlaced(any(), any(), any());
    }

    @Test
    void failedPlacementRollsBackIdentityButPreservesUncertainTicket() throws Exception {
        when(guard.beginPlacement(eq(block), eq(player), any())).thenReturn(true);
        doThrow(new IllegalStateException("登记失败")).when(protectedBlock).onPlaced(eq(block), any(), any());
        var event = placement(machine);
        dispatch("validatePlacement", event);
        var ticket = ArgumentCaptor.forClass(UUID.class);
        verify(guard).beginPlacement(eq(block), eq(player), ticket.capture());
        dispatch("placed", event);
        verify(guard).abortPlacement(FoliaBlockPosition.capture(block), ticket.getValue(), true);
        assertTrue(service.find(block).isEmpty());
    }

    @Test
    void nestedCancelledPlacementAtTheSamePositionCannotStealTheOuterTicket() throws Exception {
        when(guard.beginPlacement(eq(block), eq(player), any())).thenReturn(true);
        var outer = placement(machine);
        dispatch("validatePlacement", outer);
        var nested = placement(machine);
        nested.setCancelled(true);
        dispatch("validatePlacement", nested);
        dispatch("placed", nested);
        verify(guard, never()).abortPlacement(any(), any(), anyBoolean());
        dispatch("placed", outer);
        assertEquals(GUARDED, service.find(block).orElseThrow().type());
        verify(protectedBlock).onPlaced(eq(block), any(), any());
    }

    @Test
    void placementProblemCancelsBeforeTheFirstPersistentWrite() throws Exception {
        when(definition.placementProblem(block)).thenReturn("需要湿润耕地。");
        var event = placement(item);
        dispatch("validatePlacement", event);
        dispatch("placed", event);
        assertTrue(event.isCancelled());
        verify(player).sendMessage("需要湿润耕地。");
        verify(definition, never()).onPlaced(any(), any(), any());
        assertTrue(service.find(block).isEmpty());
    }

    @Test
    void unregisteredAndUnrecognizableItemIdentitiesCannotCreateBlocks() throws Exception {
        when(items.keyOf(item)).thenReturn(Optional.of(new NamespacedKey("missing", "component")));
        var unknown = placement(item);
        dispatch("validatePlacement", unknown);
        dispatch("placed", unknown);
        assertTrue(unknown.isCancelled());
        assertTrue(service.find(block).isEmpty());

        when(items.keyOf(item)).thenThrow(new IllegalArgumentException("物品身份损坏。"));
        var damaged = placement(item);
        dispatch("validatePlacement", damaged);
        dispatch("placed", damaged);
        assertTrue(damaged.isCancelled());
        verify(player).sendMessage("无法识别这件物品。");
        assertTrue(service.find(block).isEmpty());
        verify(definition, never()).onPlaced(any(), any(), any());
    }

    @Test
    void ordinaryPlacementEndsThePreviousManagedInstance() throws Exception {
        var old = service.attach(block, TYPE, null);
        ItemStack ordinary = mock(ItemStack.class);
        var event = placement(ordinary);
        dispatch("validatePlacement", event);
        dispatch("placed", event);
        assertTrue(service.find(block).isEmpty());
        verify(definition).onRemoved(block, old, FoliaBlockRemoval.REPLACED);
        verify(definition, times(1)).onPlaced(any(), any(), any());
    }

    @Test
    void breakingSuppressesVanillaDropsAndDeliversTheCustomDropOnlyOnce() throws Exception {
        var instance = service.attach(block, TYPE, null);
        var event = new BlockBreakEvent(block, player);
        dispatch("prepareBreak", event);
        assertFalse(event.isDropItems());
        dispatch("broken", event);
        dispatch("broken", event);
        assertTrue(service.find(block).isEmpty());
        verify(definition).onRemoved(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
        var dropped = ArgumentCaptor.forClass(ItemStack.class);
        verify(fixture.world).dropItemNaturally(any(), dropped.capture());
        assertNotSame(item, dropped.getValue());
        assertEquals(1, dropped.getValue().getAmount());
        assertEquals(item.getType(), dropped.getValue().getType());
    }

    /** 没有本次原生拆除票时，后置插件反取消也不能把左键或程序破坏变成拆机。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void lateUncancelCannotAuthorizeOrdinaryMining(boolean cancelled) {
        var instance = service.attach(block, GUARDED, null);
        var event = spy(new BlockBreakEvent(block, player));
        event.setCancelled(cancelled);
        doAnswer(call -> {
            dispatch("prepareBreak", event);
            assertTrue(event.isCancelled());
            event.setCancelled(false);
            dispatch("broken", event);
            return true;
        }).when(event).callEvent();
        assertFalse(FoliaPlacementUse.dispatchBreak(event, null));
        assertTrue(event.isCancelled());
        verify(guard, never()).beginBreak(any(), any(), any());
        verify(protectedBlock, never()).drops(any(), any(), any());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
        assertEquals(instance, service.find(block).orElseThrow());
    }

    @Test
    void onlyMainHandToolWithOriginalPacketCanRequestRemoval() throws Exception {
        var instance = service.attach(block, GUARDED, null);
        when(player.getInventory()).thenReturn(mock(PlayerInventory.class));
        var input = new FoliaPlacementUse.Interaction();
        var ordinary = new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, machine, block,
                BlockFace.UP, EquipmentSlot.HAND);
        input.scope().call(() -> {
            dispatch("interacted", ordinary);
            var off = interaction(EquipmentSlot.OFF_HAND);
            dispatch("interacted", off);
            assertNull(input.takeRemoval(ordinary));
            assertNull(input.takeRemoval(off));
            return null;
        });
        var tool = interaction(EquipmentSlot.HAND);
        dispatch("interacted", tool);
        assertEquals(Event.Result.DENY, tool.useItemInHand());
        assertEquals(Event.Result.DENY, tool.useInteractedBlock());
        verify(guard).breakRejected(player, IFoliaBlockGuard.Rejection.BLOCKED);
        verify(protectedBlock).onInteract(eq(block), eq(instance), any());
        verify(guard, never()).beginBreak(any(), any(), any());
    }

    /** 复用真实主手分发与候选领取，另一事件和重复领取不能借用同一请求。 */
    private IFoliaRemoval removal() throws EventException {
        var inventory = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getItemInMainHand()).thenReturn(item);
        when(player.isConnected()).thenReturn(true);
        when(player.getWorld()).thenReturn(fixture.world);
        var event = interaction(EquipmentSlot.HAND);
        var input = new FoliaPlacementUse.Interaction();
        return input.scope().call(() -> {
            dispatch("interacted", event);
            assertNull(input.takeRemoval(interaction(EquipmentSlot.HAND)));
            var request = input.takeRemoval(event);
            assertNotNull(request);
            assertNull(input.takeRemoval(event));
            assertTrue(input.claimed());
            return request;
        });
    }

    @Test
    void onlyPhysicalRemovalFinishesAndNoNestedEventCanConsumeThePermit() throws Exception {
        var instance = service.attach(block, GUARDED, null);
        when(guard.beginBreak(block, instance, player)).thenReturn(true);
        when(guard.verifyBreak(block, instance, player)).thenReturn(true);
        var request = removal();
        assertTrue(request.begin());
        assertFalse(request.begin());
        var event = spy(new BlockBreakEvent(block, player));
        doAnswer(call -> {
            var nested = new BlockBreakEvent(block, player);
            dispatch("prepareBreak", nested);
            dispatch("broken", nested);
            assertTrue(nested.isCancelled());
            dispatch("prepareBreak", event);
            dispatch("broken", event);
            return !event.isCancelled();
        }).when(event).callEvent();
        assertTrue(FoliaPlacementUse.dispatchBreak(event, request));
        assertTrue(event.isDropItems());
        assertEquals(instance, service.find(block).orElseThrow());
        assertTrue(request.verify());
        when(block.getType()).thenReturn(Material.AIR);
        assertThrows(IllegalStateException.class, () -> service.detach(block, FoliaBlockRemoval.REPLACED));
        request.removed();
        request.abort();
        verify(guard, never()).abortBreak(any(), any());
        verify(protectedBlock).onRemoved(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
        verify(fixture.world, never()).dropItemNaturally(any(), any());
        assertTrue(service.find(block).isEmpty());
    }

    @Test
    void finalVetoAndSlotChangesReleaseOnlyTheOriginalPermit() throws Exception {
        var instance = service.attach(block, GUARDED, null);
        when(guard.beginBreak(block, instance, player)).thenReturn(true);
        var request = removal();
        assertTrue(request.begin());
        var event = spy(new BlockBreakEvent(block, player));
        doAnswer(call -> {
            dispatch("prepareBreak", event);
            dispatch("broken", event);
            event.setCancelled(true);
            return false;
        }).when(event).callEvent();
        assertFalse(FoliaPlacementUse.dispatchBreak(event, request));
        request.abort();
        request.abort();
        var switched = removal();
        assertTrue(switched.begin());
        when(player.getInventory().getHeldItemSlot()).thenReturn(1);
        assertFalse(switched.verify());
        switched.abort();
        verify(guard, times(2)).abortBreak(FoliaBlockPosition.capture(block), instance);
        verify(guard, never()).verifyBreak(any(), any(), any());
        assertEquals(instance, service.find(block).orElseThrow());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
    }

    @Test
    void failedHandoffPropagatesAndCannotReopenOrPayAnUncertainBreak() throws Exception {
        var instance = service.attach(block, GUARDED, null);
        when(guard.beginBreak(block, instance, player)).thenReturn(true);
        when(guard.verifyBreak(block, instance, player)).thenReturn(true);
        var request = removal();
        assertTrue(request.begin());
        assertTrue(request.verify());
        var failure = assertThrows(IllegalStateException.class, request::removed);
        request.abort();
        verify(guard).failBreak(instance, failure);
        verify(guard, never()).abortBreak(any(), any());
        verify(protectedBlock, never()).onRemoved(any(), any(), any());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
        assertEquals(instance, service.find(block).orElseThrow());
    }

    @Test
    void staleGuardedBreakReleasesOnlyTheOriginalInstance() throws Exception {
        var original = service.attach(block, GUARDED, null);
        when(guard.beginBreak(block, original, player)).thenReturn(true);
        var request = removal();
        assertTrue(request.begin());
        service.detach(block, FoliaBlockRemoval.REPLACED);
        var current = service.attach(block, GUARDED, null);
        assertFalse(request.verify());
        request.abort();
        verify(guard).abortBreak(FoliaBlockPosition.capture(block), original);
        verify(guard, never()).abortBreak(any(), eq(current));
        assertEquals(current, service.find(block).orElseThrow());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
    }

    @Test
    void protectionBeforeOrAfterPreparationPreservesTheBlockAndItsDrop() throws Exception {
        var instance = service.attach(block, TYPE, null);
        clearInvocations(items);
        var cancelled = new BlockBreakEvent(block, player);
        cancelled.setCancelled(true);
        dispatch("prepareBreak", cancelled);
        dispatch("broken", cancelled);
        verifyNoInteractions(items);
        assertEquals(instance, service.find(block).orElseThrow());

        var protectedLater = new BlockBreakEvent(block, player);
        dispatch("prepareBreak", protectedLater);
        protectedLater.setCancelled(true);
        dispatch("broken", protectedLater);
        assertEquals(instance, service.find(block).orElseThrow());
        verify(definition, never()).onRemoved(any(), any(), any());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
    }

    @Test
    void replacedInstanceCannotReceiveAPreviousBreakPlansDrop() throws Exception {
        var old = service.attach(block, TYPE, null);
        var event = new BlockBreakEvent(block, player);
        dispatch("prepareBreak", event);
        service.detach(block, FoliaBlockRemoval.REPLACED);
        var current = service.attach(block, TYPE, null);
        dispatch("broken", event);
        assertNotEquals(old.instanceId(), current.instanceId());
        assertEquals(current, service.find(block).orElseThrow());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
        verify(definition, never()).onRemoved(block, current, FoliaBlockRemoval.PLAYER_BREAK);
    }

    @Test
    void creativeBreakEndsTheInstanceWithoutCreatingADrop() throws Exception {
        service.attach(block, TYPE, null);
        when(player.getGameMode()).thenReturn(GameMode.CREATIVE);
        clearInvocations(items);
        var event = new BlockBreakEvent(block, player);
        dispatch("prepareBreak", event);
        dispatch("broken", event);
        assertTrue(service.find(block).isEmpty());
        verifyNoInteractions(items);
        verify(fixture.world, never()).dropItemNaturally(any(), any());
        verify(definition, never()).drops(any(), any(), any());
    }

    @Test
    void sourceStateSurvivesPlacementAndCustomDropWithoutMutatingTheHeldStack() throws Exception {
        ItemStack source = stack(48, 17);
        when(items.hasIdentity(source)).thenReturn(true);
        when(items.keyOf(source)).thenReturn(Optional.of(TYPE));
        var damage = new FoliaBlockState<>(service, new NamespacedKey("test", "damage"),
                PersistentDataType.INTEGER);
        doAnswer(call -> {
            ItemStack placed = call.getArgument(2);
            assertNotSame(source, placed);
            assertEquals(1, placed.getAmount());
            damage.write(call.getArgument(0), call.getArgument(1),
                    ((Damageable) placed.getItemMeta()).getDamage());
            placed.setAmount(7);
            return null;
        }).when(definition).onPlaced(eq(block), any(), any());
        doAnswer(call -> List.of(stack(1, damage.read(block, call.getArgument(1)).orElseThrow())))
                .when(definition).drops(eq(block), any(), any());
        doAnswer(call -> {
            assertTrue(damage.remove(block, call.getArgument(1)));
            return null;
        }).when(definition).onRemoved(eq(block), any(), eq(FoliaBlockRemoval.PLAYER_BREAK));

        var placed = placement(source);
        dispatch("validatePlacement", placed);
        dispatch("placed", placed);
        var instance = service.find(block).orElseThrow();
        assertEquals(48, source.getAmount());
        assertEquals(17, damage.read(block, instance).orElseThrow());
        clearInvocations(items);
        var breaking = new BlockBreakEvent(block, player);
        dispatch("prepareBreak", breaking);
        dispatch("broken", breaking);
        dispatch("broken", breaking);

        assertFalse(breaking.isCancelled());
        assertTrue(damage.read(block, instance).isEmpty());
        verify(items, never()).create(any(), anyInt());
        var dropped = ArgumentCaptor.forClass(ItemStack.class);
        verify(fixture.world).dropItemNaturally(any(), dropped.capture());
        assertEquals(1, dropped.getValue().getAmount());
        assertEquals(17, ((Damageable) dropped.getValue().getItemMeta()).getDamage());
    }

    @Test
    void invalidDropDefinitionsCancelBreakWithoutClearingInstanceState() throws Exception {
        var instance = service.attach(block, TYPE, null);
        var state = new FoliaBlockState<>(service, new NamespacedKey("test", "progress"),
                PersistentDataType.INTEGER);
        state.write(block, instance, 9);
        for (List<ItemStack> invalid : Arrays.asList(null, Arrays.asList((ItemStack) null),
                List.of(stack(0, 0)), List.of(stack(65, 0)))) {
            doReturn(invalid).when(definition).drops(any(), any(), any());
            var breaking = new BlockBreakEvent(block, player);
            dispatch("prepareBreak", breaking);
            dispatch("broken", breaking);
            assertTrue(breaking.isCancelled());
            assertEquals(instance, service.find(block).orElseThrow());
            assertEquals(9, state.read(block, instance).orElseThrow());
        }
        verify(definition, never()).onRemoved(any(), any(), any());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
    }

    @Test
    void preparedDropsRemainIndependentUntilTheFinalBreakDecision() throws Exception {
        service.attach(block, TYPE, null);
        var first = stack(2, 0);
        var second = stack(1, 9);
        doReturn(List.of(first, second)).when(definition).drops(any(), any(), any());
        var breaking = new BlockBreakEvent(block, player);
        dispatch("prepareBreak", breaking);
        first.setAmount(64);
        second.setAmount(0);
        dispatch("broken", breaking);
        dispatch("broken", breaking);

        var delivered = ArgumentCaptor.forClass(ItemStack.class);
        verify(fixture.world, times(2)).dropItemNaturally(any(), delivered.capture());
        assertEquals(List.of(2, 1), delivered.getAllValues().stream().map(ItemStack::getAmount).toList());
        assertEquals(9, ((Damageable) delivered.getAllValues().get(1).getItemMeta()).getDamage());
    }

    @Test
    void suppressedOrExplicitlyEmptyDropsDoNotCreateItems() throws Exception {
        service.attach(block, TYPE, null);
        clearInvocations(items);
        var suppressed = new BlockBreakEvent(block, player);
        suppressed.setDropItems(false);
        dispatch("prepareBreak", suppressed);
        dispatch("broken", suppressed);
        verify(definition, never()).drops(any(), any(), any());
        verifyNoInteractions(items);
        assertTrue(service.find(block).isEmpty());

        service.attach(block, TYPE, null);
        doReturn(List.of()).when(definition).drops(any(), any(), any());
        var empty = new BlockBreakEvent(block, player);
        dispatch("prepareBreak", empty);
        dispatch("broken", empty);
        assertFalse(empty.isCancelled());
        assertTrue(service.find(block).isEmpty());
        verify(fixture.world, never()).dropItemNaturally(any(), any());
    }

    @Test
    void interactionRespectsProtectionAndPassesOnlyTheMainHandSnapshot() throws Exception {
        var instance = service.attach(block, TYPE, null);
        when(definition.onInteract(eq(block), eq(instance), any())).thenReturn(true);
        var denied = interaction(EquipmentSlot.HAND);
        denied.setUseInteractedBlock(Event.Result.DENY);
        dispatch("interacted", denied);
        dispatch("interacted", interaction(EquipmentSlot.OFF_HAND));
        verify(definition, never()).onInteract(any(), any(), any());

        when(player.isSneaking()).thenReturn(true);
        var allowed = interaction(EquipmentSlot.HAND);
        allowed.setUseItemInHand(Event.Result.DENY);
        dispatch("interacted", allowed);
        var input = ArgumentCaptor.forClass(FoliaBlockInteraction.class);
        verify(definition).onInteract(eq(block), eq(instance), input.capture());
        assertEquals(player.getUniqueId(), input.getValue().player().uuid());
        assertTrue(input.getValue().sneaking());
        assertFalse(input.getValue().itemAllowed());
        assertEquals(Event.Result.DENY, allowed.useInteractedBlock());
        assertEquals(Event.Result.DENY, allowed.useItemInHand());
    }

    @Test
    void deferredInteractionFailureIsReportedOnceWithoutRestoringAnAlreadyDetachedBlock() throws Exception {
        var instance = service.attach(block, TYPE, null);
        var event = interaction(EquipmentSlot.HAND);
        var failure = new IllegalStateException("解除身份后的反馈失败");
        var handler = mock(Handler.class);
        var logger = plugin.getLogger();
        logger.addHandler(handler);
        try {
            when(definition.onInteract(eq(block), eq(instance), any())).thenAnswer(call ->
                    FoliaPlacementUse.Interaction.defer(player, block, () -> {
                        assertEquals(instance, service.detach(block, FoliaBlockRemoval.PROGRAMMATIC).orElseThrow());
                        throw failure;
                    }));
            var input = new FoliaPlacementUse.Interaction();
            input.scope().call(() -> {
                dispatch("interacted", event);
                assertEquals(instance, service.find(block).orElseThrow());
                assertNotEquals(Event.Result.DENY, event.useInteractedBlock());
                assertNotEquals(Event.Result.DENY, event.useItemInHand());
                assertTrue(input.commit(event));
                assertFalse(input.commit(event));
                return null;
            });
            assertTrue(input.claimed());
            assertTrue(service.find(block).isEmpty());
            assertEquals(Event.Result.DENY, event.useInteractedBlock());
            assertEquals(Event.Result.DENY, event.useItemInHand());
            verify(player).sendMessage(FoliaMessages.bundled("block").text("block.teaneko.interaction_failed"));
            verify(handler).publish(argThat(record -> record.getThrown() == failure
                    && "执行扩展方块交互失败。".equals(record.getMessage())));
        } finally {
            logger.removeHandler(handler);
        }
    }

    @Test
    void ordinaryMultiPlacementClearsEveryOverwrittenPositionButCustomMultiPlacementIsRejected()
            throws Exception {
        Block second = fixture.block(1, 65, 2, carrier);
        var firstInstance = service.attach(block, TYPE, null);
        var secondInstance = service.attach(second, TYPE, null);
        BlockState firstState = mock(BlockState.class);
        BlockState secondState = mock(BlockState.class);
        when(firstState.getBlock()).thenReturn(block);
        when(secondState.getBlock()).thenReturn(second);
        var states = List.of(firstState, secondState);
        var custom = new BlockMultiPlaceEvent(states, block, item, player, true, EquipmentSlot.HAND);
        dispatch("validatePlacement", custom);
        dispatch("placed", custom);
        assertTrue(custom.isCancelled());
        assertEquals(firstInstance, service.find(block).orElseThrow());
        assertEquals(secondInstance, service.find(second).orElseThrow());

        var ordinary = new BlockMultiPlaceEvent(states, block, mock(ItemStack.class), player, true,
                EquipmentSlot.HAND);
        dispatch("validatePlacement", ordinary);
        dispatch("placed", ordinary);
        assertFalse(ordinary.isCancelled());
        assertTrue(service.find(block).isEmpty());
        assertTrue(service.find(second).isEmpty());
        verify(definition).onRemoved(block, firstInstance, FoliaBlockRemoval.REPLACED);
        verify(definition).onRemoved(second, secondInstance, FoliaBlockRemoval.REPLACED);
    }

    @Test
    void singleAndMultiPlacementCannotReplaceAGuardedMember() throws Exception {
        var protectedInstance = service.attach(block, GUARDED, null);
        var ordinary = placement(mock(ItemStack.class));
        dispatch("validatePlacement", ordinary);
        dispatch("placed", ordinary);
        assertTrue(ordinary.isCancelled());
        assertEquals(protectedInstance, service.find(block).orElseThrow());

        var neighbor = fixture.block(1, 63, 2, carrier);
        var neighborInstance = service.attach(neighbor, TYPE, null);
        var first = mock(BlockState.class);
        var second = mock(BlockState.class);
        when(first.getBlock()).thenReturn(neighbor);
        when(second.getBlock()).thenReturn(block);
        var multi = new BlockMultiPlaceEvent(List.of(first, second), neighbor, mock(ItemStack.class), player,
                true, EquipmentSlot.HAND);
        dispatch("validatePlacement", multi);
        dispatch("placed", multi);
        assertTrue(multi.isCancelled());
        assertEquals(protectedInstance, service.find(block).orElseThrow());
        assertEquals(neighborInstance, service.find(neighbor).orElseThrow());
        verify(protectedBlock, never()).onRemoved(any(), any(), any());
        verify(definition, never()).onRemoved(any(), any(), any());
    }

    /** 空气格没有身份时也必须保留原号。直接带标加载与在线移块使用同一个持久字段。 */
    @Test
    void pendingReceiptBlocksOrdinaryAndMultiPlacementAcrossReloadUntilErased() throws Exception {
        var marker = new FoliaBlockField<>(new NamespacedKey("test", "retired"), PersistentDataType.STRING);
        var position = FoliaBlockPosition.capture(block);
        // 直接恢复已存的局部坐标键，不能靠本次运行写入时额外登记位置。
        fixture.data.set(new NamespacedKey("test", "block/0000004012/retired"),
                PersistentDataType.STRING, "撤除|原号");
        try (var persistence = new FoliaBlockPersistence(service, mock(FoliaExecutionService.class),
                mock(FoliaStorageService.class))) {
            persistence.protectRemovals(marker, "撤除|");
            var stone = placement(mock(ItemStack.class));
            dispatch("validatePlacement", stone);
            dispatch("placed", stone);
            assertTrue(stone.isCancelled());
            assertThrows(IllegalStateException.class, () -> service.attach(block, TYPE, null));
            listener.unloaded(new ChunkUnloadEvent(fixture.chunk, true));
            listener.loaded(new ChunkLoadEvent(fixture.chunk, false));
            var dirt = mock(BlockData.class);
            when(dirt.getMaterial()).thenReturn(Material.DIRT);
            var carried = new EntityChangeBlockEvent(mock(Enderman.class), block, dirt);
            dispatch("protectFromReplacement", carried);
            assertTrue(carried.isCancelled());
            var neighbor = fixture.block(1, 63, 2, carrier);
            var lower = mock(BlockState.class);
            var upper = mock(BlockState.class);
            when(lower.getBlock()).thenReturn(neighbor);
            when(upper.getBlock()).thenReturn(block);
            var door = new BlockMultiPlaceEvent(List.of(lower, upper), neighbor, mock(ItemStack.class),
                    player, true, EquipmentSlot.HAND);
            dispatch("validatePlacement", door);
            assertTrue(door.isCancelled());
            assertEquals("撤除|原号", marker.read(fixture.chunk, position).orElseThrow());
            var other = new BlockPlaceEvent(neighbor, lower, block, mock(ItemStack.class),
                    player, true, EquipmentSlot.HAND);
            dispatch("validatePlacement", other);
            assertFalse(other.isCancelled());
            assertTrue(marker.remove(fixture.chunk, position));
            var reuse = placement(mock(ItemStack.class));
            dispatch("validatePlacement", reuse);
            assertFalse(reuse.isCancelled());
            marker.write(fixture.chunk, position, "旧式|无需空气证明");
            assertEquals(TYPE, service.attach(block, TYPE, null).type());
        }
    }

    /** 同步移块中空气已出现，旧身份尚未撤。落沙应走原生写失败路径，取消落地事件会吞掉它。 */
    @Test
    void fallingBlockDuringRealRemovalCannotStealOldIdentityOrBeCancelled() throws Exception {
        var instance = service.attach(block, GUARDED, null);
        when(guard.beginBreak(block, instance, player)).thenReturn(true);
        when(guard.verifyBreak(block, instance, player)).thenReturn(true);
        try (var persistence = new FoliaBlockPersistence(service, mock(FoliaExecutionService.class),
                mock(FoliaStorageService.class))) {
            persistence.protectRemovals(new FoliaBlockField<>(new NamespacedKey("test", "retired"),
                    PersistentDataType.STRING), "撤除|");
            var request = removal();
            assertTrue(request.begin());
            assertTrue(request.verify());
            when(block.getType()).thenReturn(Material.AIR);
            var data = mock(BlockData.class);
            when(data.getMaterial()).thenReturn(Material.SAND);
            var landing = new EntityChangeBlockEvent(mock(FallingBlock.class), block, data);
            dispatch("protectFromReplacement", landing);
            dispatch("entityChanged", landing);
            assertFalse(landing.isCancelled());
            assertEquals(instance, service.find(block).orElseThrow());
            request.removed();
            verify(protectedBlock).onRemoved(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
        }
    }

    @Test
    void burningFadingAndEntityReplacementCannotDestroyAGuardedInstance() throws Exception {
        var instance = service.attach(block, GUARDED, null);
        var fire = new BlockBurnEvent(block, null);
        dispatch("protectFromFire", fire);
        dispatch("burned", fire);
        assertTrue(fire.isCancelled());
        var newState = mock(BlockState.class);
        when(newState.getType()).thenReturn(Material.AIR);
        var fade = new BlockFadeEvent(block, newState);
        dispatch("protectFromFading", fade);
        dispatch("faded", fade);
        assertTrue(fade.isCancelled());
        var data = mock(BlockData.class);
        when(data.getMaterial()).thenReturn(Material.AIR);
        var replace = new EntityChangeBlockEvent(mock(Entity.class), block, data);
        dispatch("protectFromReplacement", replace);
        dispatch("entityChanged", replace);
        assertTrue(replace.isCancelled());
        assertEquals(instance, service.find(block).orElseThrow());
        verify(protectedBlock, never()).onRemoved(any(), any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void explosionsExcludeOnlyProtectedBlocksAndRespectTheFinalList(boolean entity) throws Exception {
        var guarded = service.attach(block, GUARDED, null);
        var neighbor = fixture.block(1, 65, 2, carrier);
        var ordinary = service.attach(neighbor, TYPE, null);
        var excluded = fixture.block(1, 66, 2, carrier);
        var spared = service.attach(excluded, TYPE, null);
        var affected = new ArrayList<>(List.of(neighbor, block, excluded));
        Event explosion;
        if (entity) {
            var event = mock(EntityExplodeEvent.class);
            when(event.blockList()).thenReturn(affected);
            explosion = event;
        } else {
            var event = mock(BlockExplodeEvent.class);
            when(event.blockList()).thenReturn(affected);
            explosion = event;
        }
        dispatch("protectFromExplosion", explosion);
        assertEquals(List.of(neighbor, excluded), affected);
        affected.remove(excluded);
        dispatch("exploded", explosion);
        assertEquals(guarded, service.find(block).orElseThrow());
        assertEquals(spared, service.find(excluded).orElseThrow());
        assertTrue(service.find(neighbor).isEmpty());
        verify(protectedBlock, never()).onRemoved(any(), any(), any());
        verify(definition).onRemoved(neighbor, ordinary, FoliaBlockRemoval.EXPLOSION);
    }

    @Test
    void pistonMovementIsCancelledForBothManagedAndDamagedState() throws Exception {
        service.attach(block, TYPE, null);
        var extending = new BlockPistonExtendEvent(block, List.of(block), BlockFace.UP);
        dispatch("pistonExtended", extending);
        assertTrue(extending.isCancelled());
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"),
                PersistentDataType.STRING);
        identities.write(fixture.chunk, FoliaBlockPosition.capture(block), "损坏的身份");
        var retracting = new BlockPistonRetractEvent(block, List.of(block), BlockFace.DOWN);
        dispatch("pistonRetracted", retracting);
        assertTrue(retracting.isCancelled());
        assertEquals("损坏的身份", identities.read(fixture.chunk, FoliaBlockPosition.capture(block)).orElseThrow());
    }

    private BlockPlaceEvent placement(ItemStack placedItem) {
        return new BlockPlaceEvent(block, mock(BlockState.class), block, placedItem, player, true,
                EquipmentSlot.HAND);
    }

    private PlayerInteractEvent interaction(EquipmentSlot hand) {
        return new PlayerInteractEvent(player, Action.RIGHT_CLICK_BLOCK, item, block, BlockFace.UP, hand);
    }

    /** 独立物品副本保留测试用耐久，数量按各副本独立变化。 */
    private ItemStack stack(int initialAmount, int damage) {
        var amount = new AtomicInteger(initialAmount);
        var stack = mock(ItemStack.class);
        when(stack.getType()).thenReturn(carrier);
        when(stack.getAmount()).thenAnswer(call -> amount.get());
        when(stack.isEmpty()).thenAnswer(call -> amount.get() <= 0);
        when(stack.getMaxStackSize()).thenReturn(64);
        doAnswer(call -> {
            amount.set(call.getArgument(0));
            return null;
        }).when(stack).setAmount(anyInt());
        when(stack.getItemMeta()).thenAnswer(call -> {
            var meta = mock(Damageable.class);
            when(meta.getDamage()).thenReturn(damage);
            return meta;
        });
        when(stack.clone()).thenAnswer(call -> stack(amount.get(), damage));
        return stack;
    }

    /** 使用生产注解与 Bukkit 的 RegisteredListener 执行取消过滤，避免绕过事件入口约束。 */
    private void dispatch(String name, Event event) throws EventException {
        var method = Arrays.stream(FoliaBlockListener.class.getMethods())
                .filter(candidate -> candidate.getName().equals(name) && candidate.getParameterCount() == 1
                        && candidate.getParameterTypes()[0].isInstance(event))
                .findFirst().orElseThrow();
        var annotation = method.getAnnotation(EventHandler.class);
        var registered = new RegisteredListener(listener, (target, incoming) -> {
            try {
                method.invoke(target, incoming);
            } catch (ReflectiveOperationException failure) {
                throw new EventException(failure);
            }
        }, annotation.priority(), plugin, annotation.ignoreCancelled());
        registered.callEvent(event);
    }
}
