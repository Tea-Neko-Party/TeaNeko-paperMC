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
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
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
        when(border.getSize()).thenReturn(5000.0);
        when(border.getMaxSize()).thenReturn(59_999_968.0);
        when(border.getCenter()).thenReturn(new Location(world, 0, 0, 0));
        when(border.isInside(any())).thenReturn(true);
        when(world.getEnvironment()).thenReturn(World.Environment.NORMAL);
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.getHighestBlockYAt(anyInt(), anyInt(), eq(HeightMap.MOTION_BLOCKING_NO_LEAVES))).thenReturn(65);
        Block head = mock();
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
        when(execution.<RtpArea>supplyAtRegion(eq(origin), any())).thenAnswer(call -> {
            Function<Location, RtpArea> action = call.getArgument(1);
            return CompletableFuture.completedFuture(action.apply(location(origin)));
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
            assertTrue(Math.hypot(target.x() - origin.x(), target.z() - origin.z()) <= 1000);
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

    @Test
    void customRadiusAndSmallWorldBorderRestrictEveryBlockCenter() throws Exception {
        config.set("rtp.radius", 4);
        config.set("rtp.cooldown-seconds", 0);
        when(border.getCenter()).thenReturn(new Location(world, -34, 0, 31));
        when(border.getSize()).thenReturn(6.0);
        service.initialize(plugin);
        for (int i = 0; i < 40; i++) {
            assertTrue(run(user).contains("已随机传送"));
        }
        for (var target : transfers) {
            assertTrue(Math.hypot(target.x() - origin.x(), target.z() - origin.z()) <= 4);
            assertTrue(Math.abs(target.x() + 34) < 3 && Math.abs(target.z() - 31) < 3);
            assertFalse(Math.floor(target.x()) == Math.floor(origin.x())
                    && Math.floor(target.z()) == Math.floor(origin.z()));
        }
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
    @EnumSource(value = Material.class, names = {"MAGMA_BLOCK", "CACTUS", "FROSTED_ICE", "POWDER_SNOW"})
    void rejectsDangerousGroundWithBoundedAttempts(Material unsafe) throws Exception {
        service.initialize(plugin);
        when(ground.getType()).thenReturn(unsafe);
        assertTrue(run(user).contains("未找到安全落点"));
        verify(execution, times(8)).supplyAtChunk(any(), any(), any());
        assertTrue(transfers.isEmpty());
        when(ground.getType()).thenReturn(Material.STONE);
        assertTrue(run(user).contains("已随机传送"));
    }

    @Test
    void refusesLiquidFireVoidObstructionsAndBorderChanges() throws Exception {
        service.initialize(plugin);
        when(ground.isLiquid()).thenReturn(true);
        assertTrue(run(user).contains("未找到安全落点"));
        when(ground.isLiquid()).thenReturn(false);
        when(feet.isEmpty()).thenReturn(false);
        when(feet.getType()).thenReturn(Material.FIRE);
        assertTrue(run(user).contains("未找到安全落点"));
        when(feet.isEmpty()).thenReturn(true);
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
    @CsvSource({"rtp.radius,0", "rtp.radius,-1", "rtp.cooldown-seconds,-1"})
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
