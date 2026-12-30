package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Material;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence.Column;
import org.zexnocs.teaneko.mc.core.placement.bridge.FoliaRefillGuard;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropParent;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropPedigree;

import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalMatchers.aryEq;
import static org.mockito.Mockito.*;

/**
 * 使用同块真实持久字段验证联合回读、错版隔离和局部写入失败时的原地回退。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.14.0
 * @version MC-1.14.0
 */
class PollenProofTest extends PollenFixture {
    private CropFieldState after;

    @BeforeEach
    void prepareChild() {
        doNothing().when(field).rackChanged(any(), any());
        var twin = breeding.species(NekoCrops.CAT_TAIL).initial();
        var near = CropParent.borrow(1, 0, breeding.starter(Material.WHEAT_SEEDS).orElseThrow(),
                1, UUID.randomUUID(), UUID.randomUUID());
        var far = CropParent.borrow(-2, 0, breeding.starter(Material.DANDELION).orElseThrow(),
                1, UUID.randomUUID(), UUID.randomUUID());
        var birth = new CropPedigree(near, far, 4.5, 3.5, 3, twin);
        after = before.planted(CropPlant.start(breeding.species(NekoCrops.CAT_TAIL), twin, 10, birth));
    }

    @Test
    void stoppingWaitsForBothImagesAndTheirPublication() throws Exception {
        when(persistence.checkpointPair(any(Column.class), any(Column.class))).thenReturn(saved);
        var result = proof.commit(target, rack, before, after, source, sourceId, original, spent).toCompletableFuture();
        var shutdown = drain.get().toCompletableFuture();
        assertFalse(proof.ready());
        assertFalse(shutdown.isDone());
        saved.complete(true);
        assertTrue(result.get(2, TimeUnit.SECONDS));
        shutdown.get(2, TimeUnit.SECONDS);
        verify(field).rackChanged(target, targetId);
        verify(field).rackChanged(source, sourceId);
    }

    @Test
    void reloadVerifiesBothAfterImagesWithoutSpendingAgain() throws Exception {
        var resumed = new CompletableFuture<Boolean>();
        when(persistence.checkpointPair(any(Column.class), any(Column.class))).thenReturn(saved).thenReturn(resumed);
        var result = proof.commit(target, rack, before, after, source, sourceId, original, spent).toCompletableFuture();
        assertTrue(CropField.pollenPending(source));
        assertTrue(CropField.pollenPending(target));
        var data = region.chunk.getPersistentDataContainer();
        when(data.isEmpty()).thenReturn(false);
        assertTrue(FoliaRefillGuard.protectedAt(data, 5, 66, 5));
        assertTrue(FoliaRefillGuard.protectedAt(data, 6, 66, 5));
        saved.complete(false);
        var failure = assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
        assertInstanceOf(CancellationException.class, failure.getCause());
        proof.recover(source, sourceId);
        proof.recover(target, targetId);
        verify(field, never()).rackChanged(any(), any());
        resumed.complete(true);
        verify(persistence, times(2)).checkpointPair(any(Column.class), any(Column.class));
        assertFalse(CropField.pollenPending(target));
        assertFalse(CropField.pollenPending(source));
        assertEquals(after, field.read(target, targetId));
        assertEquals(spent, field.read(source, sourceId));
        verify(field).rackChanged(target, targetId);
        verify(field).rackChanged(source, sourceId);
    }

    @Test
    void delayedProofCannotClearAChangedSource() {
        when(persistence.checkpointPair(any(Column.class), any(Column.class))).thenReturn(saved);
        var result = proof.commit(target, rack, before, after, source, sourceId, original, spent).toCompletableFuture();
        field.state.write(source, sourceId, CropData.field(original));
        saved.complete(true);
        assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
        assertTrue(CropField.pollenPending(source));
        assertTrue(CropField.pollenPending(target));
        verify(field, never()).rackChanged(any(), any());
    }

    @Test
    void rejectedSecondWriteRestoresBothFieldsBeforeLeavingTheRegion() {
        var data = region.chunk.getPersistentDataContainer();
        var key = field.state.field(sourceId).keyAt(region.chunk, FoliaBlockPosition.capture(source));
        doThrow(new IllegalStateException("本次扣风写入失败")).when(data)
                .set(eq(key), eq(PersistentDataType.BYTE_ARRAY), aryEq(CropData.field(spent)));
        var result = proof.commit(target, rack, before, after, source, sourceId, original, spent).toCompletableFuture();
        assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
        assertEquals(before, field.read(target, targetId));
        assertEquals(original, field.read(source, sourceId));
        assertFalse(CropField.pollenPending(target));
        assertFalse(CropField.pollenPending(source));
        verifyNoInteractions(persistence);
    }
}
