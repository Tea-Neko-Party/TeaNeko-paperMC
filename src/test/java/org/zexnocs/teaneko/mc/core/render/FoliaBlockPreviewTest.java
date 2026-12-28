package org.zexnocs.teaneko.mc.core.render;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.Messenger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.junit.jupiter.api.parallel.Resources;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.view.BlockPreviewFrame;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Cell;
import org.zexnocs.teaneko.view.BlockPreviewFrame.Position;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 核验单连接虚影帧和原版粒子的实际输出、轮转、额度与关闭，不加载、读取或修改目标格实物。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.10.0
 */
class FoliaBlockPreviewTest {
    private static final NamespacedKey TOOL = new NamespacedKey("test", "tool");
    private final FoliaPlayerDirectory players = mock(FoliaPlayerDirectory.class);
    private final JavaPlugin plugin = mock(JavaPlugin.class);
    private final Messenger messenger = mock(Messenger.class);
    private final Player player = mock(Player.class);
    private final World world = mock(World.class);
    private final ItemStack offhand = mock(ItemStack.class);
    private final Block anchor = block(-17, 21);
    private final Block target = block(-16, 21);
    private final BlockData state = mock(BlockData.class);
    private final List<BlockPreviewFrame> frames = new ArrayList<>();
    private final FoliaBlockPreview preview = new FoliaBlockPreview(players, mock(ILogger.class));

    private Block block(int x, int z) {
        var block = mock(Block.class);
        when(block.getWorld()).thenReturn(world);
        when(block.getX()).thenReturn(x);
        when(block.getY()).thenReturn(-58);
        when(block.getZ()).thenReturn(z);
        return block;
    }

    @BeforeEach
    void open() {
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(manager);
        when(server.getMessenger()).thenReturn(messenger);
        when(world.getKey()).thenReturn(NamespacedKey.minecraft("overworld"));
        when(player.getWorld()).thenReturn(world);
        when(player.isOnline()).thenReturn(true);
        when(player.getListeningPluginChannels()).thenReturn(Set.of(BlockPreviewFrame.CHANNEL));
        when(players.referenceOf(player)).thenReturn(new FoliaOnlinePlayerRef(UUID.randomUUID(), "Builder", UUID.randomUUID()));
        var inventory = mock(PlayerInventory.class);
        var main = mock(ItemStack.class);
        var material = mock(Material.class);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getHeldItemSlot()).thenReturn(4);
        when(inventory.getItemInMainHand()).thenReturn(main);
        when(inventory.getItemInOffHand()).thenReturn(offhand);
        when(main.getAmount()).thenReturn(3);
        when(offhand.getAmount()).thenReturn(24);
        when(offhand.getType()).thenReturn(material);
        when(material.key()).thenReturn(NamespacedKey.minecraft("oak_log"));
        when(state.getAsString()).thenReturn("minecraft:oak_log[axis=x]");
        doAnswer(call -> {
            frames.add(BlockPreviewFrame.decode(call.getArgument(2)));
            return null;
        }).when(player).sendPluginMessage(eq(plugin), eq(BlockPreviewFrame.CHANNEL), any(byte[].class));
        preview.initialize(plugin);
    }

    @AfterEach
    void stop() {
        preview.close();
    }

    @Test
    void sendsOnlyToListeningConnectionAndReleasesChannel() {
        when(player.getListeningPluginChannels()).thenReturn(Set.of("teaneko:view"));
        assertFalse(preview.available(player));
        preview.show(player, anchor, BlockFace.EAST, TOOL, Map.of(target, state));
        preview.clear(player);
        verifyNoInteractions(state);
        assertTrue(frames.isEmpty());
        when(player.getListeningPluginChannels()).thenReturn(Set.of(BlockPreviewFrame.CHANNEL));
        assertTrue(preview.available(player));
        preview.close();
        preview.close();
        verify(messenger).unregisterOutgoingPluginChannel(plugin, BlockPreviewFrame.CHANNEL);
        assertFalse(preview.available(player));
        preview.show(player, anchor, BlockFace.EAST, TOOL, Map.of(target, state));
        assertTrue(frames.isEmpty());
    }

    @Test
    @ResourceLock(Resources.SYSTEM_PROPERTIES)
    void disablingClientChannelKeepsPrivateParticlesAndRotatesFromFirstUnsentTarget() {
        preview.close();
        var old = System.setProperty("teaneko.render.client", "false");
        try {
            preview.initialize(plugin);
        } finally {
            if (old == null) {
                System.clearProperty("teaneko.render.client");
            } else {
                System.setProperty("teaneko.render.client", old);
            }
        }
        assertFalse(preview.available(player));
        assertTrue(preview.tryParticleProbe());
        var targets = new LinkedHashMap<Block, BlockData>();
        for (int z = 21; z <= 45; z++) {
            targets.put(block(-16, z), state);
        }
        var points = new ArrayList<Double>();
        doAnswer(call -> {
            points.add(call.getArgument(3));
            return null;
        }).when(player).spawnParticle(eq(Particle.DUST),
                eq(-15.5), eq(-57.5), anyDouble(), eq(1), eq(0.0), eq(0.0), eq(0.0), eq(0.0),
                any(Particle.DustOptions.class), eq(false));
        when(player.getEyeLocation()).thenReturn(new Location(world, -14, -56, 21));
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        try (var ownership = mockStatic(Bukkit.class)) {
            ownership.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            ownership.when(() -> Bukkit.isOwnedByCurrentRegion(eq(world), anyInt(), anyInt())).thenReturn(true);
            long start = System.nanoTime();
            int cursor = 0;
            for (int round = 0; round < 12; round++) {
                int before = points.size();
                cursor = preview.particles(player, anchor, BlockFace.EAST, targets, cursor);
                assertTrue(points.size() - before <= 24);
            }
            // 从首次申请起计算实际经过的窗口，调试暂停或慢速环境跨窗也不要求丢弃新额度。
            long windows = 1 + (System.nanoTime() - start) / 50_000_000L;
            int sent = points.size();
            assertTrue(sent >= 192 && sent <= windows * 192);
            assertEquals(21.5, points.getFirst());
            assertEquals(44.5, points.get(23));
            assertEquals(45.5, points.get(24));
            assertEquals(21.5, points.get(25));
            assertEquals(sent % targets.size(), cursor);
            preview.close();
            assertFalse(preview.tryParticleProbe());
            preview.particles(player, anchor, BlockFace.EAST, targets, 0);
            assertEquals(sent, points.size());
        }
        verifyNoInteractions(state);
        assertTrue(frames.isEmpty());
    }

    @Test
    void skipsForeignUnloadedAndDistantTargetsAndMarksTheExposedMergeFace() {
        when(player.getListeningPluginChannels()).thenReturn(Set.of());
        when(player.getEyeLocation()).thenReturn(new Location(world, -17, -55, 21));
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.isChunkLoaded(-2, 2)).thenReturn(false);
        var targets = new LinkedHashMap<Block, BlockData>();
        targets.put(anchor, state);
        targets.put(target, state);
        targets.put(block(-17, 32), state);
        targets.put(block(-17, 64), state);
        var otherWorld = block(-18, 21);
        var foreign = mock(World.class);
        when(otherWorld.getWorld()).thenReturn(foreign);
        targets.put(otherWorld, state);
        try (var ownership = mockStatic(Bukkit.class)) {
            ownership.when(() -> Bukkit.isOwnedByCurrentRegion(player)).thenReturn(true);
            ownership.when(() -> Bukkit.isOwnedByCurrentRegion(eq(world), eq(-2), anyInt())).thenReturn(true);
            preview.particles(player, anchor, BlockFace.UP, targets, 0);
        }
        verify(player).spawnParticle(eq(Particle.DUST), eq(-16.5), eq(-56.96), eq(21.5),
                eq(1), eq(0.0), eq(0.0), eq(0.0), eq(0.0), any(Particle.DustOptions.class), eq(false));
        verify(player).spawnParticle(any(), anyDouble(), anyDouble(), anyDouble(), anyInt(),
                anyDouble(), anyDouble(), anyDouble(), anyDouble(), any(), anyBoolean());
        verify(world, never()).isChunkLoaded(-1, 1);
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void boundsBurstBeforeRayTracingAndDropsBudgetOnClose() {
        int probes = 0;
        long start = System.nanoTime();
        for (int i = 0; i < 24; i++) {
            if (preview.tryParticleProbe()) {
                probes++;
            }
        }
        long windows = 1 + (System.nanoTime() - start) / 50_000_000L;
        assertTrue(probes >= 12 && probes <= windows * 12);
        preview.close();
        assertFalse(preview.tryParticleProbe());
        preview.initialize(plugin);
        assertTrue(preview.tryParticleProbe());
    }

    @Test
    void publishesDesiredStatesInOrderWithoutReadingWorldOrRetainingInputs() {
        var second = block(-16, 20);
        var rotated = mock(BlockData.class);
        when(rotated.getAsString()).thenReturn("minecraft:oak_log[axis=z]");
        var plan = new LinkedHashMap<Block, BlockData>();
        plan.put(target, state);
        plan.put(second, rotated);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        plan.clear();
        var scene = frames.getFirst().scene().orElseThrow();
        assertEquals("minecraft:overworld", scene.world());
        assertEquals(new Position(-17, -58, 21), scene.anchor());
        assertEquals("EAST", scene.face());
        assertEquals("test:tool", scene.tool());
        assertEquals("minecraft:oak_log", scene.item());
        assertEquals(4, scene.slot());
        assertEquals(3, scene.count());
        assertEquals(24, scene.amount());
        assertEquals(List.of(new Cell(new Position(-16, -58, 21), "minecraft:oak_log[axis=x]"),
                new Cell(new Position(-16, -58, 20), "minecraft:oak_log[axis=z]")), scene.targets());
        verify(target, never()).getBlockData();
        verify(second, never()).getBlockData();
        verify(world, never()).getBlockAt(anyInt(), anyInt(), anyInt());
    }

    @Test
    void supportsSameCellMergeAndMultiPartPlacementsWithoutAssumingItemEqualsBlock() {
        var material = offhand.getType();
        when(material.key()).thenReturn(NamespacedKey.minecraft("oak_slab"));
        when(state.getAsString()).thenReturn("minecraft:oak_slab[type=double,waterlogged=false]");
        preview.show(player, anchor, BlockFace.UP, TOOL, Map.of(anchor, state));
        var merged = frames.getFirst().scene().orElseThrow();
        assertEquals(merged.anchor(), merged.targets().getFirst().pos());
        assertEquals("minecraft:oak_slab[type=double,waterlogged=false]", merged.targets().getFirst().state());

        when(material.key()).thenReturn(NamespacedKey.minecraft("torch"));
        when(state.getAsString()).thenReturn("minecraft:wall_torch[facing=east]");
        preview.show(player, anchor, BlockFace.EAST, TOOL, Map.of(target, state));
        var attached = frames.getLast().scene().orElseThrow();
        assertEquals("minecraft:torch", attached.item());
        assertEquals("minecraft:wall_torch[facing=east]", attached.targets().getFirst().state());

        var upper = block(-16, 21);
        when(upper.getY()).thenReturn(-57);
        var top = mock(BlockData.class);
        when(material.key()).thenReturn(NamespacedKey.minecraft("oak_door"));
        when(state.getAsString()).thenReturn("minecraft:oak_door[half=lower]");
        when(top.getAsString()).thenReturn("minecraft:oak_door[half=upper]");
        var door = new LinkedHashMap<Block, BlockData>();
        door.put(target, state);
        door.put(upper, top);
        preview.show(player, anchor, BlockFace.EAST, TOOL, door);
        assertEquals(List.of(new Cell(new Position(-16, -58, 21), "minecraft:oak_door[half=lower]"),
                new Cell(new Position(-16, -57, 21), "minecraft:oak_door[half=upper]")),
                frames.getLast().scene().orElseThrow().targets());
    }

    @Test
    void mergesIdenticalFramesButRefreshesChangesHeartbeatAndClearImmediately() {
        var plan = Map.of(target, state);
        when(player.getTicksLived()).thenReturn(80, 83, 84, 85, 86);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        assertEquals(1, frames.size());
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        assertEquals(frames.getFirst().scene(), frames.getLast().scene());
        assertEquals(2, frames.size());
        when(offhand.getAmount()).thenReturn(19);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        when(state.getAsString()).thenReturn("minecraft:oak_log[axis=y]");
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        assertEquals(4, frames.size());
        preview.clear(player);
        preview.clear(player);
        assertEquals(5, frames.size());
        assertTrue(frames.getLast().scene().isEmpty());
        for (int i = 1; i < frames.size(); i++) {
            assertTrue(frames.get(i).sequence() > frames.get(i - 1).sequence());
        }
    }

    @Test
    void replacementConnectionReceivesIdenticalPlanAndOldDisconnectCannotClearIt() {
        var plan = Map.of(target, state);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        var old = players.referenceOf(player);
        var fresh = new FoliaOnlinePlayerRef(old.uuid(), old.name(), UUID.randomUUID());
        when(players.referenceOf(player)).thenReturn(fresh).thenThrow(new CancellationException()).thenReturn(fresh);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        preview.clear(player);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        assertEquals(2, frames.size());
        assertEquals(frames.getFirst().scene(), frames.getLast().scene());
        var differentWorld = mock(World.class);
        when(target.getWorld()).thenReturn(differentWorld);
        preview.show(player, anchor, BlockFace.EAST, TOOL, plan);
        assertEquals(3, frames.size());
        assertTrue(frames.getLast().scene().isEmpty());
    }
}
