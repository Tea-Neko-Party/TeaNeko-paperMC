package org.zexnocs.teaneko.mc.core.block;

import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 通过注册、持久字段恢复及受控区域任务验证实例生命周期，不依赖真实服务器 tick。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaBlockServiceTest {
    private static final NamespacedKey TYPE = new NamespacedKey("test", "component");
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaItemService items = mock(FoliaItemService.class);
    private final IFoliaBlockDefinition definition = mock(IFoliaBlockDefinition.class);
    private final Material carrier = mock(Material.class);
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final PluginManager manager = mock(PluginManager.class);
    private final List<Scheduled> scheduled = new ArrayList<>();
    private final AtomicReference<Consumer<Chunk>> recoveryAction = new AtomicReference<>();
    private CompletableFuture<Void> recovery;
    private FoliaChunkDataFixture fixture;
    private MockedStatic<Material> materials;
    private FoliaBlockService service;
    private Block block;

    @BeforeEach
    void prepare() {
        fixture = new FoliaChunkDataFixture(-1, 2);
        when(carrier.name()).thenReturn("STONE");
        when(carrier.isBlock()).thenReturn(true);
        materials = mockStatic(Material.class, CALLS_REAL_METHODS);
        materials.when(() -> Material.valueOf("STONE")).thenReturn(carrier);
        block = fixture.block(-1, 64, 32, carrier);
        when(definition.key()).thenReturn(TYPE);
        when(definition.carrier()).thenReturn(carrier);
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(carrier);
        when(items.create(TYPE, 1)).thenReturn(item);
        when(plugin.getName()).thenReturn("TeaNekoMC");
        when(plugin.namespace()).thenReturn("teanekomc");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        Server server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(execution.forEachLoadedChunk(any())).thenAnswer(call -> {
            recoveryAction.set(call.getArgument(0));
            recovery = new CompletableFuture<>();
            return recovery;
        });
        when(execution.runAtBlockLater(any(), anyLong(), any())).thenAnswer(call -> {
            var task = new Scheduled(call.getArgument(0), call.getArgument(2), new CompletableFuture<>());
            scheduled.add(task);
            return task.result();
        });
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition), items, execution);
        service.initialize(plugin);
    }

    @AfterEach
    void release() {
        service.close();
        materials.close();
        fixture.close();
    }

    @Test
    void placementUnloadAndRecoveryKeepIdentityWithOneCallbackPerActivePeriod() {
        var instance = service.attach(block, TYPE, null);
        verify(definition).onPlaced(block, instance, null);
        assertEquals(instance, service.find(block).orElseThrow());
        recoveryAction.get().accept(fixture.chunk);
        service.loaded(fixture.chunk);
        verify(definition, never()).onLoaded(any(), any());
        service.unloaded(fixture.chunk);
        service.unloaded(fixture.chunk);
        verify(definition).onUnloaded(FoliaBlockPosition.capture(block), instance);
        assertEquals(instance, service.find(block).orElseThrow());
        service.loaded(fixture.chunk);
        service.loaded(fixture.chunk);
        verify(definition).onLoaded(block, instance);
    }

    @Test
    void newServiceRestoresTheSavedInstanceWithoutInventingANewPlacement() {
        var instance = service.attach(block, TYPE, null);
        service.close();
        clearInvocations(definition);
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition), items, execution);
        service.initialize(plugin);
        recoveryAction.get().accept(fixture.chunk);
        recoveryAction.get().accept(fixture.chunk);
        assertEquals(instance, service.find(block).orElseThrow());
        verify(definition).onLoaded(block, instance);
        verify(definition, never()).onPlaced(any(), any(), any());
    }

    @Test
    void carrierReplacementRemovesTheOldIdentityAndFailedPlacementRollsBack() {
        var instance = service.attach(block, TYPE, null);
        service.unloaded(fixture.chunk);
        when(block.getType()).thenReturn(mock(Material.class));
        service.loaded(fixture.chunk);
        assertTrue(service.find(block).isEmpty());
        verify(definition).onRemoved(block, instance, FoliaBlockRemoval.REPLACED);

        when(block.getType()).thenReturn(carrier);
        doThrow(new IllegalStateException("初始化业务状态失败。"))
                .when(definition).onPlaced(eq(block), any(), any());
        assertThrows(IllegalStateException.class, () -> service.attach(block, TYPE, null));
        assertTrue(service.find(block).isEmpty());
    }

    @Test
    void unknownAndDamagedIdentitiesArePreservedDuringRecovery() {
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"),
                PersistentDataType.STRING);
        var unknown = "1|missing:component|" + UUID.randomUUID() + "|STONE";
        var damagedBlock = fixture.block(-2, 64, 32, carrier);
        var position = FoliaBlockPosition.capture(block);
        var damagedPosition = FoliaBlockPosition.capture(damagedBlock);
        identities.write(fixture.chunk, position, unknown);
        identities.write(fixture.chunk, damagedPosition, "无法识别的旧记录");
        service.loaded(fixture.chunk);
        assertEquals(new NamespacedKey("missing", "component"), service.find(block).orElseThrow().type());
        assertThrows(IllegalStateException.class, () -> service.find(damagedBlock));
        assertEquals(unknown, identities.read(fixture.chunk, position).orElseThrow());
        assertEquals("无法识别的旧记录", identities.read(fixture.chunk, damagedPosition).orElseThrow());
        verify(definition, never()).onLoaded(any(), any());
        verify(definition, never()).onRemoved(any(), any(), any());
    }

    @Test
    void unloadingStillReleasesActiveResourcesWhenStoredIdentityHasBecomeDamaged() {
        var instance = service.attach(block, TYPE, null);
        var pending = service.wakeAfter(block, instance, 10).toCompletableFuture();
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"),
                PersistentDataType.STRING);
        var position = FoliaBlockPosition.capture(block);
        identities.write(fixture.chunk, position, "损坏的身份");
        service.unloaded(fixture.chunk);
        service.unloaded(fixture.chunk);
        assertTrue(pending.isCompletedExceptionally());
        verify(definition).onUnloaded(position, instance);
        assertEquals("损坏的身份", identities.read(fixture.chunk, position).orElseThrow());
    }

    @Test
    void wakeCoalescingAndInstanceReplacementEndOldRequests() throws Exception {
        var first = service.attach(block, TYPE, null);
        var replacedRequest = service.wakeAfter(block, first, 20).toCompletableFuture();
        var currentRequest = service.wakeAfter(block, first, 10).toCompletableFuture();
        assertTrue(replacedRequest.isCompletedExceptionally());
        assertTrue(scheduled.getFirst().result().isCancelled());
        scheduled.get(1).run();
        currentRequest.get(1, TimeUnit.SECONDS);
        verify(definition).onWake(block, first);

        var staleRequest = service.wakeAfter(block, first, 10).toCompletableFuture();
        service.detach(block, FoliaBlockRemoval.REPLACED);
        var second = service.attach(block, TYPE, null);
        assertNotEquals(first.instanceId(), second.instanceId());
        assertTrue(staleRequest.isCompletedExceptionally());
        scheduled.get(2).run();
        verify(definition, times(1)).onWake(any(), any());
        assertTrue(service.wakeAfter(block, first, 1).toCompletableFuture().isCompletedExceptionally());
        assertThrows(IllegalArgumentException.class, () -> service.wakeAfter(block, second, 0));
    }

    @Test
    void wakeCallbackCanScheduleItsSuccessorWithoutCancellingItsOwnResult() throws Exception {
        var instance = service.attach(block, TYPE, null);
        var successor = new AtomicReference<CompletableFuture<Void>>();
        doAnswer(call -> {
            if (successor.get() == null) {
                successor.set(service.wakeAfter(block, instance, 2).toCompletableFuture());
            }
            return null;
        }).when(definition).onWake(block, instance);
        var first = service.wakeAfter(block, instance, 1).toCompletableFuture();
        scheduled.getFirst().run();
        first.get(1, TimeUnit.SECONDS);
        assertFalse(successor.get().isDone());
        scheduled.get(1).run();
        successor.get().get(1, TimeUnit.SECONDS);
        verify(definition, times(2)).onWake(block, instance);
    }

    @Test
    void unloadingAndClosingCancelPendingWorkWithoutDeletingSavedState() {
        var instance = service.attach(block, TYPE, null);
        var unloaded = service.wakeAfter(block, instance, 10).toCompletableFuture();
        service.unloaded(fixture.chunk);
        assertTrue(unloaded.isCompletedExceptionally());
        assertTrue(scheduled.getFirst().result().isCancelled());
        service.loaded(fixture.chunk);
        var stopped = service.wakeAfter(block, instance, 10).toCompletableFuture();
        service.close();
        service.close();
        assertTrue(stopped.isCompletedExceptionally());
        assertTrue(recovery.isCancelled());
        verify(definition).onUnloaded(FoliaBlockPosition.capture(block), instance);
        verify(definition).close();
        var identities = new FoliaBlockField<>(new NamespacedKey(plugin, "content/block"),
                PersistentDataType.STRING);
        assertTrue(identities.read(fixture.chunk, FoliaBlockPosition.capture(block)).isPresent());
        assertThrows(IllegalStateException.class, service::keys);
    }

    @Test
    void emptyDefinitionsDoNotRegisterListenersOrScheduleRecovery() {
        service.close();
        clearInvocations(manager, execution);
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(), items, execution);
        service.initialize(plugin);
        assertTrue(service.keys().isEmpty());
        verifyNoInteractions(manager, execution);
    }

    @Test
    void standaloneItemDefinitionsStillRegisterPlacementValidationWithoutScanningChunks() {
        service.close();
        clearInvocations(manager, execution);
        when(items.keys()).thenReturn(Set.of(TYPE));
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(), items, execution);
        service.initialize(plugin);
        var registered = ArgumentCaptor.forClass(Listener.class);
        verify(manager).registerEvents(registered.capture(), eq(plugin));
        var listener = assertInstanceOf(FoliaBlockListener.class, registered.getValue());
        var standalone = mock(ItemStack.class);
        when(items.hasIdentity(standalone)).thenReturn(true);
        when(items.keyOf(standalone)).thenReturn(Optional.of(TYPE));
        var event = mock(BlockPlaceEvent.class);
        when(event.getItemInHand()).thenReturn(standalone);
        when(event.getPlayer()).thenReturn(mock(Player.class));
        listener.validatePlacement(event);
        verify(event).setCancelled(true);
        assertTrue(service.find(block).isEmpty());
        verifyNoInteractions(execution);
    }

    @Test
    void duplicateDefinitionsFailBeforePublishingOrRegisteringEvents() {
        service.close();
        clearInvocations(manager, execution);
        var duplicate = mock(IFoliaBlockDefinition.class);
        when(duplicate.key()).thenReturn(TYPE);
        when(duplicate.carrier()).thenReturn(carrier);
        service = new FoliaBlockService(FoliaContentTestFixture.catalog(definition, duplicate), items, execution);
        assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
        assertThrows(IllegalStateException.class, service::keys);
        verifyNoInteractions(manager, execution);
    }

    @Test
    void instanceFieldsSurviveUnloadAndRejectWritesFromReplacedInstances() {
        var state = new FoliaBlockState<>(service, new NamespacedKey("test", "counter"),
                PersistentDataType.INTEGER);
        var first = service.attach(block, TYPE, null);
        state.write(block, first, 12);
        service.unloaded(fixture.chunk);
        when(fixture.chunk.isLoaded()).thenReturn(false);
        assertThrows(IllegalStateException.class, () -> state.write(block, first, 13));
        when(fixture.chunk.isLoaded()).thenReturn(true);
        service.loaded(fixture.chunk);
        assertEquals(12, state.read(block, first).orElseThrow());

        service.detach(block, FoliaBlockRemoval.REPLACED);
        var second = service.attach(block, TYPE, null);
        assertTrue(state.read(block, second).isEmpty());
        state.write(block, second, 4);
        assertThrows(IllegalStateException.class, () -> state.write(block, first, 15));
        assertEquals(12, state.read(block, first).orElseThrow());
        assertTrue(state.remove(block, first));
        assertFalse(state.remove(block, first));
        assertEquals(4, state.read(block, second).orElseThrow());
    }

    @Test
    void removalCallbackCanReadAndClearOnlyItsOwnFields() {
        var state = new FoliaBlockState<>(service, new NamespacedKey("test", "counter"),
                PersistentDataType.INTEGER);
        var instance = service.attach(block, TYPE, null);
        state.write(block, instance, 6);
        doAnswer(call -> {
            assertEquals(6, state.read(block, instance).orElseThrow());
            assertThrows(IllegalStateException.class, () -> state.write(block, instance, 7));
            assertTrue(state.remove(block, instance));
            return null;
        }).when(definition).onRemoved(block, instance, FoliaBlockRemoval.PROGRAMMATIC);
        service.detach(block, FoliaBlockRemoval.PROGRAMMATIC);
        assertTrue(state.read(block, instance).isEmpty());
    }

    @Test
    void placementSourceMustBelongToTheDeclaredItemBeforeCreatingAnIdentity() {
        var ordinary = mock(ItemStack.class);
        when(items.keyOf(ordinary)).thenReturn(Optional.empty());
        assertThrows(IllegalArgumentException.class, () -> service.attach(block, TYPE, ordinary));
        assertTrue(service.find(block).isEmpty());
        verify(definition, never()).onPlaced(any(), any(), any());
    }

    /**
     * 可由测试直接推进的一次区域任务，取消后遵循调度器不再执行回调的契约。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Scheduled(Block block, Consumer<Block> action, CompletableFuture<Void> result) {
        private void run() {
            if (!result.isDone()) {
                try {
                    action.accept(block);
                    result.complete(null);
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            }
        }
    }
}
