package org.zexnocs.teaneko.mc.feature.workshop;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.ACCEPTED;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.RETRY;

/**
 * 控制区块许可各次持久化的回执顺序，验证卸载、重入与未完成放置的边界。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopPermitsTest {
    private final UUID world = UUID.randomUUID();
    private final FoliaBlockPosition position = new FoliaBlockPosition(world, 15, 80, 4);
    private final WorkshopArea area = WorkshopArea.at(position);
    private final WorkshopPlots plots = new WorkshopPlots();
    private final WorkshopStore store = mock(WorkshopStore.class);
    private final ILogger logger = mock(ILogger.class);
    private final WorkshopPlots.Claim claim =
            new WorkshopPlots.Claim(UUID.randomUUID(), UUID.randomUUID(), WorkshopPlots.PLANTER);

    @Test
    void unloadWaitsForTheActualTicketAndWarmDoesNotBypassAQueuedClose() {
        var first = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(first).thenReturn(second);
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(release);
        try (var permits = new WorkshopPermits(store, plots, logger)) {
            permits.warm(area);
            permits.warm(area);
            assertEquals(RETRY, permits.reserve(position, claim));
            first.complete(null);
            assertEquals(ACCEPTED, permits.reserve(position, claim));
            permits.unload(area);
            permits.settled(area, UUID.randomUUID());
            verify(store, never()).grant(eq(area.key()), anyString(), isNull());
            assertFalse(permits.ready(area));
            permits.settled(area, claim.ticket());
            verify(store).grant(eq(area.key()), anyString(), isNull());
            permits.warm(area);
            verify(store).grant(eq(area.key()), isNull(), anyString());
            assertFalse(permits.ready(area));
            release.complete(null);
            assertFalse(permits.ready(area));
            second.complete(null);
            assertTrue(permits.ready(area));
            verify(store, times(2)).grant(eq(area.key()), isNull(), anyString());
        }
    }

    @Test
    void aReturnDuringOrAfterUnloadAlwaysRequiresANewGrant() {
        var opening = new CompletableFuture<Void>();
        var reopened = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(opening).thenReturn(reopened);
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(CompletableFuture.completedFuture(null));
        try (var permits = new WorkshopPermits(store, plots, logger)) {
            permits.warm(area);
            permits.unload(area);
            opening.complete(null);
            verify(store).grant(eq(area.key()), anyString(), isNull());
            assertEquals(RETRY, permits.reserve(position, claim));
            permits.warm(area);
            assertEquals(RETRY, permits.reserve(position, claim));
            reopened.complete(null);
            assertEquals(ACCEPTED, permits.reserve(position, claim));
            verify(store, times(2)).grant(eq(area.key()), isNull(), anyString());
        }
    }

    @Test
    void adjacentSiteRemainsColdUntilBothRestorationAndClosingWriteFinish() {
        var adjacent = new FoliaBlockPosition(world, 16, 64, 4);
        var key = WorkshopArea.at(adjacent);
        var release = new CompletableFuture<Void>();
        when(store.grant(eq(key.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(area.key(), "旧许可", null)).thenReturn(release);
        try (var permits = new WorkshopPermits(store, plots, logger)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.warm(key);
            permits.restoring(area, claim.ticket());
            permits.scanned(area);
            verify(store, never()).grant(area.key(), "旧许可", null);
            assertEquals(RETRY, permits.reserve(adjacent, claim));
            permits.settled(area, claim.ticket());
            assertEquals(RETRY, permits.reserve(adjacent, claim));
            release.complete(null);
            assertEquals(ACCEPTED, permits.reserve(adjacent, claim));
        }
    }

    @Test
    void failedCompareNeverReopensOrDropsTheRecoveryBoundary() {
        var failure = new IllegalStateException("标记已改变");
        when(store.grant(eq(area.key()), eq("旧许可"), anyString()))
                .thenReturn(CompletableFuture.failedFuture(failure));
        try (var permits = new WorkshopPermits(store, plots, logger)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.warm(area);
            verifyNoInteractions(store);
            permits.scanned(area);
            permits.warm(area);
            assertEquals(RETRY, permits.reserve(position, claim));
            assertEquals(RETRY, plots.reserve(new FoliaBlockPosition(world, 16, 80, 4), claim));
            verify(store).grant(eq(area.key()), eq("旧许可"), anyString());
            verify(logger).error(eq("猫猫工坊"), contains("区块放置许可未确认"), same(failure));
        }
    }
}
