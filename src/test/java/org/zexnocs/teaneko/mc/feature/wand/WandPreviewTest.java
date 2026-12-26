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
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRegisterChannelEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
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
import org.zexnocs.teaneko.view.BlockPreviewFrame;

import java.util.ArrayDeque;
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
 * @version MC-1.9.0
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

    @BeforeEach
    void prepare() {
        FoliaMenuTypeFixture.initialize();
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(manager);
        when(plugin.getServer()).thenReturn(server);
        when(players.onlinePlayers()).thenReturn(Set.of(ref));
        when(players.referenceOf(player)).thenReturn(ref);
        when(execution.runForPlayerLater(eq(ref), anyLong(), any())).thenAnswer(call -> {
            tasks.addLast(call.getArgument(2));
            return CompletableFuture.completedFuture(null);
        });
        var inventory = mock(PlayerInventory.class);
        when(inventory.getItemInMainHand()).thenReturn(wand);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getWorld()).thenReturn(world);
        when(player.isValid()).thenReturn(true);
        when(player.getEyeLocation()).thenReturn(new Location(world, 0.25, 66, 15.75, 0, 0));
        var reach = mock(AttributeInstance.class);
        when(reach.getValue()).thenReturn(4.5);
        when(player.getAttribute(any())).thenReturn(reach);
        when(tools.holding(wand)).thenReturn(true);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        preview.initialize(plugin);
        verify(manager).registerEvents(any(Listener.class), same(plugin));
    }

    @AfterEach
    void close() {
        preview.close();
    }

    @Test
    void stopsImmediatelyWithoutAChannelOrAfterLosingTheTool() {
        tasks.removeFirst().accept(player);
        assertTrue(tasks.isEmpty());
        verify(player, never()).getEyeLocation();
        verify(tools, never()).preview(any(), any(), any(), any());
        preview.close();
        when(channel.available(player)).thenReturn(true);
        when(tools.holding(wand)).thenReturn(false);
        preview.initialize(plugin);
        tasks.removeFirst().accept(player);
        assertTrue(tasks.isEmpty());
        verify(player, never()).getEyeLocation();
        verify(channel, never()).show(any(), any(), any(), any(), any());
    }

    @Test
    void lateRegistrationStartsOnlyOneCheckAndQuitRetiresIt() {
        tasks.removeFirst().accept(player);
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
            tasks.removeFirst().accept(player);
            verify(player, never()).rayTraceBlocks(anyDouble(), any());
            when(world.isChunkLoaded(0, 1)).thenReturn(true);
            tasks.removeFirst().accept(player);
            verify(channel).show(player, anchor, BlockFace.UP, DUSK_BELL_WAND, targets);
            tasks.removeFirst().accept(player);
            verify(channel, times(3)).clear(player);
            verify(execution, times(4)).runForPlayerLater(eq(ref), eq(2L), any());
            verify(plan, never()).place(any(), any());
            var late = tasks.removeFirst();
            preview.close();
            preview.initialize(plugin);
            late.accept(player);
            assertEquals(1, tasks.size());
            verify(player, times(2)).rayTraceBlocks(anyDouble(), any());
        }
    }
}
