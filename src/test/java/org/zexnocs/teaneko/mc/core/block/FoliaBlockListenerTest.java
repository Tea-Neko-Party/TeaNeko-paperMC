package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInteraction;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 用实际注册的监听器和 Bukkit 取消分派规则验证放置、破坏与交互的权限边界。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.0.0
 * @version MC-1.5.0
 */
class FoliaBlockListenerTest {
    private static final NamespacedKey TYPE = new NamespacedKey("test", "component");
    private final FoliaItemService items = mock(FoliaItemService.class);
    private final IFoliaBlockDefinition definition = mock(IFoliaBlockDefinition.class);
    private final Material carrier = mock(Material.class);
    private ItemStack item;
    private final Player player = mock(Player.class);
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private FoliaChunkDataFixture fixture;
    private MockedStatic<Material> materials;
    private FoliaBlockService service;
    private FoliaBlockListener listener;
    private Block block;

    @BeforeEach
    void prepare() {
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
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition), items, execution, mock(FoliaBlockViews.class));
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
