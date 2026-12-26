package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.WorkshopProductionTest.Batch;
import org.zexnocs.teaneko.mc.feature.workshop.WorkshopProductionTest.Rule;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction.InvalidStateException;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 把同一方块事件的准入、平台终态、数据库回执和 Region 回调分别推进，验证排空等待真实写者。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
final class WorkshopSitesTest {
    private final WorkshopWriters writers = new WorkshopWriters();
    private final WorkshopStore store = mock();
    private final WorkshopEvents events = mock();
    private final WorkshopTransactions transactions = mock();
    private final FoliaBlockPersistence persistence = mock();
    private final FoliaBlockService blocks = mock();
    private final FoliaExecutionService execution = mock();
    private final WorkshopPresence presence = new WorkshopPresence(execution, blocks, store);
    private final Player actor = mock();
    private final UUID ticket = UUID.randomUUID();
    private final FoliaBlockInstance instance = new FoliaBlockInstance(
            new NamespacedKey("teaneko", "test_machine"), UUID.randomUUID(), Material.GLASS);
    private final FoliaBlockField<String> anchors = new FoliaBlockField<>(
            new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
    private final CompletableFuture<Transfer> receipt = new CompletableFuture<>();
    private final CompletableFuture<Void> scheduled = new CompletableFuture<>();
    private final FoliaChunkDataFixture fixture = new FoliaChunkDataFixture(0, 0);
    private final Block block = fixture.block(3, 64, 7, Material.GLASS);
    private final MachineRef ref = new MachineRef(FoliaBlockPosition.capture(block), instance.type(),
            instance.instanceId(), UUID.randomUUID());
    private final MachineRecord row = new MachineRecord(ref, 1, Map.of(), "空机");
    private final Rule rule = spy(new Rule(instance.type(), "batch"));
    private final Batch stock = new Batch(Long.MAX_VALUE, new StackSample(1, "AQ==", 64), 4);
    private WorkshopProduction production;
    private WorkshopSites sites;
    private Consumer<Block> visit;

    @BeforeEach
    void start(@TempDir Path directory) {
        when(actor.isOnline()).thenReturn(true);
        when(actor.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(actor.getUniqueId()).thenReturn(ref.ownerId());
        var eye = new Location(block.getWorld(), 3.5, 65, 7.5);
        when(actor.getEyeLocation()).thenReturn(eye);
        when(store.writers()).thenReturn(writers);
        when(store.<Transfer>serial(eq(ref.ownerId()), any())).thenAnswer(call -> {
            Supplier<CompletionStage<Transfer>> work = call.getArgument(1);
            return work.get();
        });
        var format = new IWorkshopRecords() {
            @Override
            public Set<NamespacedKey> machines() {
                return Set.of(instance.type());
            }

            @Override
            public Map<String, Field<?>> fields(NamespacedKey type) {
                return Map.of("batch", Field.inventory(Batch.class, null, batch -> batch.productCount() == 0));
            }
        };
        when(store.codec()).thenReturn(new WorkshopCodec(List.of(format)));
        production = new WorkshopProduction(store, List.of(rule));
        when(store.finish(any(), any())).thenReturn(receipt);
        when(execution.runAtBlock(eq(ref.position()), any())).thenAnswer(call -> {
            visit = call.getArgument(1);
            return scheduled;
        });
        when(persistence.checkpoint(any(), any(), any(), anyString())).thenReturn(CompletableFuture.completedFuture(true));
        sites = new WorkshopSites(store, events, transactions, production, presence, blocks, persistence,
                execution, mock(), directory.toString());
    }

    @AfterEach
    void stop() {
        try {
            sites.close();
            presence.close();
            writers.close();
        } finally {
            fixture.close();
        }
    }

    /** 把已有机器恢复到离线目录。模拟断电后还没完成拆除时，区块里只剩拆除标记。 */
    private void restore(boolean registered) {
        if (registered) {
            when(store.current(ref)).thenReturn(row);
        }
        sites.restore(new WorkshopStore.Recovery(registered ? List.of(ref) : List.of(), Map.of()));
        assertTrue(presence.scanned());
        presence.activate();
    }

    /** 恢复已有成品的生产机，停在正式区块回读完成、首次 Region 复访尚未执行的时刻。 */
    private MachineRecord restoreProduction() {
        restore(true);
        var batch = store.codec().encode(ref, 3, Map.of("batch", stock));
        when(store.current(ref)).thenReturn(batch);
        var isolated = new AtomicBoolean();
        doAnswer(call -> {
            isolated.set(true);
            return null;
        }).when(store).isolate(List.of(ref));
        when(store.uncertain(ref)).thenAnswer(call -> isolated.get());
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
        sites.scan(fixture.chunk);
        assertNotNull(visit);
        verify(rule, never()).validateLoad(any());
        return batch;
    }

    @ParameterizedTest
    @ValueSource(strings = {"首次复访", "补扫抢先", "卸载重载"})
    void invalidStockNeverOpensAndDoesNotStopAnotherMachine(String path) throws Exception {
        var original = restoreProduction();
        if ("卸载重载".equals(path)) {
            visit.accept(block);
            assertTrue(presence.authorized(actor, ref));
            sites.unloaded(ref.position(), instance);
            clearInvocations(rule, events);
        }
        doThrow(new InvalidStateException("样品与登记的产物不符。")).when(rule).validateLoad(stock);
        if (!"首次复访".equals(path)) {
            sites.loaded(block, instance);
        }
        if (!"卸载重载".equals(path)) {
            visit.accept(block);
        }
        sites.initialRegistrations().toCompletableFuture().get(1, TimeUnit.SECONDS);
        sites.scan(fixture.chunk);
        sites.loaded(block, instance);
        verify(rule).validateLoad(stock);
        verify(store).isolate(List.of(ref));
        verify(events, never()).changed(ref, Change.LOADED);
        verify(persistence).checkpoint(eq(ref.position()), eq(instance), any(), anyString());
        assertEquals(new WorkshopAnchor(ref, ticket, 0).encode(),
                anchors.read(fixture.chunk, ref.position()).orElseThrow());
        assertEquals(ref, presence.at(ref.position()));
        assertSame(original, store.current(ref));
        var access = new WorkshopAccess(presence, store, transactions, production, sites, execution, mock());
        assertTrue(access.pending(ref));
        assertFalse(access.online(ref));
        assertFalse(access.authorized(actor, ref));
        assertNull(access.offer(ref));
        access.advance(ref);
        verify(transactions, never()).advance(any(), anyLong());
        var identity = new WorkshopJournal.Identity(ref.ownerId(), null, ref.instanceId(), false,
                WorkshopRequest.of(UUID.randomUUID(), "test"));
        var edit = new WorkshopEdit(identity, original, null, presence, store, execution, mock(), production);
        assertFalse(edit.take(new Transfer.Offer(ref, original.revision(), stock.product(), stock.productCount()), 1));
        verify(rule, never()).takeProduct(any(), anyInt(), anyLong());
        verify(store, never()).finish(any(), any());

        // 同主新机器仍能取得放置许可、写入空机并发布在线代次。
        var other = fixture.block(4, 64, 7, Material.GLASS);
        var next = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        var member = new MachineRef(FoliaBlockPosition.capture(other), next.type(), next.instanceId(), ref.ownerId());
        var operation = UUID.randomUUID();
        when(blocks.find(other)).thenReturn(Optional.of(next));
        when(execution.runAtBlock(eq(member.position()), any())).thenAnswer(call -> {
            Consumer<Block> action = call.getArgument(1);
            action.accept(other);
            return CompletableFuture.completedFuture(null);
        });
        assertTrue(sites.reserve(other, actor, next.type(), operation));
        sites.placed(other, next);
        var committed = new Transfer(operation, 1, Transfer.Status.COMMITTED);
        verify(store).finish(any(), eq(committed));
        var empty = store.codec().initial(member);
        when(store.current(member)).thenReturn(empty);
        receipt.complete(committed);
        assertTrue(access.online(member));
        verify(events).changed(member, Change.LOADED);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void replacementDuringValidationDiscardsBothSuccessfulAndFailedOldResults(boolean oldInvalid) throws Exception {
        var current = new AtomicReference<>(restoreProduction());
        var updated = new Batch(Long.MAX_VALUE, stock.product(), 3);
        var replacement = store.codec().encode(ref, 4, Map.of("batch", updated));
        when(store.current(ref)).thenAnswer(call -> current.get());
        doAnswer(call -> {
            assertFalse(Thread.holdsLock(presence));
            assertFalse(Thread.holdsLock(store));
            assertEquals(-1, presence.epoch(ref));
            current.set(replacement);
            if (oldInvalid) {
                throw new InvalidStateException("旧修订样品失效。");
            }
            return null;
        }).when(rule).validateLoad(stock);
        if (!oldInvalid) {
            doThrow(new InvalidStateException("新修订样品失效。")).when(rule).validateLoad(updated);
        }
        sites.loaded(block, instance);
        visit.accept(block);
        sites.scan(fixture.chunk);
        sites.initialRegistrations().toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(rule).validateLoad(stock);
        verify(rule).validateLoad(updated);
        assertSame(replacement, store.current(ref));
        assertEquals(oldInvalid, presence.authorized(actor, ref));
        assertEquals(!oldInvalid, store.uncertain(ref));
        verify(events, times(oldInvalid ? 1 : 0)).changed(ref, Change.LOADED);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void unknownValidationFailureAndUncertainWritesStillFailRegistration(boolean infrastructure) {
        restoreProduction();
        if (infrastructure) {
            doThrow(new IllegalStateException("物品还原服务不可用。")).when(rule).validateLoad(stock);
        } else {
            when(store.uncertain(ref)).thenReturn(true);
        }
        visit.accept(block);
        assertThrows(ExecutionException.class,
                () -> sites.initialRegistrations().toCompletableFuture().get(1, TimeUnit.SECONDS));
        assertThrows(ExecutionException.class, () -> writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS));
        verify(events, never()).changed(ref, Change.LOADED);
    }

    @Test
    void sealUpdateIsCountedUntilTheRegionCallbackActuallyReturns() throws Exception {
        assertFalse(sites.editSeal(ref.position(), () -> fail("尚未恢复不能改签。")));
        restore(false);
        assertTrue(sites.editSeal(ref.position(), () -> {
            assertFalse(writers.drain().toCompletableFuture().isDone());
            assertFalse(sites.editSeal(ref.position(), () -> fail("排空后不能再改签。")));
        }));
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(sites.editSeal(ref.position(), () -> fail("迟到的写入不能越过停服。")));
    }

    @Test
    void sealWriteErrorCannotProduceAHealthyDrain() {
        restore(false);
        assertThrows(IllegalStateException.class, () -> sites.editSeal(ref.position(), () -> {
            throw new IllegalStateException("模拟封签更新失败。");
        }));
        assertThrows(ExecutionException.class, () -> writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS));
    }

    /** 未注册过的新机型无需声明保存逻辑，重复加载不能抢在正式文件之前登记或开放库存。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void publishedIdentityPrecedesBusinessStateAndIsReusedAcrossChunkReloads(boolean historical) throws Exception {
        restore(historical);
        var confirmed = new CompletableFuture<Boolean>();
        var anchor = new WorkshopAnchor(ref, ticket, 0);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        when(persistence.checkpoint(eq(ref.position()), eq(instance), any(), eq(anchor.encode())))
                .thenReturn(confirmed);
        if (historical) {
            anchors.write(fixture.chunk, ref.position(), anchor.encode());
        } else {
            assertTrue(sites.reserve(block, actor, instance.type(), ticket));
            sites.placed(block, instance);
        }
        sites.scan(fixture.chunk);
        sites.loaded(block, instance);
        assertTrue(presence.pending(ref));
        assertFalse(presence.authorized(actor, ref));
        assertEquals(-1, presence.epoch(ref));
        verify(store, never()).serial(any(), any());
        verify(events, never()).changed(ref, Change.LOADED);
        confirmed.complete(true);
        if (historical) {
            verify(store, never()).serial(any(), any());
        } else {
            verify(store).finish(any(), eq(new Transfer(ticket, 1, Transfer.Status.COMMITTED)));
            when(store.current(ref)).thenReturn(row);
            receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        }
        visit.accept(block);
        assertTrue(presence.authorized(actor, ref));
        sites.unloaded(ref.position(), instance);
        assertFalse(presence.authorized(actor, ref));
        sites.loaded(block, instance);
        assertTrue(presence.authorized(actor, ref));
        verify(persistence).checkpoint(eq(ref.position()), eq(instance), any(), eq(anchor.encode()));
        verify(events, times(2)).changed(ref, Change.LOADED);
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void failedCheckpointBlocksTheDatabaseAndCannotProduceAHealthyStop() {
        restore(false);
        var pending = new CompletableFuture<Boolean>();
        when(persistence.checkpoint(any(), any(), any(), anyString())).thenReturn(pending);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        pending.completeExceptionally(new IllegalStateException("模拟区块回读失败。"));
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        verify(store, never()).serial(any(), any());
        verify(store).isolate(List.of(ref));
        assertEquals(-1, presence.epoch(ref));
        assertEquals(new WorkshopAnchor(ref, ticket, 0).encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
    }

    @Test
    void unloadBeforeCaptureResumesTheOriginalSiteAndOperation() throws Exception {
        restore(false);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        when(persistence.checkpoint(any(), any(), any(), anyString()))
                .thenReturn(CompletableFuture.completedFuture(false))
                .thenReturn(CompletableFuture.completedFuture(true));
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        verify(store, never()).serial(any(), any());
        assertEquals(-1, presence.epoch(ref));
        sites.loaded(block, instance);
        var result = new Transfer(ticket, 1, Transfer.Status.COMMITTED);
        verify(store).finish(any(), eq(result));
        when(store.current(ref)).thenReturn(row);
        receipt.complete(result);
        visit.accept(block);
        assertTrue(presence.authorized(actor, ref));
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @Test
    void retirementCannotWriteUntilTheOriginalIdentityIsAbsentFromDisk() throws Exception {
        restore(true);
        var confirmed = new CompletableFuture<Boolean>();
        when(persistence.checkpoint(eq(ref.position()), isNull(), any(), anyString())).thenReturn(confirmed);
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
        assertTrue(presence.load(ref));
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        sites.removed(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
        sites.scan(fixture.chunk);
        var marker = WorkshopAnchor.decode(ref.position(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verify(persistence).checkpoint(eq(ref.position()), isNull(), any(), eq(marker.encode()));
        verify(store, never()).serial(any(), any());
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        confirmed.complete(true);
        var committed = new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED);
        verify(transactions).settle(any(), eq(committed));
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        receipt.complete(committed);
        visit.accept(block);
        drain.get(1, TimeUnit.SECONDS);
        assertNull(presence.at(ref.position()));
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"放置", "加载补录", "扫描补录"})
    void registrationWaitsForActualPublicationEvenIfSchedulerCancelsDuringIt(String entry) throws Exception {
        restore(false);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        var anchor = new WorkshopAnchor(ref, ticket, 0);
        CompletableFuture<Void> drain;
        if ("放置".equals(entry)) {
            assertTrue(sites.reserve(block, actor, instance.type(), ticket));
            drain = writers.drain().toCompletableFuture();
            assertFalse(drain.isDone());
            sites.placed(block, instance);
        } else {
            anchors.write(fixture.chunk, ref.position(), anchor.encode());
            if ("加载补录".equals(entry)) {
                sites.loaded(block, instance);
            } else {
                sites.scan(fixture.chunk);
            }
            drain = writers.drain().toCompletableFuture();
        }
        assertEquals(anchor.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        assertFalse(drain.isDone());
        assertFalse(sites.reserve(block, actor, instance.type(), UUID.randomUUID()));
        when(store.current(ref)).thenReturn(row);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        assertFalse(drain.isDone());
        doAnswer(call -> {
            scheduled.cancel(false);
            assertFalse(drain.isDone());
            return null;
        }).when(events).changed(ref, Change.LOADED);
        visit.accept(block);
        drain.get(1, TimeUnit.SECONDS);
        assertTrue(presence.epoch(ref) >= 0);
        verify(events).changed(ref, Change.LOADED);
        verify(store).finish(any(), eq(new Transfer(ticket, 1, Transfer.Status.COMMITTED)));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void withdrawalCannotSettleAnUnconfirmedPlacement(boolean uncertain) throws Exception {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        var drain = writers.drain().toCompletableFuture();
        sites.abort(ref.position(), UUID.randomUUID(), false);
        assertFalse(drain.isDone());
        sites.abort(ref.position(), ticket, uncertain);
        if (uncertain) {
            assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        } else {
            drain.get(1, TimeUnit.SECONDS);
        }
        verify(store, never()).serial(any(), any());
    }

    @Test
    void missingPlatformCallbackCannotProduceSuccessfulDrain() {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        sites.close();
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
    }

    @Test
    void failedRegistrationKeepsTheAnchorAndFailsDrain() {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        var drain = writers.drain().toCompletableFuture();
        receipt.completeExceptionally(new IllegalStateException("登记回执丢失"));
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        assertEquals(new WorkshopAnchor(ref, ticket, 0).encode(),
                anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verify(store).isolate(List.of(ref));
        verify(execution, never()).runAtBlock(any(), any());
    }

    @Test
    void physicalReservationOnlyExcludesTheSameOwnerUntilCancellation() {
        restore(true);
        assertTrue(presence.load(ref));
        var neighbor = fixture.block(4, 64, 7, Material.GLASS);
        var other = fixture.block(5, 64, 7, Material.GLASS);
        var next = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        var independent = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        var same = new MachineRef(FoliaBlockPosition.capture(neighbor), next.type(), next.instanceId(), ref.ownerId());
        var second = new MachineRef(FoliaBlockPosition.capture(other), independent.type(), independent.instanceId(),
                UUID.randomUUID());
        for (var machine : List.of(same, second)) {
            when(store.current(machine)).thenReturn(new MachineRecord(machine, 1, Map.of(), "空机"));
            assertTrue(presence.register(machine));
            assertTrue(presence.load(machine));
        }
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        assertFalse(sites.beginBreak(neighbor, next, actor, ignored -> true));
        when(actor.getUniqueId()).thenReturn(second.ownerId());
        assertTrue(sites.beginBreak(other, independent, actor, ignored -> true));
        sites.abortBreak(instance);
        when(actor.getUniqueId()).thenReturn(ref.ownerId());
        assertTrue(sites.beginBreak(neighbor, next, actor, ignored -> true));
        sites.abortBreak(next);
        sites.abortBreak(independent);
        verify(store, never()).serial(any(), any());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void recoveredMarkerWaitsForScanOrPendingPlayerDecisionBeforeCleaningRelations(boolean startup) {
        when(store.current(ref)).thenReturn(row);
        sites.restore(new WorkshopStore.Recovery(List.of(ref), Map.of()));
        var marker = new WorkshopAnchor(ref, ticket, row.revision());
        anchors.write(fixture.chunk, ref.position(), marker.encode());
        var other = new FoliaBlockInstance(instance.type(), UUID.randomUUID(), Material.GLASS);
        if (!startup) {
            assertTrue(presence.scanned());
            presence.activate();
            var neighbor = fixture.block(4, 64, 7, Material.GLASS);
            var member = new MachineRef(FoliaBlockPosition.capture(neighbor), other.type(), other.instanceId(),
                    ref.ownerId());
            when(store.current(member)).thenReturn(new MachineRecord(member, 1, Map.of(), "空机"));
            assertTrue(presence.register(member));
            assertTrue(presence.load(member));
            assertTrue(sites.beginBreak(neighbor, other, actor, ignored -> true));
        }
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        sites.scan(fixture.chunk);
        assertTrue(presence.breaking(ref));
        verify(store, never()).serial(any(), any());
        if (startup) {
            assertTrue(sites.initialRegistrations().toCompletableFuture().isDone());
            assertTrue(presence.scanned());
        } else {
            sites.abortBreak(other);
        }
        verify(events).removing(ref, edit);
        when(store.retiredBy(ref.instanceId(), ticket)).thenReturn(true);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        visit.accept(block);
        scheduled.complete(null);
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
    }

    @Test
    void declaredInventoryPreventsRemovalEvenWhenTheMachineAllowsIt() {
        var format = new IWorkshopRecords() {
            @Override
            public Set<NamespacedKey> machines() {
                return Set.of(instance.type());
            }

            @Override
            public Map<String, Field<?>> fields(NamespacedKey type) {
                return Map.of("stock", Field.inventory(Integer.class, () -> 0, count -> count == 0));
            }
        };
        when(store.codec()).thenReturn(new WorkshopCodec(List.of(format)));
        restore(true);
        when(store.current(ref)).thenReturn(new MachineRecord(ref, 1, Map.of("stock", 2), "非空"));
        assertTrue(presence.load(ref));
        assertFalse(sites.beginBreak(block, instance, actor, ignored -> true));
        assertFalse(presence.breaking(ref));

        assertTrue(presence.unload(ref));
        var marker = new WorkshopAnchor(ref, ticket, 1);
        anchors.write(fixture.chunk, ref.position(), marker.encode());
        sites.scan(fixture.chunk);
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        verifyNoInteractions(persistence);
        verify(store, never()).serial(any(), any());
        verify(events, never()).removing(any(), any());
    }

    @Test
    void cancelledBreakEndsTheOriginalLeaseAndDrainingRejectsTheNextBreak() throws Exception {
        restore(true);
        assertTrue(presence.load(ref));
        assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
        var drain = writers.drain().toCompletableFuture();
        assertFalse(drain.isDone());
        sites.abortBreak(instance);
        drain.get(1, TimeUnit.SECONDS);
        assertFalse(presence.breaking(ref));
        assertFalse(sites.beginBreak(block, instance, actor, ignored -> fail("排空后不应再次验空。")));
        verify(store, never()).serial(any(), any());
    }

    @Test
    void aFailureInsideTheClaimedVisitCannotBeMistakenForAnUnloadedChunk() {
        restore(false);
        assertTrue(sites.reserve(block, actor, instance.type(), ticket));
        sites.placed(block, instance);
        when(store.current(ref)).thenReturn(row);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        var drain = writers.drain().toCompletableFuture();
        when(blocks.find(block)).thenAnswer(call -> {
            scheduled.cancel(false);
            throw new IllegalStateException("实物读取失败");
        });
        visit.accept(block);
        assertThrows(ExecutionException.class, () -> drain.get(1, TimeUnit.SECONDS));
        verify(store).isolate(List.of(ref));
        assertEquals(-1, presence.epoch(ref));
    }

    @Test
    void unloadingStillInvalidatesTheMachineWhileNewLoadsAreRefused() throws Exception {
        restore(true);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
        assertTrue(presence.load(ref));
        writers.drain().toCompletableFuture().get(1, TimeUnit.SECONDS);
        sites.unloaded(ref.position(), instance);
        sites.loaded(block, instance);
        sites.scan(fixture.chunk);
        assertEquals(-1, presence.epoch(ref));
        verify(store, never()).serial(any(), any());
    }

    @Test
    void acceptedCancellationHandsOffToThePendingPermitRelease() throws Exception {
        restore(false);
        var area = WorkshopArea.at(ref.position());
        var released = new CompletableFuture<Void>();
        when(store.grant(eq(area.key()), isNull(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(store.grant(eq(area.key()), anyString(), isNull())).thenReturn(released);
        sites.warm(area);
        assertTrue(sites.reserve(block, actor, WorkshopPlots.PLANTER, ticket));
        sites.unloading(area);
        var drain = writers.drain().toCompletableFuture();
        verify(store, never()).grant(eq(area.key()), anyString(), isNull());
        sites.abort(ref.position(), ticket, false);
        verify(store).grant(eq(area.key()), anyString(), isNull());
        assertFalse(drain.isDone());
        released.complete(null);
        drain.get(1, TimeUnit.SECONDS);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void retirementAndRecoveryHoldUntilTheExactMarkerHasBeenRemoved(boolean resumed) throws Exception {
        restore(true);
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        CompletableFuture<Void> drain;
        if (resumed) {
            anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, row.revision()).encode());
            sites.scan(fixture.chunk);
            drain = writers.drain().toCompletableFuture();
        } else {
            anchors.write(fixture.chunk, ref.position(), new WorkshopAnchor(ref, ticket, 0).encode());
            assertTrue(presence.load(ref));
            assertTrue(sites.beginBreak(block, instance, actor, ignored -> true));
            drain = writers.drain().toCompletableFuture();
            assertFalse(drain.isDone());
            sites.removed(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
            sites.abortBreak(instance);
        }
        var marker = WorkshopAnchor.decode(ref.position(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        assertEquals(row.revision(), marker.removalRevision());
        assertTrue(presence.breaking(ref));
        assertFalse(drain.isDone());
        var committed = new Transfer(marker.operation(), 1, Transfer.Status.COMMITTED);
        verify(transactions).settle(any(), eq(committed));
        verify(events).removing(ref, edit);
        when(store.retiredBy(ref.instanceId(), marker.operation())).thenReturn(true);
        receipt.complete(committed);
        assertNull(presence.at(ref.position()));
        assertFalse(drain.isDone());
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
        visit.accept(block);
        scheduled.complete(null);
        drain.get(1, TimeUnit.SECONDS);
        assertTrue(anchors.read(fixture.chunk, ref.position()).isEmpty());
        verify(events).changed(ref, Change.REMOVED);
    }

    @Test
    void cancellationBeforeTheVisitCannotClearAnAnchorThroughALateCallback() throws Exception {
        restore(true);
        var marker = new WorkshopAnchor(ref, ticket, row.revision());
        anchors.write(fixture.chunk, ref.position(), marker.encode());
        var edit = mock(WorkshopEdit.class);
        when(transactions.edit(any(), eq(row), isNull())).thenReturn(edit);
        when(transactions.settle(any(), any())).thenReturn(receipt);
        sites.scan(fixture.chunk);
        when(store.retiredBy(ref.instanceId(), ticket)).thenReturn(true);
        receipt.complete(new Transfer(ticket, 1, Transfer.Status.COMMITTED));
        assertFalse(sites.reserve(block, actor, instance.type(), UUID.randomUUID()));
        var drain = writers.drain().toCompletableFuture();
        scheduled.cancel(false);
        drain.get(1, TimeUnit.SECONDS);
        visit.accept(block);
        sites.scan(fixture.chunk);
        assertEquals(marker.encode(), anchors.read(fixture.chunk, ref.position()).orElseThrow());
    }
}
