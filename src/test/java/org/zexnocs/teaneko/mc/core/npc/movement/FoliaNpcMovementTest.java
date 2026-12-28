package org.zexnocs.teaneko.mc.core.npc.movement;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldBorder;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockSupport;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.npc.movement.FoliaNpcMovement.Target;
import org.zexnocs.teaneko.mc.core.npc.movement.NpcTerrain.Cell;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.npc.movement.FoliaNpcMovement.Status.*;

/**
 * 在实体回调入口给定真实位移回读，区分已下达的速度、受阻和抵达。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
class FoliaNpcMovementTest {
    private final FoliaExecutionService execution = mock();
    private final FoliaNpcMovement movement = new FoliaNpcMovement(execution);
    private final World world = mock();
    private final Mannequin body = mock();
    private final Block ground = mock();
    private final Location feet = new Location(world, 8.5, 64, 8.5);
    private final Set<Cell> wall = new HashSet<>();
    private final Target owner = new Target(UUID.randomUUID(), 14.5, 64, 8.5);
    private Vector velocity = new Vector();
    private MockedStatic<Bukkit> regions;

    @BeforeEach
    void prepare() {
        regions = mockStatic(Bukkit.class);
        regions.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0)).thenReturn(true);
        regions.when(() -> Bukkit.isOwnedByCurrentRegion(world, 0, 0, 0, 0)).thenReturn(true);
        when(world.isChunkLoaded(0, 0)).thenReturn(true);
        when(world.getUID()).thenReturn(owner.worldId());
        when(world.getMaxHeight()).thenReturn(320);
        WorldBorder border = mock();
        when(world.getWorldBorder()).thenReturn(border);
        when(border.isInside(any())).thenReturn(true);
        BlockData top = mock();
        when(ground.isSolid()).thenReturn(true);
        when(ground.getType()).thenReturn(Material.STONE);
        when(ground.getBlockData()).thenReturn(top);
        when(top.isFaceSturdy(BlockFace.UP, BlockSupport.FULL)).thenReturn(true);
        Block air = mock();
        when(air.isEmpty()).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(call -> {
            int x = call.getArgument(0);
            int y = call.getArgument(1);
            int z = call.getArgument(2);
            if (x < 0 || x >= 16 || z < 0 || z >= 16) {
                fail("读取了未授权区块");
            }
            return y == 63 || y == 65 && wall.contains(new Cell(x, z)) ? ground : air;
        });
        when(body.getWidth()).thenReturn(0.6);
        when(body.getHeight()).thenReturn(1.8);
        when(body.getLocation()).thenReturn(feet);
        when(body.getBoundingBox()).thenAnswer(call -> BoundingBox.of(feet.clone().add(0, 0.9, 0), 0.3, 0.9, 0.3));
        doAnswer(call -> {
            velocity = call.getArgument(0);
            return null;
        }).when(body).setVelocity(any());
        when(execution.<List<Cell>>supplyAsync(any())).thenAnswer(call -> {
            Supplier<List<Cell>> search = call.getArgument(0);
            return CompletableFuture.completedFuture(search.get());
        });
    }

    @AfterEach
    void release() {
        movement.close();
        regions.close();
    }

    @Test
    void startsOutsideFourAndBrakesAtTwoOrWhenOwnerIsLost() {
        feet.setX(10.5);
        assertEquals(NEAR, movement.tick(body, owner).status());
        feet.setX(10.4);
        assertEquals(new FoliaNpcMovement.Step(FOLLOWING, false), movement.tick(body, owner));
        feet.add(velocity);
        assertTrue(movement.tick(body, owner).walking());
        feet.setX(12.5);
        assertEquals(NEAR, movement.tick(body, owner).status());
        assertTrue(velocity.isZero());
        feet.setX(8.5);
        movement.tick(body, owner);
        assertEquals(NO_OWNER, movement.tick(body, null).status());
        assertTrue(velocity.isZero());
        assertEquals(OTHER_WORLD, movement.tick(body, new Target(UUID.randomUUID(), 14, 64, 8)).status());
        assertEquals(TOO_FAR, movement.tick(body, new Target(owner.worldId(), 100, 64, 8)).status());
        assertEquals(UNSAFE, movement.tick(body, new Target(owner.worldId(), 14, 65, 8)).status());
        verifyNoInteractions(execution);
    }

    @Test
    void followsActualStepsAroundShortWallWithoutClippingCorners() {
        wall.addAll(List.of(new Cell(9, 7), new Cell(9, 8), new Cell(9, 9)));
        assertEquals(PLANNING, movement.tick(body, owner).status());
        for (int i = 0; i < 90; i++) {
            var step = movement.tick(body, owner);
            if (step.status() == NEAR) {
                assertTrue(Math.hypot(feet.getX() - owner.x(), feet.getZ() - owner.z()) <= 2);
                assertTrue(velocity.isZero());
                return;
            }
            feet.add(velocity);
            assertFalse(feet.getX() > 8.7 && feet.getX() < 10.3 && feet.getZ() > 6.7 && feet.getZ() < 10.3);
        }
        fail("未能绕过短墙并停在主人附近");
    }

    @Test
    void keepsUsefulDetourWhenOwnerMovesAcrossBlockBoundary() {
        wall.addAll(List.of(new Cell(9, 7), new Cell(9, 8), new Cell(9, 9)));
        for (int i = 0; i < 90; i++) {
            var target = new Target(owner.worldId(), (i / 3) % 2 == 0 ? 14.9 : 15.1, 64, 8.5);
            if (movement.tick(body, target).status() == NEAR) {
                verify(execution, times(1)).supplyAsync(any());
                return;
            }
            feet.add(velocity);
        }
        fail("主人在相邻格之间移动时不应一直在墙前重算");
    }

    @Test
    void dropsDetourWhenOwnerReturnsBehindBody() {
        wall.add(new Cell(9, 8));
        assertEquals(PLANNING, movement.tick(body, owner).status());
        movement.tick(body, owner);
        feet.add(velocity);
        var reversed = new Target(owner.worldId(), 2.5, 64, 8.5);
        assertEquals(FOLLOWING, movement.tick(body, reversed).status());
        assertTrue(velocity.getX() < 0);
        verify(execution, times(1)).supplyAsync(any());
    }

    @Test
    void rechecksChangedTerrainBeforeMovingAndWaitsForOpening() {
        wall.add(new Cell(9, 8));
        assertEquals(PLANNING, movement.tick(body, owner).status());
        wall.addAll(List.of(new Cell(8, 7), new Cell(8, 9), new Cell(7, 8)));
        for (int i = 0; i < 25; i++) {
            assertFalse(movement.tick(body, owner).walking());
            assertTrue(velocity.isZero());
        }
        verify(execution, times(2)).supplyAsync(any());
        wall.clear();
        for (int i = 0; i < 20 && velocity.isZero(); i++) {
            movement.tick(body, owner);
        }
        assertTrue(velocity.getX() > 0);
    }

    @Test
    void stopsWhenVelocityDoesNotProduceDisplacement() {
        for (int i = 0; i < 12; i++) {
            assertFalse(movement.tick(body, owner).walking());
        }
        assertEquals(STUCK, movement.tick(body, owner).status());
        assertTrue(velocity.isZero());
    }

    @Test
    void discardsPendingSearchWhenBodyMovesOrRetires() {
        var pending = new CompletableFuture<List<Cell>>();
        var retired = new CompletableFuture<List<Cell>>();
        doReturn(pending, retired).when(execution).supplyAsync(any());
        wall.add(new Cell(9, 8));
        assertEquals(PLANNING, movement.tick(body, owner).status());
        feet.setX(7.5);
        assertEquals(FOLLOWING, movement.tick(body, owner).status());
        assertTrue(pending.isCancelled());
        feet.setX(8.5);
        assertEquals(PLANNING, movement.tick(body, owner).status());
        assertTrue(velocity.isZero());
        movement.close();
        assertTrue(retired.isCancelled());
    }

    @Test
    void refusesUnknownFloorAndChecksAnchorOccupantsExceptSelf() {
        feet.setX(15.8);
        assertFalse(FoliaNpcMovement.safeAnchor(feet, null));
        verify(world, never()).isChunkLoaded(1, 0);
        regions.when(() -> Bukkit.isOwnedByCurrentRegion(world, 1, 0)).thenReturn(true);
        assertFalse(FoliaNpcMovement.safeAnchor(feet, null));
        feet.setX(13.8);
        assertFalse(FoliaNpcMovement.safeAnchor(feet, null));
        verify(world, never()).getNearbyEntities(any(BoundingBox.class), any());
        feet.setX(8.5);
        var occupants = new HashSet<Entity>();
        occupants.add(body);
        when(world.getNearbyEntities(any(BoundingBox.class), any())).thenAnswer(call -> {
            Predicate<Entity> accepted = call.getArgument(1);
            return occupants.stream().filter(accepted).toList();
        });
        assertTrue(FoliaNpcMovement.safeAnchor(feet, body));
        assertFalse(FoliaNpcMovement.safeAnchor(feet, null));
        occupants.add(mock(Player.class));
        assertFalse(FoliaNpcMovement.safeAnchor(feet, body));
        occupants.clear();
        when(ground.getType()).thenReturn(Material.FARMLAND);
        assertFalse(FoliaNpcMovement.safeAnchor(feet, null));
    }
}
