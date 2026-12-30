package org.zexnocs.teaneko.mc.feature.workshop;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.core.database.base.exception.DatabaseDeadlockException;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.ACCEPTED;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.PAUSED;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopPlots.Admission.RETRY;

/**
 * 控制区块许可各次持久化的回执顺序，验证卸载、重入与未完成放置的边界。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
final class WorkshopPermitsTest {
    private final UUID world = UUID.randomUUID();
    private final FoliaBlockPosition position = new FoliaBlockPosition(world, 15, 80, 4);
    private final WorkshopArea area = WorkshopArea.at(position);
    private final WorkshopPlots plots = new WorkshopPlots();
    private final List<WorkshopArea> recovered = new ArrayList<>();
    private final WorkshopStore store = mock(WorkshopStore.class);
    private final ILogger logger = mock(ILogger.class);
    private final WorkshopPlots.Claim claim =
            new WorkshopPlots.Claim(UUID.randomUUID(), UUID.randomUUID(), PlanterTier.POWERED.key());

    private final WorkshopWriters writers = new WorkshopWriters();
    private final WorkshopWriters.Lease caller = Objects.requireNonNull(writers.enter("区块事件", world));

    @BeforeEach
    void start() {
        when(store.writers()).thenReturn(writers);
    }

    @AfterEach
    void stop() {
        caller.close();
        writers.close();
    }

    @Test
    void unloadWaitsForTheActualTicketAndWarmDoesNotBypassAQueuedClose() {
        var first = new CompletableFuture<Void>();
        var release = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(first).thenReturn(second);
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(release);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.demand(area, true);
            permits.demand(area, true);
            assertEquals(RETRY, permits.reserve(position, claim, caller));
            first.complete(null);
            assertEquals(ACCEPTED, permits.reserve(position, claim, caller));
            permits.demand(area, false);
            permits.settled(area, UUID.randomUUID(), caller);
            verify(store, never()).grant(eq(area.key()), anyString(), isNull());
            assertFalse(permits.ready(area));
            permits.settled(area, claim.ticket(), caller);
            verify(store).grant(eq(area.key()), anyString(), isNull());
            permits.demand(area, true);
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
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.demand(area, true);
            permits.demand(area, false);
            opening.complete(null);
            verify(store).grant(eq(area.key()), anyString(), isNull());
            assertEquals(RETRY, permits.reserve(position, claim, caller));
            permits.demand(area, true);
            assertEquals(RETRY, permits.reserve(position, claim, caller));
            reopened.complete(null);
            assertEquals(ACCEPTED, permits.reserve(position, claim, caller));
            verify(store, times(2)).grant(eq(area.key()), isNull(), anyString());
        }
    }

    @Test
    void adjacentSiteRemainsColdUntilBothRestorationAndMarkerReplacementFinish() {
        var adjacent = new FoliaBlockPosition(world, 16, 64, 4);
        var key = WorkshopArea.at(adjacent);
        var release = new CompletableFuture<Void>();
        when(store.grant(eq(key.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), eq("旧许可"), anyString())).thenReturn(release);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.demand(key, true);
            permits.restoring(area, claim.ticket());
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
            verify(store, never()).grant(eq(area.key()), eq("旧许可"), anyString());
            assertEquals(RETRY, permits.reserve(adjacent, claim, caller));
            permits.settled(area, claim.ticket(), caller);
            assertEquals(RETRY, permits.reserve(adjacent, claim, caller));
            assertTrue(recovered.isEmpty());
            release.complete(null);
            assertEquals(List.of(area), recovered);
            assertEquals(ACCEPTED, permits.reserve(adjacent, claim, caller));
        }
    }

    @Test
    void deadlockedOpeningIsRetriedOnlyOnDemandAndOnlyOneGrantCanWin() {
        var first = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(first).thenReturn(second);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.demand(area, true);
            first.completeExceptionally(new CompletionException(
                    new DatabaseDeadlockException(new IllegalStateException("首次写入回滚"))));
            verify(store).grant(eq(area.key()), isNull(), anyString());
            assertEquals(RETRY, permits.reserve(position, claim, caller));
            assertNull(plots.claim(position));
            permits.demand(area, true);
            permits.demand(area, true);
            assertEquals(RETRY, permits.reserve(position, claim, caller));
            second.complete(null);
            assertEquals(ACCEPTED, permits.reserve(position, claim, caller));
            assertEquals(claim, plots.claim(position));
            verify(store, times(2)).grant(eq(area.key()), isNull(), anyString());
        }
    }

    @Test
    void deadlockedRecoveryKeepsNeighborsBlockedUntilFreshComparisonCompletes() {
        var adjacent = new FoliaBlockPosition(world, 16, 64, 4);
        var key = WorkshopArea.at(adjacent);
        var release = new CompletableFuture<Void>();
        when(store.grant(eq(key.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), eq("旧许可"), anyString())).thenReturn(CompletableFuture.failedFuture(
                new DatabaseDeadlockException(new IllegalStateException("许可换代回滚")))).thenReturn(release);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.demand(key, true);
            assertEquals(RETRY, permits.reserve(adjacent, claim, caller));
            verify(store, never()).grant(eq(area.key()), eq("旧许可"), anyString());
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
            verify(store).grant(eq(area.key()), eq("旧许可"), anyString());
            assertEquals(RETRY, permits.reserve(adjacent, claim, caller));
            assertEquals(RETRY, permits.reserve(adjacent, claim, caller));
            verify(store, times(2)).grant(eq(area.key()), eq("旧许可"), anyString());
            release.complete(null);
            assertEquals(ACCEPTED, permits.reserve(adjacent, claim, caller));
        }
    }

    @Test
    void onlyANewCompleteScanCanReleaseAnUncountedPlanterAndItsNeighbors() {
        var adjacent = new FoliaBlockPosition(world, 16, 64, 4);
        var key = WorkshopArea.at(adjacent);
        var release = new CompletableFuture<Void>();
        when(store.grant(eq(key.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), eq("旧许可"), anyString())).thenReturn(release);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), false, caller);
            permits.demand(area, true);
            permits.demand(key, true);
            assertEquals(PAUSED, permits.reserve(position, claim, caller));
            permits.demand(area, false);
            assertEquals(PAUSED, permits.reserve(adjacent, claim, caller));
            verify(store, never()).grant(eq(area.key()), any(), any());
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
            assertEquals(RETRY, permits.reserve(adjacent, claim, caller));
            release.complete(null);
            assertEquals(ACCEPTED, permits.reserve(adjacent, claim, caller));
            verify(store).grant(eq(area.key()), eq("旧许可"), anyString());
        }
    }

    @Test
    void lateRegistrationKeepsTheOldGrantHeldEvenWhenTheDatabaseAlreadyReplied() {
        var writing = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), eq("旧许可"), anyString())).thenReturn(writing);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.demand(area, true);
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
            permits.restoring(area, claim.ticket());
            writing.complete(null);
            assertFalse(permits.ready(area));
            permits.settled(area, claim.ticket(), caller);
            assertTrue(permits.ready(area));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void aNewlyUncountedSiteKeepsItsMarkerAndANewScanCanRecover(boolean warmed) {
        var writing = new CompletableFuture<Void>();
        var adjacent = new FoliaBlockPosition(world, 16, 64, 4);
        var key = WorkshopArea.at(adjacent);
        when(store.grant(eq(key.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), any(), any()))
                .thenReturn(writing).thenReturn(CompletableFuture.completedFuture(null));
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.demand(key, true);
            if (warmed) {
                permits.demand(area, true);
            }
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
            var older = Objects.requireNonNull(permits.beginScan(area));
            var latest = Objects.requireNonNull(permits.beginScan(area));
            permits.scanned(area, older, true, caller);
            writing.complete(null);
            assertEquals(RETRY, permits.reserve(adjacent, claim, caller));
            permits.scanned(area, latest, false, caller);
            assertEquals(PAUSED, permits.reserve(adjacent, claim, caller));
            verify(store, never()).grant(eq(area.key()), anyString(), isNull());
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
            assertEquals(ACCEPTED, permits.reserve(adjacent, claim, caller));
            assertEquals(warmed, permits.ready(area));
            verify(store, times(warmed ? 0 : 1)).grant(eq(area.key()), anyString(), isNull());
        }
    }

    @Test
    void closingTheServiceDoesNotPublishALateGrantOrReleaseTheRecoveryHold() {
        var writing = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), eq("旧许可"), anyString())).thenReturn(writing);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.demand(area, true);
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
        }
        writing.complete(null);
        assertEquals(RETRY, plots.reserve(position, claim));
        verify(store).grant(eq(area.key()), eq("旧许可"), anyString());
        verify(store).writers();
        verifyNoMoreInteractions(store);
    }

    @Test
    void drainWaitsForTheClosingGrantEvenWhenOpeningCompletesAfterStop() throws Exception {
        var opening = new CompletableFuture<Void>();
        var closing = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(opening);
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(closing);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.demand(area, true);
            permits.demand(area, false);
            caller.close();
            var drain = writers.drain().toCompletableFuture();
            assertFalse(drain.isDone());
            opening.complete(null);
            verify(store).grant(eq(area.key()), anyString(), isNull());
            permits.demand(area, true);
            assertFalse(drain.isDone());
            closing.complete(null);
            drain.get(1, TimeUnit.SECONDS);
            verify(store).grant(eq(area.key()), isNull(), anyString());
            assertFalse(permits.ready(area));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void onlyAConfirmedRollbackIsSafeForShutdown(boolean rollback) throws Exception {
        var writing = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(writing);
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.demand(area, true);
            caller.close();
            var drain = writers.drain().toCompletableFuture();
            assertFalse(drain.isDone());
            var cause = new IllegalStateException("模拟许可写入失败");
            writing.completeExceptionally(rollback ? new DatabaseDeadlockException(cause) : cause);
            if (rollback) {
                drain.get(1, TimeUnit.SECONDS);
            } else {
                assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
            }
            assertFalse(permits.ready(area));
        }
    }

    @Test
    void failedCompareNeverReopensOrDropsTheRecoveryBoundary() {
        var failure = new IllegalStateException("标记已改变");
        when(store.grant(eq(area.key()), eq("旧许可"), anyString()))
                .thenReturn(CompletableFuture.failedFuture(failure));
        try (var permits = new WorkshopPermits(store, plots, logger, recovered::add)) {
            permits.restore(Map.of(area.key(), "旧许可"));
            permits.demand(area, true);
            verify(store, never()).grant(any(), any(), any());
            var adjacent = new FoliaBlockPosition(world, 16, 80, 4);
            var key = WorkshopArea.at(adjacent);
            when(store.grant(eq(key.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
            permits.demand(key, true);
            permits.scanned(area, Objects.requireNonNull(permits.beginScan(area)), true, caller);
            permits.demand(area, true);
            assertEquals(PAUSED, permits.reserve(position, claim, caller));
            assertEquals(RETRY, plots.reserve(adjacent, claim));
            assertEquals(PAUSED, permits.reserve(adjacent, claim, caller));
            verify(store).grant(eq(area.key()), eq("旧许可"), anyString());
            verify(logger).error(eq("猫猫工坊"), contains("区块放置许可未确认"), same(failure));
        }
    }
}
