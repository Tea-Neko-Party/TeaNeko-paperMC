package org.zexnocs.teaneko.mc.feature.wand;

import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.render.FoliaBlockPreview;
import org.zexnocs.teaneko.mc.core.render.FoliaLocalPreview;
import org.zexnocs.teaneko.view.BlockPreviewFrame;
import org.zexnocs.teaneko.view.ILocalPreviewPacket;
import org.zexnocs.teaneko.view.LocalPreviewCodec;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 模拟实体调度器的实际回调顺序，验证展示不授予放置权限、不跨区域强读，旧任务不能在重启后继续。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
class WandPreviewTest {
    private final JavaPlugin plugin = mock();
    private final Player player = mock();
    private final ItemStack wand = mock();
    private final World world = mock();
    private final WandService tools = mock();
    private final FoliaBlockPreview channel = mock();
    private final FoliaExecutionService execution = mock();
    private final FoliaPlayerDirectory players = mock();
    private final FoliaOnlinePlayerRef ref = new FoliaOnlinePlayerRef(UUID.randomUUID(), "测试", UUID.randomUUID());
    private final WandPreview preview = new WandPreview(tools, channel, players, execution, mock(ILogger.class));
    private final ArrayDeque<Consumer<Player>> tasks = new ArrayDeque<>();
    private final ArrayDeque<Consumer<Player>> timeouts = new ArrayDeque<>();
    private final ArrayDeque<ILocalPreviewPacket> received = new ArrayDeque<>();
    private FoliaLocalPreview local;

    @BeforeEach
    void prepare() {
        FoliaMenuTypeFixture.initialize();
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        var messenger = mock(Messenger.class);
        when(server.getMessenger()).thenReturn(messenger);
        when(messenger.registerIncomingPluginChannel(eq(plugin), eq(ILocalPreviewPacket.CHANNEL), any()))
                .thenAnswer(call -> {
                    local = call.getArgument(2);
                    return null;
                });
        when(plugin.getServer()).thenReturn(server);
        when(players.onlinePlayers()).thenReturn(Set.of(ref));
        when(players.referenceOf(player)).thenReturn(ref);
        when(players.isOnline(ref)).thenReturn(true);
        var tool = new ILocalPreviewPacket.Item(DUSK_BELL_WAND.asString(), 1, "minecraft:echo_shard");
        when(tools.localRules()).thenReturn(new FoliaLocalPreview.Definition(tool, 24, List.of()));
        when(execution.runForPlayer(eq(ref), any())).thenAnswer(call -> {
            Consumer<Player> job = call.getArgument(1);
            job.accept(player);
            return CompletableFuture.completedFuture(null);
        });
        when(execution.runForPlayerLater(eq(ref), anyLong(), any())).thenAnswer(call -> {
            if (call.getArgument(1, Long.class) == 100L) {
                timeouts.addLast(call.getArgument(2));
                return new CompletableFuture<Void>();
            }
            tasks.addLast(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        doAnswer(call -> {
            received.add(LocalPreviewCodec.decode(call.getArgument(2)));
            return null;
        }).when(player).sendPluginMessage(eq(plugin), eq(ILocalPreviewPacket.CHANNEL), any());
        var inventory = mock(PlayerInventory.class);
        when(inventory.getItemInMainHand()).thenReturn(wand);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getWorld()).thenReturn(world);
        when(world.getName()).thenReturn("world");
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(player.isValid()).thenReturn(true);
        when(player.getEyeLocation()).thenReturn(new Location(world, 0.25, 66, 15.75, 0, 0));
        var reach = mock(AttributeInstance.class);
        when(reach.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(reach);
        when(tools.holding(wand)).thenReturn(true);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        preview.initialize(plugin);
    }

    @AfterEach
    void close() {
        preview.close();
    }

    @Test
    void stopsImmediatelyAfterLosingTheToolWithOrWithoutAMod() {
        when(tools.holding(wand)).thenReturn(false);
        tasks.removeFirst().accept(player);
        assertTrue(tasks.isEmpty());
        verify(player, never()).getEyeLocation();
        verify(tools, never()).preview(any(), any(), any(), any());
        preview.close();
        when(channel.available(player)).thenReturn(true);
        preview.initialize(plugin);
        tasks.removeFirst().accept(player);
        assertTrue(tasks.isEmpty());
        verify(player, never()).getEyeLocation();
        verify(channel, never()).show(any(), any(), any(), any(), any());
    }

    @Test
    void lateRegistrationStartsOnlyOneCheckAndQuitRetiresIt() {
        when(tools.holding(wand)).thenReturn(false);
        tasks.removeFirst().accept(player);
        when(tools.holding(wand)).thenReturn(true);
        assertTrue(tasks.isEmpty());
        preview.registered(new PlayerRegisterChannelEvent(player, "test:other"));
        assertTrue(tasks.isEmpty());
        var registration = new PlayerRegisterChannelEvent(player, BlockPreviewFrame.CHANNEL);
        preview.registered(registration);
        preview.registered(registration);
        assertEquals(1, tasks.size());
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        preview.quit(quit);
        when(channel.available(player)).thenReturn(true);
        tasks.removeFirst().accept(player);
        assertTrue(tasks.isEmpty());
        verify(player, never()).getEyeLocation();
        verify(channel, never()).show(any(), any(), any(), any(), any());
    }

    @Test
    void vanillaUsesOnlyPersonalParticlesAndDoesNotProbeEveryTick() {
        var anchor = mock(Block.class);
        when(anchor.getWorld()).thenReturn(world);
        var ray = new RayTraceResult(new Vector(0.3, 1, 0.4), anchor, BlockFace.UP);
        when(player.rayTraceBlocks(4.5, FluidCollisionMode.NEVER)).thenReturn(ray);
        var plan = mock(WandPlan.class);
        var targets = Map.of(anchor, mock(BlockData.class));
        when(plan.targets()).thenReturn(targets);
        when(tools.preview(player, anchor, BlockFace.UP, new Vector(0.3, 1, 0.4))).thenReturn(plan);
        when(channel.tryParticleProbe()).thenReturn(false, true);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 1)).thenReturn(true);
            tasks.removeFirst().accept(player);
            verify(player, never()).rayTraceBlocks(anyDouble(), any());
            tasks.removeFirst().accept(player);
            tasks.removeFirst().accept(player);
            verify(execution, times(3)).runForPlayerLater(eq(ref), eq(4L), any());
            verify(player).rayTraceBlocks(anyDouble(), any());
            verify(channel).particles(player, anchor, BlockFace.UP, targets, 0);
            verify(channel, never()).show(any(), any(), any(), any(), any());
            verify(player, never()).sendPluginMessage(any(), anyString(), any());
            verify(plan, never()).place(any(), any());
        }
    }

    private void receive(ILocalPreviewPacket packet) {
        local.onPluginMessageReceived(ILocalPreviewPacket.CHANNEL, player, LocalPreviewCodec.encode(packet));
    }

    @Test
    void echoedGrantStopsEveryServerProbeAndRevokeResumesOnlyParticles() {
        when(channel.available(player)).thenReturn(true);
        when(player.getListeningPluginChannels()).thenReturn(Set.of(ILocalPreviewPacket.CHANNEL, BlockPreviewFrame.CHANNEL));
        var hello = new ILocalPreviewPacket.Hello(UUID.randomUUID(), true);
        receive(hello);
        var rules = assertInstanceOf(ILocalPreviewPacket.Rules.class, received.removeFirst());
        assertEquals(hello.nonce(), rules.nonce());
        receive(new ILocalPreviewPacket.Ready(UUID.randomUUID()));
        receive(rules);
        assertTrue(received.isEmpty());
        var ready = new ILocalPreviewPacket.Ready(rules.grant());
        receive(ready);
        assertEquals(ready, received.removeFirst());
        preview.registered(new PlayerRegisterChannelEvent(player, BlockPreviewFrame.CHANNEL));
        tasks.removeFirst().accept(player);
        timeouts.removeFirst().accept(player);
        assertTrue(tasks.isEmpty());
        verify(player, never()).getEyeLocation();
        verify(channel, never()).tryParticleProbe();
        verify(tools, never()).preview(any(), any(), any(), any());
        receive(new ILocalPreviewPacket.Revoke(UUID.randomUUID()));
        assertTrue(tasks.isEmpty());
        receive(new ILocalPreviewPacket.Revoke(rules.grant()));
        receive(ready);
        assertTrue(received.isEmpty());
        tasks.removeFirst().accept(player);
        verify(channel).tryParticleProbe();
        verify(channel, never()).show(any(), any(), any(), any(), any());
    }

    @Test
    void disableAndLaterReplacementInvalidateOldGrantsAndTimeouts() {
        when(player.getListeningPluginChannels()).thenReturn(Set.of(ILocalPreviewPacket.CHANNEL));
        var first = new ILocalPreviewPacket.Hello(UUID.randomUUID(), true);
        receive(first);
        var old = assertInstanceOf(ILocalPreviewPacket.Rules.class, received.removeFirst());
        receive(new ILocalPreviewPacket.Hello(UUID.randomUUID(), false));
        receive(first);
        receive(new ILocalPreviewPacket.Ready(old.grant()));
        tasks.removeFirst().accept(player);
        assertTrue(tasks.isEmpty());
        assertTrue(received.isEmpty());
        verify(player, never()).getEyeLocation();
        receive(new ILocalPreviewPacket.Hello(UUID.randomUUID(), true));
        var next = assertInstanceOf(ILocalPreviewPacket.Rules.class, received.removeFirst());
        assertNotEquals(old.grant(), next.grant());
        timeouts.removeFirst().accept(player);
        assertTrue(received.isEmpty());
        timeouts.removeFirst().accept(player);
        assertEquals(new ILocalPreviewPacket.Revoke(next.grant()), received.removeFirst());
        receive(new ILocalPreviewPacket.Ready(next.grant()));
        assertTrue(received.isEmpty());
        tasks.removeFirst().accept(player);
        verify(channel).tryParticleProbe();
    }

    @Test
    void checksTheWholeRayBeforeTracingAndLetsOnlyTheCurrentConnectionRenew() {
        when(channel.available(player)).thenReturn(true);
        var anchor = mock(Block.class);
        when(anchor.getY()).thenReturn(65);
        when(anchor.getZ()).thenReturn(17);
        var ray = new RayTraceResult(new Vector(0.25, 66, 17.75), anchor, BlockFace.UP);
        when(player.rayTraceBlocks(4.5, FluidCollisionMode.NEVER)).thenReturn(ray).thenReturn(null);
        var plan = mock(WandPlan.class);
        var targets = Map.of(mock(Block.class), mock(BlockData.class));
        when(plan.targets()).thenReturn(targets);
        when(tools.preview(player, anchor, BlockFace.UP, new Vector(0.25, 1, 0.75))).thenReturn(plan);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
            tasks.removeFirst().accept(player);
            verify(world, never()).isChunkLoaded(0, 1);
            verify(player, never()).rayTraceBlocks(anyDouble(), any());
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 1)).thenReturn(true);
            when(world.isChunkLoaded(0, 1)).thenReturn(false);
            player.getEyeLocation().setYaw(0.1f);
            tasks.removeFirst().accept(player);
            verify(player, never()).rayTraceBlocks(anyDouble(), any());
            when(world.isChunkLoaded(0, 1)).thenReturn(true);
            player.getEyeLocation().setX(0.26);
            tasks.removeFirst().accept(player);
            verify(channel).show(player, anchor, BlockFace.UP, DUSK_BELL_WAND, targets);
            tasks.removeFirst().accept(player);
            verify(player).rayTraceBlocks(4.5, FluidCollisionMode.NEVER);
            tasks.removeFirst().accept(player);
            verify(channel, times(3)).clear(player);
            verify(execution, times(6)).runForPlayerLater(eq(ref), eq(1L), any());
            verify(plan, never()).place(any(), any());
            var late = tasks.removeFirst();
            preview.close();
            preview.initialize(plugin);
            late.accept(player);
            assertEquals(1, tasks.size());
            verify(player, times(2)).rayTraceBlocks(anyDouble(), any());
        }
    }

    @Test
    void interactionRechecksNextTickWithoutClearingAnUnchangedPlan() {
        when(channel.available(player)).thenReturn(true);
        var anchor = mock(Block.class);
        var ray = new RayTraceResult(new Vector(0.3, 1, 0.4), anchor, BlockFace.UP);
        when(player.rayTraceBlocks(4.5, FluidCollisionMode.NEVER)).thenReturn(ray, ray, null);
        var plan = mock(WandPlan.class);
        var targets = Map.of(mock(Block.class), mock(BlockData.class));
        when(plan.targets()).thenReturn(targets);
        when(tools.preview(player, anchor, BlockFace.UP, new Vector(0.3, 1, 0.4))).thenReturn(plan);
        var click = mock(PlayerInteractEvent.class);
        when(click.getPlayer()).thenReturn(player);
        when(click.getAction()).thenReturn(Action.RIGHT_CLICK_BLOCK);
        when(click.getHand()).thenReturn(EquipmentSlot.HAND);
        when(click.getItem()).thenReturn(wand);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
            bukkit.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 1)).thenReturn(true);
            tasks.removeFirst().accept(player);
            preview.interacted(click);
            tasks.removeFirst().accept(player);
            verify(channel, times(2)).show(player, anchor, BlockFace.UP, DUSK_BELL_WAND, targets);
            verify(channel, never()).clear(player);
            preview.interacted(click);
            tasks.removeFirst().accept(player);
            verify(channel).clear(player);
            assertEquals(1, tasks.size());
        }
    }
}
