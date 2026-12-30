package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.UUID;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.*;

/**
 * 从实际放置目录验证滑动窗口、取消、冷恢复和相邻区域竞争。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class WorkshopPlotsTest {
    private final UUID world = UUID.randomUUID();
    private final WorkshopPlots plots = new WorkshopPlots();

    private FoliaBlockPosition pos(int x, int y, int z) {
        return new FoliaBlockPosition(world, x, y, z);
    }

    private static WorkshopPlots.Claim planter() {
        return new WorkshopPlots.Claim(UUID.randomUUID(), UUID.randomUUID(), PlanterTier.BASIC.key());
    }

    @Test
    void sharedAcrossChunkBoundaryOwnersAndHeightsButNotWorlds() {
        var first = pos(15, -10, -1);
        var second = pos(16, 127, 0);
        var third = pos(16, 240, 0);
        var ticket = planter();
        assertEquals(ACCEPTED, plots.reserve(first, ticket));
        assertEquals(ACCEPTED, plots.reserve(second, planter()));
        assertEquals(LIMIT, plots.reserve(third, planter()));
        assertEquals(ACCEPTED, plots.reserve(new FoliaBlockPosition(UUID.randomUUID(), 16, 240, 0), planter()));
        plots.release(first, UUID.randomUUID());
        assertEquals(LIMIT, plots.reserve(third, planter()));
        plots.release(first, ticket.ticket());
        assertEquals(ACCEPTED, plots.reserve(third, planter()));
        assertEquals(RETRY, plots.reserve(second, new WorkshopPlots.Claim(UUID.randomUUID(),
                UUID.randomUUID(), new NamespacedKey("teaneko", "silo"))));
    }

    @Test
    void disconnectedNeighboursDoNotFormOneWindow() {
        assertEquals(ACCEPTED, plots.reserve(pos(-15, 70, 0), planter()));
        assertEquals(ACCEPTED, plots.reserve(pos(15, 70, 0), planter()));
        assertEquals(ACCEPTED, plots.reserve(pos(0, 0, 0), planter()));
        assertEquals(LIMIT, plots.reserve(pos(-14, 71, -15), planter()));
        assertEquals(ACCEPTED, plots.reserve(pos(-14, 71, -16), planter()));
    }

    @Test
    void coldRecoveryHoldsAdjacentSitesUntilAllOfflineClaimsAreVisible() {
        var old = new MachineRef(pos(-17, 120, 16), PlanterTier.AUTO.key(), UUID.randomUUID(), UUID.randomUUID());
        var area = WorkshopArea.at(old.position());
        assertEquals(area, WorkshopArea.parse(area.key()));
        plots.hold(area);
        assertEquals(RETRY, plots.reserve(pos(-16, 120, 15), planter()));
        assertEquals(ACCEPTED, plots.reserve(pos(-16, 120, 15), new WorkshopPlots.Claim(UUID.randomUUID(),
                UUID.randomUUID(), new NamespacedKey("teaneko", "collector"))));
        assertTrue(plots.restore(old));
        assertFalse(plots.restore(old));
        plots.reconciled(area);
        assertEquals(ACCEPTED, plots.reserve(pos(-16, 121, 15), planter()));
        assertEquals(LIMIT, plots.reserve(pos(-17, 121, 16), planter()));
    }

    @Test
    void permitRecoveryAndPhysicalScanCannotReleaseEachOthersProtection() {
        var area = WorkshopArea.at(pos(15, 64, 7));
        var adjacent = pos(16, 90, 7);
        plots.hold(area);
        plots.accounted(area, false);
        plots.reconciled(area);
        assertEquals(RETRY, plots.reserve(adjacent, planter()));
        plots.hold(area);
        plots.accounted(area, true);
        assertEquals(RETRY, plots.reserve(adjacent, planter()));
        plots.reconciled(area);
        assertEquals(ACCEPTED, plots.reserve(adjacent, planter()));
    }

    @Test
    void retiringLastClaimCannotLoseASimultaneousPlacementInTheSameChunk() throws Exception {
        var retiring = pos(1, 90, 2);
        var joining = pos(8, 94, 2);
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 0; n < 50; n++) {
                var previous = planter();
                var next = planter();
                assertEquals(ACCEPTED, plots.reserve(retiring, previous));
                var start = new CyclicBarrier(2);
                var removed = workers.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    plots.release(retiring, previous.ticket());
                    return plots.claim(retiring);
                });
                var placed = workers.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return plots.reserve(joining, next);
                });
                assertNull(removed.get(8, TimeUnit.SECONDS));
                assertEquals(ACCEPTED, placed.get(8, TimeUnit.SECONDS));
                assertEquals(next, plots.claim(joining));
                plots.release(joining, next.ticket());
            }
        }
    }

    @Test
    void adjacentRegionRacesNeverGrantAThirdSite() throws Exception {
        try (var workers = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 0; n < 50; n++) {
                var x = 64 * n;
                assertEquals(ACCEPTED, plots.reserve(pos(x, 80, 0), planter()));
                var barrier = new CyclicBarrier(2);
                var first = workers.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return plots.reserve(pos(x - 1, 5, 1), new WorkshopPlots.Claim(
                            UUID.randomUUID(), UUID.randomUUID(), PlanterTier.POWERED.key()));
                });
                var second = workers.submit(() -> {
                    barrier.await(5, TimeUnit.SECONDS);
                    return plots.reserve(pos(x, 20, 1), new WorkshopPlots.Claim(
                            UUID.randomUUID(), UUID.randomUUID(), PlanterTier.AUTO.key()));
                });
                var a = first.get(8, TimeUnit.SECONDS);
                var b = second.get(8, TimeUnit.SECONDS);
                assertTrue(a != ACCEPTED || b != ACCEPTED);
                if (a != ACCEPTED && b != ACCEPTED) {
                    assertEquals(ACCEPTED, plots.reserve(pos(x, 20, 1), planter()));
                }
                assertEquals(LIMIT, plots.reserve(pos(x - 1, 20, -1), planter()));
            }
        }
    }
}
