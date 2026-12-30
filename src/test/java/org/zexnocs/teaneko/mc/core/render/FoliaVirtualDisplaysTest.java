package org.zexnocs.teaneko.mc.core.render;

import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import io.papermc.paper.math.Position;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockDamageAbortEvent;
import org.bukkit.event.block.BlockDamageEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.joml.Matrix4f;
import org.joml.Matrix4fc;
import org.joml.Vector3fc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcBody;
import org.zexnocs.teaneko.mc.core.render.api.FoliaNpcModel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaPrivateLabel;
import org.zexnocs.teaneko.mc.core.render.api.FoliaViewRotation;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcFrame;
import org.zexnocs.teaneko.mc.core.render.bridge.FoliaNpcTrack;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaBundledPackTransport;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaDisplayTransport;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaNpcConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaScaledDisplayConnection;
import org.zexnocs.teaneko.mc.core.render.bridge.IFoliaViewObserver;
import org.zexnocs.teaneko.mc.core.render.model.FoliaGridSize;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.view.IViewChange.ViewCell;
import org.zexnocs.teaneko.view.IViewChange;
import org.zexnocs.teaneko.view.IViewPacket;
import org.zexnocs.teaneko.view.ViewAssets;
import org.zexnocs.teaneko.view.ViewCatalog;
import org.zexnocs.teaneko.view.ViewPacketCodec;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 控制区块和资源包通知的先后顺序，以真实的玩家订阅入口核对跨域合并及连接隔离。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.3.2
 * @version MC-1.14.0
 */
class FoliaVirtualDisplaysTest {
    private static final FoliaPrivateLabel.Layout LAYOUT =
            new FoliaPrivateLabel.Layout(4.74f, 10.3f, 8, 15.85f, 4.64f, 6.03f);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final IFoliaDisplayTransport transport = mock(IFoliaDisplayTransport.class);
    private final ILogger logger = mock(ILogger.class);
    private final Player player = mock(Player.class);
    private final Block block = mock(Block.class);
    private final World world = mock(World.class);
    private final UUID worldId = UUID.randomUUID();
    private final UUID user = UUID.randomUUID();
    private final Map<UUID, Player> viewers = new HashMap<>();
    private final UUID pack = UUID.randomUUID();
    private final String digest = "b".repeat(40);
    private final FoliaDisplayKey key = new FoliaDisplayKey(
            new FoliaBlockPosition(worldId, -4, 70, 16), FoliaGridSize.FOUR, false);
    private final List<IFoliaViewObserver> observers = new ArrayList<>();
    private final List<IFoliaDisplayConnection> links = new ArrayList<>();
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final FoliaVirtualDisplays output =
            new FoliaVirtualDisplays(execution, players, transport, pack, digest, logger);

    @BeforeEach
    void prepare() {
        viewers.put(user, player);
        when(player.getWorld()).thenReturn(world);
        when(world.getUID()).thenReturn(worldId);
        when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(user, "View", UUID.randomUUID()));
        when(transport.observe(any(), eq(pack), eq(digest), any())).thenAnswer(call -> {
            var link = mock(IFoliaNpcConnection.class);
            when(link.spawn(any(), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any()))
                    .thenReturn(41, 42, 43);
            when(link.spawnScaled(any(), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(),
                    any(), any(), any())).thenReturn(51, 52, 53, 54, 55, 56);
            links.add(link);
            observers.add(call.getArgument(3));
            return link;
        });
        when(execution.runForPlayer(any(), any())).thenAnswer(call -> {
            var viewer = viewers.get(call.getArgument(0, FoliaOnlinePlayerRef.class).uuid());
            Consumer<Player> task = call.getArgument(1);
            var stage = new CompletableFuture<Void>();
            tasks.add(() -> {
                // 即使上游已取消也模拟已出队的回调，验证旧会话不能发包。
                try {
                    task.accept(viewer);
                    stage.complete(null);
                } catch (RuntimeException failure) {
                    stage.completeExceptionally(failure);
                }
            });
            return stage;
        });
    }

    @AfterEach
    void close() {
        output.close();
        verifyNoMoreInteractions(logger);
    }

    @Test
    void onlyActualNpcTrackingSchedulesFramesAndOutdatedMotionCannotOverrideGreeting() {
        var clock = new ArrayList<CompletableFuture<Void>>();
        when(execution.runForPlayerLater(any(), anyLong(), any())).thenAnswer(call -> {
            var stage = new CompletableFuture<Void>();
            clock.add(stage);
            return stage;
        });
        var body = new FoliaNpcBody(UUID.randomUUID(), 1, UUID.randomUUID(), 10, worldId);
        var idle = new FoliaNpcModel.Clip(4000, true, List.of(new FoliaNpcModel.Frame(0, "example:idle")));
        var walk = new FoliaNpcModel.Clip(1200, true, List.of(new FoliaNpcModel.Frame(0, "example:walk")));
        var greet = new FoliaNpcModel.Clip(2400, false, List.of(new FoliaNpcModel.Frame(0, "example:greet")));
        var model = new FoliaNpcModel("example:still", 1.25f, new FoliaNpcModel.Bounds(1.4f, 1.8f),
                Map.of("idle", idle, "walk", walk, "greet", greet));
        output.connect(player);
        var link = (IFoliaNpcConnection) links.getFirst();
        var viewer = observers.getFirst();
        viewer.ready(true);
        output.npcs.show(body, 1, 1, model, 1, 65, 4, 90, false, false);
        viewer.mannequin(new FoliaNpcTrack(9, UUID.randomUUID(), 1), true);
        assertTrue(tasks.isEmpty());
        assertTrue(clock.isEmpty());
        var track = new FoliaNpcTrack(10, body.entityUuid(), 2);
        viewer.mannequin(track, true);
        var first = new FoliaNpcFrame(1, 65, 4, 90, "example:idle", 1.25f, 1.4f, 1.8f);
        when(link.project(player, track, 0, null, first)).thenReturn(11);
        tasks.remove().run();
        verify(link).project(player, track, 0, null, first);
        output.npcs.show(body, 1, 2, model, 1, 65, 4, 90, false, true);
        output.npcs.show(body, 1, 3, model, 1.25, 65, 4, 90, true, false);
        output.npcs.show(body, 1, 1, null, 1, 65, 4, 90, false, false);
        var greeting = new FoliaNpcFrame(1.25, 65, 4, 90, "example:greet", 1.25f, 1.4f, 1.8f);
        when(link.project(player, track, 11, first, greeting)).thenReturn(11);
        tasks.remove().run();
        verify(link).project(player, track, 11, first, greeting);
        output.npcs.show(body, 2, 4, null, 1.25, 65, 4, 90, false, false);
        viewer.chunk(-1, 1, true);
        output.put(block, key, image());
        tasks.remove().run();
        verify(link).project(player, track, 11, greeting, null);
        verify(link, never()).spawn(any(), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        tasks.remove().run();
        verify(link).spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        viewer.mannequin(track, false);
        assertTrue(clock.stream().allMatch(CompletableFuture::isCancelled));
        output.npcs.show(body, 3, 5, model, 1.5, 65, 4, 90, true, false);
        assertTrue(tasks.isEmpty());
        viewer.mannequin(new FoliaNpcTrack(10, body.entityUuid(), 3), true);
        clearInvocations(link);
        viewer.disconnected();
        tasks.remove().run();
        verify(link).close();
        verifyNoMoreInteractions(link);
        output.npcs.remove(body);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void glassProjectionTracksTheConnectionAndMiningDoesNotBreakTheBlock() {
        var glass = mock(BlockData.class);
        var barrier = mock(BlockData.class);
        var scope = output.glass();
        var position = key.origin();
        var slot = Position.block(-4, 70, 16);
        var ref = players.referenceOf(player);
        when(player.isChunkSent(anyLong())).thenReturn(true);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(-4);
        when(block.getY()).thenReturn(70);
        when(block.getZ()).thenReturn(16);
        when(block.getType()).thenReturn(Material.GLASS);
        when(block.getLocation()).thenReturn(new Location(world, -4, 70, 16));
        when(block.getBlockData()).thenReturn(glass);
        when(block.getBreakSpeed(player)).thenReturn(0.12f);
        var later = new ArrayDeque<Runnable>();
        when(execution.runForPlayerLater(eq(ref), anyLong(), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(2);
            later.add(() -> action.accept(player));
            return CompletableFuture.completedFuture(null);
        });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createBlockData(Material.GLASS)).thenReturn(glass);
            bukkit.when(() -> Bukkit.createBlockData(Material.BARRIER)).thenReturn(barrier);
            output.put(block, key, image());
            scope.update(position, UUID.randomUUID());
            output.connect(player);
            var viewer = observers.getFirst();
            viewer.chunk(-1, 1, true);
            assertFalse(viewer.hideGlass(-4, 70, 16));
            viewer.ready(true);
            assertFalse(viewer.hideGlass(-4, 70, 16));
            tasks.remove().run();
            verify(player).sendMultiBlockChange(Map.of(slot, barrier));
            assertTrue(viewer.hideGlass(-4, 70, 16));
            assertFalse(viewer.hideGlass(-3, 70, 16));
            assertFalse(scope.hidden(new FoliaOnlinePlayerRef(user, "View", UUID.randomUUID()), position));
            assertFalse(scope.hidden(ref, new FoliaBlockPosition(UUID.randomUUID(), -4, 70, 16)));

            viewer.chunkResent(-1, 1);
            later.remove().run();
            verify(player, times(2)).sendMultiBlockChange(Map.of(slot, barrier));
            var hand = mock(ItemStack.class);
            var hit = new BlockDamageEvent(player, block, BlockFace.UP, hand, false);
            scope.damage(hit);
            assertFalse(viewer.hideGlass(-4, 70, 16));
            verify(player).sendBlockChange(block.getLocation(), glass);
            var timeout = later.remove();
            scope.aborted(new BlockDamageAbortEvent(player, block, hand));
            later.remove().run();
            assertTrue(viewer.hideGlass(-4, 70, 16));
            scope.damage(hit);
            timeout.run();
            assertFalse(viewer.hideGlass(-4, 70, 16));
            later.remove().run();
            assertTrue(viewer.hideGlass(-4, 70, 16));
            verify(player, never()).breakBlock(any());
            verify(block, never()).setType(any());
            viewer.chunk(-1, 1, false);
            assertFalse(viewer.hideGlass(-4, 70, 16));
            viewer.chunk(-1, 1, true);
            viewer.ready(false);
            assertFalse(viewer.hideGlass(-4, 70, 16));
            tasks.remove().run();
            verify(player).sendMultiBlockChange(Map.of(slot, glass));
            viewer.chunkResent(-1, 1);
            assertTrue(later.isEmpty());
        }
    }

    @Test
    void failedProjectionKeepsOnlyTheLastSuccessfulSnapshot() {
        var ref = players.referenceOf(player);
        var projection = output.glass();
        var here = key.origin();
        var added = new FoliaBlockPosition(worldId, -3, 70, 16);
        var chunk = FoliaViewChunk.of(here);
        when(player.isChunkSent(anyLong())).thenReturn(true);
        var failure = new IllegalStateException("发送中断");
        doThrow(failure).doNothing().doThrow(failure).when(player).sendMultiBlockChange(anyMap());
        var barrier = mock(BlockData.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createBlockData(Material.BARRIER)).thenReturn(barrier);
            projection.update(here, UUID.randomUUID());
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> projection.display(player, ref, chunk, true, false)));
            assertFalse(projection.hidden(ref, here));
            projection.display(player, ref, chunk, true, false);
            projection.update(added, UUID.randomUUID());
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> projection.display(player, ref, chunk, true, false)));
            assertTrue(projection.hidden(ref, here));
            assertFalse(projection.hidden(ref, added));
        } finally {
            projection.forget(ref, worldId);
        }
    }

    @Test
    void worldProjectionIgnoresChunkUnloadFromARetiredConnection() {
        var ref = players.referenceOf(player);
        var old = mock(Player.class);
        var event = mock(PlayerChunkUnloadEvent.class);
        when(event.getPlayer()).thenReturn(old);
        when(players.onlinePlayers()).thenReturn(Set.of(ref));
        when(players.referenceOf(old)).thenThrow(new CancellationException("上一次登录已经结束"));
        when(player.isChunkSent(anyLong())).thenReturn(true);
        when(player.hasResourcePack()).thenReturn(true);
        when(execution.retirePlayerView(eq(ref), any())).thenReturn(CompletableFuture.completedFuture(null));
        var deliveries = new ArrayDeque<Consumer<Player>>();
        when(execution.runForPlayerLater(eq(ref), anyLong(), any())).thenAnswer(call -> {
            deliveries.add(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        var barrier = mock(BlockData.class);
        try (var bukkit = mockStatic(Bukkit.class);
             var projection = new FoliaGlassProjection(execution, players, logger, pack, null)) {
            bukkit.when(() -> Bukkit.createBlockData(Material.BARRIER)).thenReturn(barrier);
            var here = key.origin();
            projection.update(here, UUID.randomUUID());
            assertFalse(projection.hidden(ref, here));
            deliveries.remove().accept(player);
            assertTrue(deliveries.isEmpty());
            verify(player).sendMultiBlockChange(Map.of(Position.block(-4, 70, 16), barrier));
            projection.forgotten(event);
            assertTrue(projection.hidden(ref, here));
            verify(event, never()).getChunk();
        }
    }

    @Test
    void shutdownRestoresOnlyDeliveredGlassStillOwnedByTheSameMachine() {
        var ref = players.referenceOf(player);
        var projection = output.glass();
        var here = key.origin();
        var replaced = new FoliaBlockPosition(worldId, -3, 70, 16);
        var chunk = FoliaViewChunk.of(here);
        var glass = mock(BlockData.class);
        var barrier = mock(BlockData.class);
        var closing = new ArrayDeque<Consumer<Player>>();
        when(player.isChunkSent(anyLong())).thenReturn(true);
        when(execution.retirePlayerView(eq(ref), any())).thenAnswer(call -> {
            closing.add(call.getArgument(1));
            return CompletableFuture.completedFuture(null);
        });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createBlockData(Material.GLASS)).thenReturn(glass);
            bukkit.when(() -> Bukkit.createBlockData(Material.BARRIER)).thenReturn(barrier);
            projection.update(here, UUID.randomUUID());
            projection.update(replaced, UUID.randomUUID());
            projection.display(player, ref, chunk, true, false);
            projection.update(replaced, UUID.randomUUID());
            output.close();
            output.close();
            assertFalse(projection.hidden(ref, here));
            closing.remove().accept(player);
            assertTrue(closing.isEmpty());
            verify(player).sendMultiBlockChange(Map.of(Position.block(-4, 70, 16), glass));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"仍为玻璃", "已拆为空气", "已换新机", "发送时撤下"})
    void withdrawalWaitsForTheWorldAndNeverPaintsOverTheReplacement(String result) {
        var ref = players.referenceOf(player);
        var projection = output.glass();
        var here = key.origin();
        var chunk = FoliaViewChunk.of(here);
        var glass = mock(BlockData.class);
        var barrier = mock(BlockData.class);
        var region = new ArrayDeque<Consumer<Block>>();
        var deliveries = new ArrayDeque<Consumer<Player>>();
        when(block.getType()).thenReturn(Material.GLASS);
        when(player.isChunkSent(anyLong())).thenReturn(true);
        when(execution.runAtBlockLater(eq(block), anyLong(), any())).thenAnswer(call -> {
            region.add(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        when(execution.runForPlayerLater(eq(ref), anyLong(), any())).thenAnswer(call -> {
            deliveries.add(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.createBlockData(Material.GLASS)).thenReturn(glass);
            bukkit.when(() -> Bukkit.createBlockData(Material.BARRIER)).thenReturn(barrier);
            projection.update(here, UUID.randomUUID());
            if ("发送时撤下".equals(result)) {
                doAnswer(call -> {
                    projection.withdraw(block, here);
                    return null;
                }).when(player).sendMultiBlockChange(anyMap());
                projection.display(player, ref, chunk, true, false);
            } else {
                projection.display(player, ref, chunk, true, false);
                assertTrue(projection.hidden(ref, here));
                projection.withdraw(block, here);
            }
            assertFalse(projection.hidden(ref, here));
            assertTrue(deliveries.isEmpty());
            assertEquals(1, region.size());
            if ("已拆为空气".equals(result)) {
                when(block.getType()).thenReturn(Material.AIR);
            }
            region.remove().accept(block);
            if ("已换新机".equals(result)) {
                projection.update(here, UUID.randomUUID());
            }
            deliveries.forEach(action -> action.accept(player));
            if ("仍为玻璃".equals(result) || "发送时撤下".equals(result)) {
                verify(player).sendBlockChange(new Location(world, -4, 70, 16), glass);
            } else {
                verify(player, never()).sendBlockChange(any(Location.class), any(BlockData.class));
            }
        }
    }

    private FoliaDisplayImage image() {
        var image = mock(FoliaDisplayImage.class);
        var item = mock(ItemStack.class);
        when(image.stack()).thenReturn(item);
        when(image.matrix(any())).thenReturn(new Matrix4f());
        return image;
    }

    /** 仅在验证私有标牌期间启用物品副本夹具，作用域由调用者关闭。 */
    private static MockedStatic<ItemStack> icons() {
        var stacks = new FoliaItemStackFixture();
        var items = mockStatic(ItemStack.class);
        items.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        return items;
    }

    @ParameterizedTest
    @CsvSource({
            "BACK,0,0,-1,-1,-1,0,1", "RIGHT,999,9,9,9,-1,1,0",
            "NONE,1024,4,2,0,1,0,-1", "LEFT,4096,6,9,0,4,-1,0"
    })
    void labelUsesTheWholeNumberAndRotatesWithTheFront(FoliaViewRotation rotation, int amount,
                                                       float units, float tens, float hundreds, float thousands,
                                                       float east, float south) {
        var view = new FoliaBlockView(UUID.randomUUID(), new NamespacedKey("test", "body"), rotation, null);
        var frame = new FoliaViewFrame(key.origin(), 1, view);
        var item = new NamespacedKey("test", "grain");
        output.label(frame, new FoliaPrivateLabel(user, candidate -> candidate == player,
                Material.WHEAT, item, amount, LAYOUT));
        output.connect(player);
        var observer = observers.getFirst();
        observer.chunk(-1, 1, true);
        assertTrue(tasks.isEmpty());
        observer.ready(true);
        try (var ignored = icons()) {
            tasks.remove().run();
        }
        var link = assertInstanceOf(IFoliaScaledDisplayConnection.class, links.getFirst());
        var content = ArgumentCaptor.forClass(ItemStack.class);
        var poses = ArgumentCaptor.forClass(Matrix4fc.class);
        var scales = ArgumentCaptor.forClass(Vector3fc.class);
        verify(link, times(2)).spawnScaled(eq(player), eq(-3.5), eq(71.0), eq(16.5), anyFloat(), anyFloat(),
                content.capture(), poses.capture(), scales.capture());
        var icon = content.getAllValues().getFirst();
        assertEquals(Material.WHEAT, icon.getType());
        assertEquals(item, icon.getItemMeta().getItemModel());
        var number = content.getValue().getItemMeta();
        assertEquals(FoliaPrivateLabel.NUMBER_MODEL, number.getItemModel());
        assertEquals(List.of(units, tens, hundreds, thousands), number.getCustomModelDataComponent().getFloats());
        var pose = poses.getAllValues().getFirst();
        assertEquals((7.85 * east - 3.26 * south) / 16, pose.m30(), 0.00001);
        assertEquals(-0.5f, pose.m31(), 0.00001);
        assertEquals((7.85 * south + 3.26 * east) / 16, pose.m32(), 0.00001);
        assertEquals(4.64f / 16, scales.getAllValues().getFirst().x());
        assertEquals(6.03f / 16, scales.getValue().x());
        output.unload(FoliaViewChunk.of(key.origin()));
        tasks.remove().run();
        verify(link).remove(player, new int[]{51, 52});
        verifyNoMoreInteractions(link);
    }

    @Test
    void onlyTheOwnerReceivesUpdatesAndRevocationRemovesBothIds() {
        var other = mock(Player.class);
        var otherId = UUID.randomUUID();
        viewers.put(otherId, other);
        when(other.getWorld()).thenReturn(world);
        when(players.referenceOf(other)).thenReturn(new FoliaOnlinePlayerRef(otherId, "Other", UUID.randomUUID()));
        var frame = new FoliaViewFrame(key.origin(), 1, new FoliaBlockView(UUID.randomUUID(),
                new NamespacedKey("test", "body"), FoliaViewRotation.BACK, null));
        var allowed = new AtomicBoolean(true);
        var label = new FoliaPrivateLabel(user, candidate -> allowed.get(), Material.COBBLESTONE, null, 0, LAYOUT);
        output.label(frame, label);
        output.connect(other);
        output.connect(player);
        for (var observer : observers) {
            observer.chunk(-1, 1, true);
            observer.ready(true);
        }
        var link = assertInstanceOf(IFoliaScaledDisplayConnection.class, links.getLast());
        try (var ignored = icons()) {
            tasks.remove().run();
            tasks.remove().run();
            verify(link, times(2)).spawnScaled(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(),
                    anyFloat(), any(), any(), any());
            var full = new FoliaPrivateLabel(user, label.allowed(), label.material(), null, 4096, LAYOUT);
            output.label(frame, full);
            tasks.remove().run();
            verify(link).update(eq(player), eq(52), any(), any(), eq(0));
            output.label(frame, full);
            allowed.set(false);
            tasks.remove().run();
            verify(link).remove(player, new int[]{51, 52});
            allowed.set(true);
            output.label(frame, full);
            tasks.remove().run();
            var observer = observers.getLast();
            observer.ready(false);
            tasks.remove().run();
            verify(link).remove(player, new int[]{53, 54});
            observer.ready(true);
            tasks.remove().run();
            observer.chunk(-1, 1, false);
            tasks.remove().run();
            verify(link).remove(player, new int[]{55, 56});
            verify(link, times(6)).spawnScaled(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(),
                    anyFloat(), any(), any(), any());
        }
        verifyNoInteractions(links.getFirst());
        verifyNoMoreInteractions(link);
        assertTrue(tasks.isEmpty());
    }

    @Test
    void switchingGameModeInPlaceRechecksLabelsAfterTheEventAndIgnoresStaleLogins() {
        var event = mock(PlayerGameModeChangeEvent.class);
        when(event.getPlayer()).thenReturn(player);
        when(player.getUniqueId()).thenReturn(user);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        var frame = new FoliaViewFrame(key.origin(), 1, new FoliaBlockView(UUID.randomUUID(),
                new NamespacedKey("test", "body"), FoliaViewRotation.BACK, null));
        output.label(frame, new FoliaPrivateLabel(user, candidate -> candidate.getGameMode() != GameMode.SPECTATOR,
                Material.STONE, null, 4096, LAYOUT));
        output.connect(player);
        var observer = observers.getFirst();
        observer.chunk(-1, 1, true);
        observer.ready(true);
        var link = assertInstanceOf(IFoliaScaledDisplayConnection.class, links.getFirst());
        try (var ignored = icons()) {
            tasks.remove().run();
            output.onModeChange(event);
            when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
            tasks.remove().run();
            verify(link).remove(player, new int[]{51, 52});
            output.onModeChange(event);
            when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
            tasks.remove().run();
            verify(link, times(4)).spawnScaled(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(),
                    anyFloat(), any(), any(), any());
            when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(user, "View", UUID.randomUUID()));
            output.onModeChange(event);
            assertTrue(tasks.isEmpty());
        }
        verifyNoMoreInteractions(link);
    }

    @Test
    void lateLabelsCannotOverrideAReplacementOrResurrectARemovedBlock() {
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(key.origin().x());
        when(block.getY()).thenReturn(key.origin().y());
        when(block.getZ()).thenReturn(key.origin().z());
        var renderer = mock(IFoliaViewRenderer.class);
        var original = new FoliaBlockView(UUID.randomUUID(), new NamespacedKey("test", "body"),
                FoliaViewRotation.BACK, null);
        var replacement = new FoliaBlockView(UUID.randomUUID(), original.base(), original.rotation(), null);
        var label = new FoliaPrivateLabel(user, candidate -> true, Material.STONE, null, 1, LAYOUT);
        try (var scene = new FoliaRenderScene(renderer)) {
            scene.show(block, original, null);
            scene.label(block, original.instance(), label);
            scene.show(block, replacement, null);
            scene.label(block, original.instance(), label);
            scene.label(block, replacement.instance(), label);
            scene.remove(block, original.instance());
            scene.remove(block, replacement.instance());
            scene.label(block, replacement.instance(), label);
        }
        var frames = ArgumentCaptor.forClass(FoliaViewFrame.class);
        var labels = ArgumentCaptor.forClass(FoliaPrivateLabel.class);
        verify(renderer, times(4)).label(frames.capture(), labels.capture());
        assertEquals(List.of(original, original, replacement, replacement),
                frames.getAllValues().stream().map(FoliaViewFrame::view).toList());
        assertArrayEquals(new FoliaPrivateLabel[]{label, null, label, null}, labels.getAllValues().toArray());
    }

    @Test
    void failedSecondPartIsRetractedAndPublicDisplaysStillArrive() {
        output.connect(player);
        var observer = observers.getFirst();
        observer.chunk(-1, 1, true);
        observer.ready(true);
        var link = assertInstanceOf(IFoliaScaledDisplayConnection.class, links.getFirst());
        var failure = new IllegalStateException("模拟数字发送失败");
        when(link.spawnScaled(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(),
                any(), any(), any())).thenReturn(51).thenThrow(failure);
        var frame = new FoliaViewFrame(key.origin(), 1, new FoliaBlockView(UUID.randomUUID(),
                new NamespacedKey("test", "body"), FoliaViewRotation.BACK, null));
        output.label(frame, new FoliaPrivateLabel(user, candidate -> true, Material.STONE, null, 42, LAYOUT));
        output.put(block, key, image());
        try (var ignored = icons()) {
            tasks.remove().run();
        }
        verify(link).remove(player, new int[]{51});
        verify(link).spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        verify(logger).warn(eq("方块渲染"), contains(user.toString()), same(failure));
        assertTrue(tasks.isEmpty());
    }

    @Test
    void oldTransportCannotExposeLabelsOrBorrowPublicIds() {
        var link = mock(IFoliaDisplayConnection.class);
        var observer = ArgumentCaptor.forClass(IFoliaViewObserver.class);
        doReturn(link).when(transport).observe(eq(player), eq(pack), eq(digest), observer.capture());
        output.connect(player);
        observer.getValue().ready(true);
        observer.getValue().chunk(-1, 1, true);
        var frame = new FoliaViewFrame(key.origin(), 1, new FoliaBlockView(UUID.randomUUID(),
                new NamespacedKey("test", "body"), FoliaViewRotation.NONE, null));
        output.label(frame, new FoliaPrivateLabel(user, candidate -> true, Material.STONE, null, 4096, LAYOUT));
        tasks.remove().run();
        verifyNoInteractions(link);
        output.put(block, key, image());
        tasks.remove().run();
        verify(link).spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        verifyNoMoreInteractions(link);
    }

    @Test
    void bundledPackRegistrationUsesThePackagedIndexAndClosesWithTheDisplay() throws Exception {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(server.getMessenger()).thenReturn(mock(Messenger.class));
        var supported = mock(IFoliaBundledPackTransport.class);
        String fingerprint;
        try (var input = getClass().getResourceAsStream("/" + ViewAssets.FILE)) {
            assertNotNull(input);
            var assets = ViewAssets.read(input.readAllBytes());
            assertTrue(assets.hashes().containsKey(ViewCatalog.FILE));
            fingerprint = assets.fingerprint();
        }
        var registration = mock(AutoCloseable.class);
        when(supported.registerPack(pack, digest, fingerprint)).thenReturn(registration);
        when(supported.resourcesAvailable(player, pack, digest)).thenReturn(true);
        var display = new FoliaVirtualDisplays(execution, players, supported, pack, digest, logger);
        FoliaPackResources resources;
        try (display) {
            display.open(plugin);
            resources = display.resources();
            assertNotNull(resources);
            assertTrue(resources.available(player));
            assertFalse(resources.available(mock(Player.class)));
            verify(supported).registerPack(pack, digest, fingerprint);
            verifyNoInteractions(registration);
        }
        display.close();
        assertNull(display.resources());
        assertFalse(resources.available(player));
        verify(registration).close();
    }

    @Test
    void emptyWorldDoesNotAuthorizeRenderingAndOutlineSubscribersKeepVirtualDisplays() throws Exception {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var messenger = mock(Messenger.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(server.getMessenger()).thenReturn(messenger);
        var packets = new ArrayList<IViewPacket>();
        doAnswer(call -> packets.add(ViewPacketCodec.decode(call.getArgument(2), false)))
                .when(player).sendPluginMessage(eq(plugin), eq(IViewPacket.CHANNEL), any());
        output.open(plugin);
        var listener = ArgumentCaptor.forClass(PluginMessageListener.class);
        verify(messenger).registerIncomingPluginChannel(eq(plugin), eq(IViewPacket.CHANNEL), listener.capture());
        Consumer<IViewPacket> send = packet -> listener.getValue().onPluginMessageReceived(
                IViewPacket.CHANNEL, player, ViewPacketCodec.encode(packet));
        output.connect(player);
        var observer = observers.getFirst();
        observer.ready(true);
        observer.chunk(-1, 1, true);
        try (var input = getClass().getResourceAsStream("/" + ViewCatalog.FILE)) {
            assertNotNull(input);
            send.accept(new IViewPacket.Hello(7, ViewCatalog.digest(input.readAllBytes())));
        }
        tasks.remove().run();
        assertEquals(1, packets.size());
        var begin = assertInstanceOf(IViewPacket.Begin.class, packets.getFirst());
        var layers = output.layers();
        assertNotNull(layers);
        var view = new FoliaBlockView(UUID.randomUUID(), new NamespacedKey("test", "soil"),
                FoliaViewRotation.NONE, null);
        layers.show(new FoliaViewFrame(key.origin(), 1, view), 1, -1, -1, -1, null);
        output.put(block, key, image());
        tasks.remove().run();
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.FENCE), packets.getLast());
        var outlines = new IViewPacket.Signal(begin.token(), IViewPacket.Action.OUTLINE);
        assertThrows(IllegalArgumentException.class, () -> ViewPacketCodec.decode(ViewPacketCodec.encode(outlines), false));
        send.accept(outlines);
        send.accept(new IViewPacket.Signal(begin.token(), IViewPacket.Action.READY));
        tasks.remove().run();
        layers.border(key.origin(), 3);
        output.put(block, key, image());
        tasks.remove().run();
        var change = assertInstanceOf(IViewPacket.Layer.class, packets.getLast());
        assertTrue(change.previous() > 0);
        assertEquals(3, change.changes().get(12).base());
        assertFalse(packets.contains(new IViewPacket.Signal(begin.token(), IViewPacket.Action.ACTIVATE)));
        verify(links.getFirst(), never()).remove(any(), any());
        observer.ready(false);
        tasks.remove().run();
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.STOP), packets.getLast());
        verify(links.getFirst()).remove(player, new int[]{41});
    }

    @Test
    void onlyNegotiatedVisibleCellsArePublishedAndLateAcknowledgementsCatchUp() throws Exception {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var messenger = mock(Messenger.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getConfig()).thenReturn(new YamlConfiguration());
        when(server.getMessenger()).thenReturn(messenger);
        var listener = ArgumentCaptor.forClass(PluginMessageListener.class);
        var packets = new ArrayList<IViewPacket>();
        doAnswer(call -> {
            packets.add(ViewPacketCodec.decode(call.getArgument(2), false));
            return null;
        }).when(player).sendPluginMessage(eq(plugin), eq(IViewPacket.CHANNEL), any());
        output.open(plugin);
        verify(messenger).registerIncomingPluginChannel(eq(plugin), eq(IViewPacket.CHANNEL), listener.capture());
        Consumer<IViewPacket> send = packet ->
                listener.getValue().onPluginMessageReceived(IViewPacket.CHANNEL, player, ViewPacketCodec.encode(packet));
        var layers = output.layers();
        assertNotNull(layers);
        String hash;
        try (var input = getClass().getResourceAsStream("/" + ViewCatalog.FILE)) {
            assertNotNull(input);
            hash = ViewCatalog.digest(input.readAllBytes());
        }
        output.connect(player);
        var observer = observers.getFirst();
        observer.chunk(-1, 1, true);
        var view = new FoliaBlockView(UUID.randomUUID(), new NamespacedKey("test", "soil"),
                FoliaViewRotation.NONE, null);
        var pose = image();
        layers.show(new FoliaViewFrame(key.origin(), 1, view), 1, -1, -1, -1, null);
        output.put(block, key, pose);
        send.accept(new IViewPacket.Hello(1, "a".repeat(64)));
        send.accept(new IViewPacket.Hello(2, hash));
        assertTrue(tasks.isEmpty());
        observer.ready(true);
        tasks.remove().run();
        var begin = assertInstanceOf(IViewPacket.Begin.class, packets.getFirst());
        assertEquals(2, begin.request());
        assertEquals(worldId, begin.world());
        var full = assertInstanceOf(IViewPacket.Layer.class, packets.get(1));
        assertEquals(0, full.previous());
        var initial = assertInstanceOf(ViewCell.class, full.changes().get(12));
        assertEquals(1, initial.base());
        assertEquals(view.instance(), initial.instance());
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.FENCE), packets.getLast());
        layers.border(key.origin(), 2);
        output.put(block, key, pose);
        tasks.remove().run();
        assertEquals(3, packets.size());
        verify(links.getFirst(), never()).remove(any(), any());
        send.accept(new IViewPacket.Signal(begin.token(), IViewPacket.Action.READY));
        tasks.remove().run();
        var patch = assertInstanceOf(IViewPacket.Layer.class, packets.get(3));
        assertEquals(full.sequence(), patch.previous());
        assertEquals(2, assertInstanceOf(IViewChange.Update.class, patch.changes().get(12)).base());
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.FENCE), packets.getLast());
        verify(links.getFirst(), never()).remove(any(), any());
        send.accept(new IViewPacket.Signal(begin.token(), IViewPacket.Action.READY));
        tasks.remove().run();
        assertEquals(new IViewPacket.Signal(begin.token(), IViewPacket.Action.ACTIVATE), packets.getLast());
        verify(links.getFirst()).remove(player, new int[]{41});
        var another = new FoliaBlockView(UUID.randomUUID(), view.base(), view.rotation(), null);
        layers.show(new FoliaViewFrame(key.origin(), 3, another), 2, -1, -1, -1, null);
        output.put(block, key, pose);
        tasks.remove().run();
        var replacement = assertInstanceOf(IViewPacket.Layer.class, packets.getLast());
        assertEquals(another.instance(), assertInstanceOf(ViewCell.class, replacement.changes().get(12)).instance());
        int sent = packets.size();
        send.accept(new IViewPacket.Repair(begin.token(), 34, 55));
        send.accept(new IViewPacket.Repair(begin.token() + 1, -1, 1));
        tasks.remove().run();
        assertEquals(sent, packets.size());
        send.accept(new IViewPacket.Repair(begin.token(), -1, 1));
        tasks.remove().run();
        assertInstanceOf(IViewPacket.Forget.class, packets.get(sent));
        assertEquals(0, assertInstanceOf(IViewPacket.Layer.class, packets.getLast()).previous());
        int publicPackets = packets.size();
        var link = assertInstanceOf(IFoliaScaledDisplayConnection.class, links.getFirst());
        var frame = new FoliaViewFrame(key.origin(), 3, another);
        try (var ignored = icons()) {
            output.label(frame, new FoliaPrivateLabel(user, candidate -> true, Material.WHEAT, null, 4096, LAYOUT));
            tasks.remove().run();
            verify(link, times(2)).spawnScaled(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(),
                    anyFloat(), any(), any(), any());
            output.label(frame, new FoliaPrivateLabel(user, candidate -> true, Material.WHEAT, null, 0, LAYOUT));
            tasks.remove().run();
            verify(link).update(eq(player), eq(52), any(), any(), eq(0));
            assertEquals(publicPackets, packets.size());
        }
        observer.chunk(-1, 1, false);
        tasks.remove().run();
        verify(link).remove(player, new int[]{51, 52});
        assertInstanceOf(IViewPacket.Forget.class, packets.getLast());
        try (var ignored = icons()) {
            observer.chunk(-1, 1, true);
            tasks.remove().run();
            send.accept(new IViewPacket.Signal(begin.token(), IViewPacket.Action.STOP));
            tasks.remove().run();
            verify(link).remove(player, new int[]{53, 54});
            verify(link, times(6)).spawnScaled(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(),
                    anyFloat(), any(), any(), any());
            output.label(frame, null);
            tasks.remove().run();
            verify(link).remove(player, new int[]{55, 56});
        }
        output.close();
        verify(messenger).unregisterIncomingPluginChannel(plugin, IViewPacket.CHANNEL, listener.getValue());
        verify(messenger).unregisterOutgoingPluginChannel(plugin, IViewPacket.CHANNEL);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bothConditionsAndOnlyTheLatestFrameAreRequired(boolean packFirst) {
        var old = image();
        var current = image();
        output.put(block, key, old);
        assertTrue(tasks.isEmpty());
        output.connect(player);
        var observer = observers.getFirst();
        if (packFirst) {
            observer.ready(true);
        } else {
            observer.chunk(-1, 1, true);
        }
        assertTrue(tasks.isEmpty());
        observer.ready(true);
        observer.chunk(-1, 1, true);
        output.put(block, key, current);
        output.put(block, key, current);
        assertEquals(1, tasks.size());
        tasks.remove().run();
        verify(old, never()).stack();
        var link = links.getFirst();
        verify(link).spawn(player, key.x(), key.y(), key.z(), 4.5f, key.range(), current.stack(), current.matrix(key));
        output.put(block, key, current);
        assertTrue(tasks.isEmpty());
        var next = image();
        output.put(block, key, next);
        tasks.remove().run();
        verify(link).update(player, 41, next.stack(), next.matrix(key), 0);
        observer.ready(false);
        observer.ready(true);
        tasks.remove().run();
        verify(link).remove(player, new int[]{41});
        verify(link).spawn(player, key.x(), key.y(), key.z(), 4.5f, key.range(), next.stack(), next.matrix(key));
        output.remove(block, key);
        tasks.remove().run();
        verify(link).remove(player, new int[]{42});
        verifyNoMoreInteractions(link);
    }

    @Test
    void mergingPublishesOnlyTheCommittedLayoutAndIdenticalEditsDoNotWakeThePlayer() {
        var chunk = FoliaViewChunk.of(key.origin());
        var west = new FoliaDisplayKey(new FoliaBlockPosition(worldId, -8, 70, 16), FoliaGridSize.FOUR, false);
        var combined = new FoliaDisplayKey(west.origin(), FoliaGridSize.WIDE, false);
        var before = Map.of(west, image(), key, image());
        var after = Map.of(combined, image());
        output.connect(player);
        var observer = observers.getFirst();
        observer.ready(true);
        observer.chunk(-1, 1, true);
        output.commit(block, chunk, Set.of(), before);
        tasks.remove().run();
        var link = links.getFirst();
        verify(link, times(2)).spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(),
                any(), any());
        output.commit(block, chunk, before.keySet(), after);
        assertEquals(1, tasks.size());
        clearInvocations(link);
        tasks.remove().run();
        var order = inOrder(link);
        order.verify(link).remove(eq(player), argThat(ids -> ids.length == 2 && ids[0] + ids[1] == 83));
        order.verify(link).spawn(eq(player), eq(combined.x()), eq(combined.y()), eq(combined.z()),
                eq(8.5f), eq(combined.range()), any(), any());
        verifyNoMoreInteractions(link);
        output.commit(block, chunk, Set.of(), after);
        assertTrue(tasks.isEmpty());
        output.commit(block, chunk, after.keySet(), before);
        output.unload(chunk);
        tasks.remove().run();
        verify(link).remove(player, new int[]{43});
        verifyNoMoreInteractions(link);
    }

    @Test
    void unloadingBeforeDispatchAndLeavingDuringAnUpdateCannotLeakDisplays() {
        output.connect(player);
        var observer = observers.getFirst();
        var link = links.getFirst();
        observer.chunk(-1, 1, true);
        observer.ready(true);
        output.put(block, key, image());
        output.unload(FoliaViewChunk.of(key.origin()));
        tasks.remove().run();
        verifyNoInteractions(link);
        output.put(block, key, image());
        tasks.remove().run();
        output.put(block, key, image());
        observer.chunk(-1, 1, false);
        tasks.remove().run();
        verify(link).remove(player, new int[]{41});
        verify(link, never()).update(any(), anyInt(), any(), any(), anyInt());
        output.put(block, key, image());
        assertTrue(tasks.isEmpty());
    }

    @Test
    void aFailedSendWaitsForAnExplicitRefreshAndKeepsOtherChunksIndependent() {
        output.connect(player);
        var observer = observers.getFirst();
        var link = links.getFirst();
        var failure = new IllegalStateException("模拟发送失败");
        var item = image();
        var other = new FoliaDisplayKey(new FoliaBlockPosition(worldId, 0, 70, 16), FoliaGridSize.FOUR, false);
        when(link.spawn(eq(player), eq(key.x()), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any()))
                .thenThrow(failure).thenReturn(45);
        observer.chunk(-1, 1, true);
        observer.chunk(0, 1, true);
        observer.ready(true);
        output.put(block, key, item);
        output.put(block, other, image());
        tasks.remove().run();
        verify(logger).warn(eq("方块渲染"), contains(user.toString()), same(failure));
        verify(link).spawn(eq(player), eq(other.x()), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        assertTrue(tasks.isEmpty());
        output.put(block, key, item);
        tasks.remove().run();
        verify(link, times(2)).spawn(eq(player), eq(key.x()), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
        output.put(block, key, item);
        assertTrue(tasks.isEmpty());
        output.unload(FoliaViewChunk.of(key.origin()));
        tasks.remove().run();
        verify(link).remove(player, new int[]{45});
    }

    @Test
    void worldRoundTripRebindsEvenWhenTheFinalWorldIsUnchanged() {
        output.connect(player);
        var previous = observers.getFirst();
        previous.reset();
        previous.reset();
        assertEquals(1, tasks.size());
        tasks.remove().run();
        verify(links.getFirst()).close();
        assertEquals(2, observers.size());
        previous.ready(true);
        previous.chunk(-1, 1, true);
        output.put(block, key, image());
        assertTrue(tasks.isEmpty());
        var current = observers.getLast();
        current.ready(true);
        current.chunk(-1, 1, true);
        tasks.remove().run();
        verify(links.getLast()).spawn(eq(player), anyDouble(), anyDouble(), anyDouble(), anyFloat(), anyFloat(), any(), any());
    }

    @Test
    void lateCallbacksCannotWriteToANewLoginOrOutliveClose() {
        output.connect(player);
        output.put(block, key, image());
        var previous = observers.getFirst();
        previous.ready(true);
        previous.chunk(-1, 1, true);
        when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(user, "View", UUID.randomUUID()));
        output.connect(player);
        previous.disconnected();
        tasks.remove().run();
        verify(links.getFirst()).close();
        verifyNoMoreInteractions(links.getFirst());
        var current = observers.getLast();
        current.ready(true);
        current.chunk(-1, 1, true);
        output.close();
        output.close();
        tasks.remove().run();
        current.reset();
        output.connect(player);
        assertEquals(2, observers.size());
        verify(links.getLast()).close();
        verifyNoMoreInteractions(links.getLast());
        assertTrue(tasks.isEmpty());
    }
}
