package org.zexnocs.teaneko.mc.feature.rtp;

import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Waterlogged;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过随机传送入口验证世界范围、净空、异步回执和按玩家独立的冷却。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
 */
class RtpServiceTest {
    private final JavaPlugin plugin = mock();
    private final YamlConfiguration config = new YamlConfiguration();
    private final FoliaExecutionService execution = mock();
    private final FoliaPlayerDirectory players = mock();
    private RtpService service;
    private final FoliaOnlinePlayerRef user = new FoliaOnlinePlayerRef(UUID.randomUUID(), "茶猫", UUID.randomUUID());
    private final FoliaLocationSnapshot origin = new FoliaLocationSnapshot("生存", -32.4, 74, 30.8, 80, -15);
    private final World world = mock();
    private final WorldBorder border = mock();
    private final Block ground = mock();
    private final Block feet = mock();
    private final Block head = mock();
    private final Player entity = mock();
    private final List<FoliaLocationSnapshot> transfers = new ArrayList<>();
    private CompletableFuture<Boolean> result = CompletableFuture.completedFuture(true);

    @BeforeEach
    void prepare(@TempDir Path dataDirectory) {
        service = new RtpService(execution, players, dataDirectory.toString());
        when(plugin.getConfig()).thenReturn(config);
        when(players.isOnline(any())).thenReturn(true);
        when(entity.getWorld()).thenReturn(world);
        when(entity.hasPermission(RtpService.PERMISSION)).thenReturn(true);
        when(world.getName()).thenReturn(origin.worldName());
        when(world.getWorldBorder()).thenReturn(border);
        when(border.getSize()).thenReturn(20_000.0);
        when(border.getMaxSize()).thenReturn(59_999_968.0);
        when(border.getCenter()).thenReturn(new Location(world, 0, 0, 0));
        when(border.isInside(any())).thenReturn(true);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getHighestBlockYAt(anyInt(), anyInt(), eq(HeightMap.MOTION_BLOCKING_NO_LEAVES))).thenReturn(65);
        BlockData data = mock();
        when(ground.getType()).thenReturn(Material.STONE);
        when(ground.isSolid()).thenReturn(true);
        when(ground.getBlockData()).thenReturn(data);
        when(data.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        when(feet.isEmpty()).thenReturn(true);
        when(head.isEmpty()).thenReturn(true);
        when(world.getBlockAt(anyInt(), eq(65), anyInt())).thenReturn(ground);
        when(world.getBlockAt(anyInt(), eq(66), anyInt())).thenReturn(feet);
        when(world.getBlockAt(anyInt(), eq(67), anyInt())).thenReturn(head);
        when(execution.<RtpArea>supplyAtRegion(any(), any())).thenAnswer(call -> {
            Function<Location, RtpArea> action = call.getArgument(1);
            return CompletableFuture.completedFuture(action.apply(location(call.getArgument(0))));
        });
        when(execution.<FoliaLocationSnapshot>supplyAtChunk(any(), any(), any())).thenAnswer(call -> {
            Location candidate = location(call.getArgument(0));
            Predicate<Location> eligible = call.getArgument(1);
            Function<Location, Optional<FoliaLocationSnapshot>> action = call.getArgument(2);
            var landing = eligible.test(candidate) ? action.apply(candidate) : Optional.empty();
            return CompletableFuture.completedFuture(landing);
        });
        when(execution.teleportPlayer(any(), any(), any())).thenAnswer(call -> {
            Predicate<Player> allowed = call.getArgument(2);
            if (!allowed.test(entity)) {
                return CompletableFuture.completedFuture(false);
            }
            transfers.add(call.getArgument(1));
            return result;
        });
    }

    private Location location(FoliaLocationSnapshot point) {
        return new Location(world, point.x(), point.y(), point.z(), point.yaw(), point.pitch());
    }

    private String run(FoliaOnlinePlayerRef player) throws Exception {
        return service.randomTeleport(player, origin).toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @AfterEach
    void close() {
        service.close();
    }

    @Test
    void successStartsTheDefaultCooldownOnlyForTheSameAccount() throws Exception {
        service.initialize(plugin);
        result = new CompletableFuture<>();
        var first = service.randomTeleport(user, origin).toCompletableFuture();
        assertTrue(run(user).contains("正在"));
        assertFalse(first.isDone());
        result.complete(true);
        assertTrue(first.get(1, TimeUnit.SECONDS).contains("已随机传送"));
        assertTrue(run(new FoliaOnlinePlayerRef(user.uuid(), user.name(), UUID.randomUUID())).contains("60 秒"));
        assertTrue(run(new FoliaOnlinePlayerRef(UUID.randomUUID(), "其他玩家")).contains("已随机传送"));
        assertEquals(2, transfers.size());
        for (var target : transfers) {
            assertTrue(target.x() >= origin.x() - 5000 && target.x() < origin.x() + 5000);
            assertTrue(target.z() >= origin.z() - 5000 && target.z() < origin.z() + 5000);
            assertEquals(66, target.y());
            assertEquals(origin.yaw(), target.yaw());
            assertEquals(origin.pitch(), target.pitch());
            assertEquals(origin.worldName(), target.worldName());
        }
    }

    @Test
    void translatedCoordinatesUseTheRealLandingAndDoNotAffectCooldown(@TempDir Path root) throws Exception {
        var file = Files.createDirectories(root.resolve("i18n/zh_cn")).resolve("rtp.json");
        Files.writeString(file, """
                {"rtp.success":"高度 {y}，南北 {z}，东西 {x}", "rtp.cooldown":"等待 {seconds}"}
                """);
        service.close();
        service = new RtpService(execution, players, root.toString());
        service.initialize(plugin);
        Files.writeString(file, "不应在玩家请求时加载");
        var response = run(user);
        var landing = transfers.getFirst();
        assertEquals("高度 66，南北 " + (int) Math.floor(landing.z())
                + "，东西 " + (int) Math.floor(landing.x()), response);
        assertEquals("等待 60", run(user));
        assertEquals(1, transfers.size());
    }

    @ParameterizedTest
    @CsvSource({"0,-10,-4999.5,-5009.5", "0.5,-0.5,-4999.5,-5000.5", "-32.4,30.8,-5031.5,-4968.5"})
    void legacyRadiusAllowsExactlyTenThousandColumnsIncludingAllFourCorners(
            double x, double z, double firstX, double firstZ) throws Exception {
        config.set("rtp.radius", 1000);
        config.set("rtp.cooldown-seconds", 0);
        var start = new FoliaLocationSnapshot(origin.worldName(), x, 74, z, 0, 0);
        // 边界只允许一个格心，四个角和四条边外的结果不依赖随机数。
        when(border.getSize()).thenReturn(1.0);
        service.initialize(plugin);
        for (double cornerX : new double[]{firstX, firstX + 9999}) {
            for (double cornerZ : new double[]{firstZ, firstZ + 9999}) {
                when(border.getCenter()).thenReturn(new Location(world, cornerX, 0, cornerZ));
                service.randomTeleport(user, start).toCompletableFuture().get(1, TimeUnit.SECONDS);
                assertEquals(new FoliaLocationSnapshot(origin.worldName(), cornerX, 66, cornerZ, 0, 0),
                        transfers.getLast());
            }
        }
        for (var outside : List.of(new Location(world, firstX - 1, 0, firstZ),
                new Location(world, firstX + 10_000, 0, firstZ), new Location(world, firstX, 0, firstZ - 1),
                new Location(world, firstX, 0, firstZ + 10_000))) {
            when(border.getCenter()).thenReturn(outside);
            assertTrue(service.randomTeleport(user, start).toCompletableFuture().get(1, TimeUnit.SECONDS)
                    .contains("未找到安全落点"));
        }
        verify(execution, times(4)).supplyAtChunk(any(), any(), any());
        assertEquals(4, transfers.size());
    }

    @Test
    void customSideLengthClipsToBorderAndSkipsTheOriginalColumnBeforeChunkLoading() throws Exception {
        config.set("rtp.side-length", 3);
        config.set("rtp.radius", 1000);
        when(border.getSize()).thenReturn(1.0);
        when(border.getCenter()).thenReturn(new Location(world, -32.5, 0, 30.5));
        service.initialize(plugin);
        assertTrue(run(user).contains("未找到安全落点"));
        when(border.getCenter()).thenReturn(new Location(world, -30.5, 0, 30.5));
        assertTrue(run(user).contains("未找到安全落点"));
        verify(execution, never()).supplyAtChunk(any(), any(), any());
        // 边界内只剩起点与东侧相邻格，必须选到后者。
        when(border.getSize()).thenReturn(2.0);
        when(border.getCenter()).thenReturn(new Location(world, -32, 0, 30.5));
        assertTrue(run(user).contains("已随机传送"));
        assertEquals(-31.5, transfers.getFirst().x());
        assertEquals(30.5, transfers.getFirst().z());
        verify(execution).supplyAtChunk(any(), any(), any());
    }

    @Test
    void rejectedAndExceptionalTransfersReleaseTheSearchWithoutChargingCooldown() throws Exception {
        config.set("rtp.cooldown-seconds", 35);
        service.initialize(plugin);
        result = CompletableFuture.completedFuture(false);
        assertTrue(run(user).contains("未完成"));
        result = CompletableFuture.failedFuture(new IllegalStateException("世界已卸载"));
        assertThrows(ExecutionException.class, () -> run(user));
        World other = mock();
        when(other.getName()).thenReturn("其他世界");
        when(entity.getWorld()).thenReturn(other);
        assertTrue(run(user).contains("未完成"));
        when(entity.getWorld()).thenReturn(world);
        result = CompletableFuture.completedFuture(true);
        assertTrue(run(user).contains("已随机传送"));
        assertTrue(run(user).contains("35 秒"));
    }

    @Test
    void revokingPermissionWhileSearchingPreventsTeleportWithoutChargingCooldown() throws Exception {
        var lookup = new CompletableFuture<Optional<FoliaLocationSnapshot>>();
        doReturn(lookup).when(execution).supplyAtChunk(any(), any(), any());
        service.initialize(plugin);
        var waiting = service.randomTeleport(user, origin).toCompletableFuture();
        when(entity.hasPermission(RtpService.PERMISSION)).thenReturn(false);
        lookup.complete(Optional.of(new FoliaLocationSnapshot("生存", 1.5, 73, 9.5, 0, 0)));
        assertTrue(waiting.get(1, TimeUnit.SECONDS).contains("未完成"));
        assertTrue(transfers.isEmpty());
        when(entity.hasPermission(RtpService.PERMISSION)).thenReturn(true);
        assertTrue(run(user).contains("已随机传送"));
    }

    @ParameterizedTest
    @EnumSource(value = Material.class, names = {"MAGMA_BLOCK", "CACTUS", "ICE", "PACKED_ICE", "BLUE_ICE",
            "FROSTED_ICE", "POWDER_SNOW", "OAK_LEAVES", "OAK_LOG", "WARPED_WART_BLOCK", "WATER", "LAVA"})
    void rejectsDangerousGroundWithBoundedAttempts(Material unsafe) throws Exception {
        service.initialize(plugin);
        when(ground.getType()).thenReturn(unsafe);
        when(ground.isLiquid()).thenReturn(unsafe == Material.WATER || unsafe == Material.LAVA);
        assertTrue(run(user).contains("未找到安全落点"));
        verify(execution, times(8)).supplyAtChunk(any(), any(), any());
        assertTrue(transfers.isEmpty());
        when(ground.isLiquid()).thenReturn(false);
        when(ground.getType()).thenReturn(Material.STONE);
        assertTrue(run(user).contains("已随机传送"));
    }

    @Test
    void pendingChunkDoesNotStartMoreQueriesOrResetTheEightAttemptBudget() throws Exception {
        var first = new CompletableFuture<Optional<FoliaLocationSnapshot>>();
        doReturn(first, CompletableFuture.completedFuture(Optional.empty()))
                .when(execution).supplyAtChunk(any(), any(), any());
        service.initialize(plugin);
        var waiting = service.randomTeleport(user, origin).toCompletableFuture();
        assertFalse(waiting.isDone());
        assertTrue(run(user).contains("正在"));
        verify(execution).supplyAtChunk(any(), any(), any());
        first.complete(Optional.empty());
        assertTrue(waiting.get(1, TimeUnit.SECONDS).contains("未找到安全落点"));
        verify(execution, times(8)).supplyAtChunk(any(), any(), any());
        assertTrue(transfers.isEmpty());
    }

    @Test
    void needsDryFullSupportAndTwoClearBlocks() throws Exception {
        service.initialize(plugin);
        Waterlogged slab = mock();
        when(ground.getType()).thenReturn(Material.STONE_SLAB);
        when(ground.getBlockData()).thenReturn(slab);
        when(slab.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        when(slab.isWaterlogged()).thenReturn(true);
        assertTrue(run(user).contains("未找到安全落点"));
        when(slab.isWaterlogged()).thenReturn(false);
        when(slab.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(false);
        assertTrue(run(user).contains("未找到安全落点"));
        when(slab.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        when(feet.isEmpty()).thenReturn(false);
        when(feet.getType()).thenReturn(Material.FIRE);
        assertTrue(run(user).contains("未找到安全落点"));
        when(feet.getType()).thenReturn(Material.SHORT_GRASS);
        when(head.isEmpty()).thenReturn(false);
        when(head.getType()).thenReturn(Material.OAK_LEAVES);
        assertTrue(run(user).contains("未找到安全落点"));
        assertTrue(transfers.isEmpty());
        when(head.isEmpty()).thenReturn(true);
        assertTrue(run(user).contains("已随机传送"));
    }

    @Test
    void refusesEndVoidHeightLimitAndBorderChanges() throws Exception {
        service.initialize(plugin);
        when(world.getEnvironment()).thenReturn(World.Environment.THE_END);
        when(world.getHighestBlockYAt(anyInt(), anyInt(), any())).thenReturn(-65);
        assertTrue(run(user).contains("未找到安全落点"));
        when(world.getHighestBlockYAt(anyInt(), anyInt(), any())).thenReturn(319);
        assertTrue(run(user).contains("未找到安全落点"));
        when(world.getHighestBlockYAt(anyInt(), anyInt(), any())).thenReturn(65);
        when(border.isInside(any())).thenReturn(false);
        assertTrue(run(user).contains("未找到安全落点"));
        assertTrue(transfers.isEmpty());
    }

    @Test
    void shrinkingBorderCanExcludeThePlayerEvenWhenTheBlockIsStillInside() throws Exception {
        // 方块 (0, 0) 仍在界内，但边界收缩后已容不下站在 (0.5, 0.5) 的玩家。
        when(border.getCenter()).thenReturn(new Location(world, 0.25, 0, 0.25));
        when(border.getSize()).thenReturn(1.5, 1.0);
        service.initialize(plugin);
        assertTrue(run(user).contains("未找到安全落点"));
        verify(world, never()).getHighestBlockYAt(anyInt(), anyInt(), any());
        assertTrue(transfers.isEmpty());
    }

    @Test
    void netherSearchStaysBelowTheLogicalRoof() throws Exception {
        when(world.getEnvironment()).thenReturn(World.Environment.NETHER);
        when(world.getMinHeight()).thenReturn(0);
        when(world.getLogicalHeight()).thenReturn(128);
        when(world.getBlockAt(anyInt(), eq(125), anyInt())).thenReturn(ground);
        when(world.getBlockAt(anyInt(), eq(126), anyInt())).thenReturn(feet);
        when(world.getBlockAt(anyInt(), eq(127), anyInt())).thenReturn(feet);
        service.initialize(plugin);
        assertTrue(run(user).contains("已随机传送"));
        assertEquals(126, transfers.getFirst().y());
        verify(world, never()).getHighestBlockYAt(anyInt(), anyInt(), any());
    }

    @ParameterizedTest
    @CsvSource({"rtp.side-length,0", "rtp.side-length,-1", "rtp.cooldown-seconds,-1"})
    void rejectsInvalidConfigurationWithoutPartiallyEnabling(String path, int invalid) throws Exception {
        config.set(path, invalid);
        assertThrows(IllegalArgumentException.class, () -> service.initialize(plugin));
        assertTrue(run(user).contains("不可用"));
        verifyNoInteractions(execution);
    }

    @Test
    void withdrawingOneLookupReleasesItsSlotAndDoesNotMoveThePlayer() throws Exception {
        var lookup = new CompletableFuture<Optional<FoliaLocationSnapshot>>();
        doReturn(lookup).when(execution).supplyAtChunk(any(), any(), any());
        service.initialize(plugin);
        var waiting = service.randomTeleport(user, origin).toCompletableFuture();
        assertTrue(waiting.cancel(false));
        assertTrue(lookup.isCancelled());
        assertFalse(lookup.complete(Optional.of(origin)));
        assertTrue(transfers.isEmpty());
        doReturn(CompletableFuture.completedFuture(Optional.of(origin)))
                .when(execution).supplyAtChunk(any(), any(), any());
        assertTrue(run(user).contains("已随机传送"));
    }

    @Test
    void closeCancelsThePendingLookupAndRestartDoesNotInheritState() throws Exception {
        var lookup = new CompletableFuture<Optional<FoliaLocationSnapshot>>();
        doReturn(lookup).when(execution).supplyAtChunk(any(), any(), any());
        service.initialize(plugin);
        var waiting = service.randomTeleport(user, origin).toCompletableFuture();
        service.close();
        service.close();
        assertTrue(waiting.isCompletedExceptionally());
        assertTrue(lookup.isCancelled());
        assertTrue(transfers.isEmpty());
        service.initialize(plugin);
        doReturn(CompletableFuture.completedFuture(Optional.of(origin)))
                .when(execution).supplyAtChunk(any(), any(), any());
        assertTrue(run(user).contains("已随机传送"));
    }
}
