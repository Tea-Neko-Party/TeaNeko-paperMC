package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用独立机型验证生产报价、到期推进、扣减和整笔拒绝。以实际提交的写集核对同字段冲突和不同实例的隔离。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class WorkshopProductionTest {
    private static final NamespacedKey OVEN = new NamespacedKey("teaneko", "test_oven");
    private static final NamespacedKey CRATE = new NamespacedKey("teaneko", "test_crate");
    private static final StackSample SAMPLE = new StackSample(1, "AQ==", 64);
    private static final Rule RULE = new Rule(OVEN, "batch");
    private static final Batch READY = new Batch(Long.MAX_VALUE, SAMPLE, 4);
    private final UUID world = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final MachineRef oven = machine(OVEN, 0);
    private final MachineRef second = machine(OVEN, 1);
    private final MachineRef crate = machine(CRATE, 2);
    private final Transfer.Offer quote = new Transfer.Offer(oven, 3, SAMPLE, 4);
    private final Transfer.Offer secondQuote = new Transfer.Offer(second, 3, SAMPLE, 4);
    private final WorkshopWriters writers = new WorkshopWriters();
    private final WorkshopCodec codec = new WorkshopCodec(List.of(new IWorkshopRecords() {
        @Override
        public Set<NamespacedKey> machines() {
            return Set.of(OVEN, CRATE);
        }

        @Override
        public Map<String, Field<?>> fields(NamespacedKey type) {
            return Map.of("batch", Field.inventory(Batch.class, null, batch -> batch.productCount() == 0),
                    "growth", Field.setting(String.class));
        }
    }));
    private final WorkshopStore store = mock();
    private final WorkshopPresence presence = mock();
    private WorkshopTransactions transactions;
    private WorkshopAccess access;

    @BeforeEach
    void register() {
        when(store.codec()).thenReturn(codec);
        when(store.writers()).thenReturn(writers);
        when(store.workers()).thenReturn(Runnable::run);
        when(store.<Transfer>serial(any(), any())).thenAnswer(call -> {
            Supplier<CompletionStage<Transfer>> work = call.getArgument(1);
            return work.get();
        });
        when(store.finish(any(), any())).thenAnswer(call -> completedFuture(call.getArgument(1, Transfer.class)));
        when(presence.inspect(anyMap())).thenReturn(completedFuture(true));
        when(presence.admit(any(), anyMap(), any(), isNull())).thenReturn(true);
        when(presence.active()).thenReturn(true);
        when(presence.epoch(any())).thenReturn(1L);
        when(presence.valid(anyMap(), any(), isNull())).thenReturn(true);
        bind(RULE);
    }

    private void bind(IWorkshopProduction<Batch> rule) {
        var production = new WorkshopProduction(store, List.of(rule));
        transactions = new WorkshopTransactions(store, presence, mock(), mock(), production, mock(), mock());
        access = new WorkshopAccess(presence, store, transactions, production, mock(), mock(), mock());
    }

    @AfterEach
    void close() {
        writers.close();
    }

    private MachineRef machine(NamespacedKey type, int x) {
        return new MachineRef(new FoliaBlockPosition(world, x, 64, 0), type, UUID.randomUUID(), owner);
    }

    private WorkshopEdit edit(MachineRecord row) {
        var ref = row.ref();
        when(store.current(ref)).thenReturn(row);
        var request = WorkshopRequest.of(UUID.randomUUID(), "test");
        var identity = new WorkshopJournal.Identity(ref.ownerId(), null, ref.instanceId(), false, request);
        return transactions.edit(identity, row, null);
    }

    @Test
    void optionalInventoryAdvancesOnceAndTheCurrentOfferCanBeTaken() throws Exception {
        var first = edit(codec.initial(oven));
        assertNull(first.offer(oven));
        first.write(oven, "batch", new Batch(1, null, 0));
        assertTrue(first.current());
        var due = first.seal(false).after().get(oven.instanceId());
        var expired = edit(due);
        assertNull(expired.offer(oven));
        assertFalse(expired.current());

        transactions.advance(due, 1).toCompletableFuture().get(2, TimeUnit.SECONDS);
        var write = ArgumentCaptor.forClass(WorkshopStore.Batch.class);
        verify(store).finish(write.capture(), any());
        var ready = write.getValue().after().get(oven.instanceId());
        assertEquals(3, ready.revision());
        var take = edit(ready);
        transactions.advance(ready, 1).toCompletableFuture().get(2, TimeUnit.SECONDS);
        verify(store, times(1)).finish(any(), any());
        assertEquals(quote, access.offer(oven));
        assertEquals(quote, take.offer(oven));
        assertTrue(take.take(quote, 2));
        var written = take.seal(false).after().get(oven.instanceId());
        var restored = codec.decode(oven.instanceId().toString(), written.raw());
        assertEquals(4, restored.revision());
        assertEquals(new Batch(Long.MAX_VALUE, SAMPLE, 2), restored.fields().get("batch"));
    }

    @Test
    void sameFieldsOnAnOrdinaryMachineDoNotEnableProduction() throws Exception {
        var row = codec.encode(crate, 1, Map.of("batch", new Batch(1, SAMPLE, 4), "growth", "旧设置"));
        var edit = edit(row);
        transactions.advance(row, 1).toCompletableFuture().get(2, TimeUnit.SECONDS);
        verify(store, never()).finish(any(), any());
        assertNull(access.offer(crate));
        assertNull(edit.offer(crate));
        assertFalse(edit.take(new Transfer.Offer(crate, 1, SAMPLE, 4), 2));
        assertFalse(edit.current());
        assertThrows(IllegalStateException.class, () -> edit.seal(false));
        var settings = edit(row);
        settings.write(crate, "growth", "新设置");
        assertTrue(settings.current());
        var after = settings.seal(false).after().get(crate.instanceId());
        assertEquals("新设置", after.fields().get("growth"));
        assertEquals(row.fields().get("batch"), after.fields().get("batch"));
    }

    /** 先给目标记入两件，模拟回调忽略扣取失败仍报正数。拒绝时存储层只能收到回执，不能收到机器变更。 */
    private WorkshopStore.Batch submit(Batch stock, Transfer.Status expected, Consumer<IWorkshopEdit> work)
            throws Exception {
        when(store.current(crate)).thenReturn(codec.initial(crate));
        when(store.current(oven)).thenReturn(codec.encode(oven, 3, Map.of("batch", stock)));
        when(store.current(second)).thenReturn(codec.encode(second, 3, Map.of("batch", READY)));
        var request = WorkshopRequest.of(UUID.randomUUID(), "test");
        var called = new AtomicBoolean();
        var result = access.submit(crate, request, edit -> {
            assertTrue(called.compareAndSet(false, true));
            edit.write(crate, "batch", new Batch(Long.MAX_VALUE, SAMPLE, 2));
            work.accept(edit);
            return completedFuture(2);
        }).toCompletableFuture().get(2, TimeUnit.SECONDS);
        assertTrue(called.get());
        assertEquals(new Transfer(request.opId(), expected == Transfer.Status.COMMITTED ? 2 : 0, expected), result);
        var write = ArgumentCaptor.forClass(WorkshopStore.Batch.class);
        verify(store).finish(write.capture(), any());
        var batch = write.getValue();
        assertEquals(request.opId(), batch.operation());
        if (expected == Transfer.Status.REJECTED) {
            assertTrue(batch.after().isEmpty());
            assertNull(batch.removed());
        }
        return batch;
    }

    @ParameterizedTest
    @ValueSource(ints = {-1, 0, 5})
    void invalidAmountRejectsTheTargetEvenWhenTheCallbackReportsSuccess(int amount) throws Exception {
        submit(READY, Transfer.Status.REJECTED, edit -> assertFalse(edit.take(quote, amount)));
    }

    @ParameterizedTest
    @CsvSource({"2, AQ==, 4", "3, Ag==, 4", "3, AQ==, 3"})
    void changedRevisionSampleOrCountCannotBeRetriedInTheSameEdit(long revision, String encoded, int count)
            throws Exception {
        var stale = new Transfer.Offer(oven, revision, new StackSample(1, encoded, 64), count);
        submit(READY, Transfer.Status.REJECTED, edit -> {
            assertEquals(quote, edit.offer(oven));
            assertFalse(edit.take(stale, 2));
            assertFalse(edit.take(quote, 2));
            assertFalse(edit.take(secondQuote, 2));
        });
    }

    @Test
    void noProductInvalidatesTheWholeEdit() throws Exception {
        submit(new Batch(Long.MAX_VALUE, null, 0), Transfer.Status.REJECTED, edit -> {
            assertNull(edit.offer(oven));
            assertFalse(edit.take(quote, 2));
        });
    }

    @Test
    void expiredOfferCannotBeReplacedByAnotherSource() throws Exception {
        submit(new Batch(1, SAMPLE, 4), Transfer.Status.REJECTED, edit -> {
            assertFalse(edit.take(quote, 2));
            assertFalse(edit.require(second, 3, true));
            assertFalse(edit.take(secondQuote, 2));
        });
    }

    @Test
    void firstWriteCannotTurnAnAbsentProductionFieldIntoAnOffer() {
        var edit = edit(codec.initial(oven));
        edit.write(oven, "batch", READY);
        assertFalse(edit.take(new Transfer.Offer(oven, 1, SAMPLE, 4), 2));
        assertFalse(edit.current());
        assertThrows(IllegalStateException.class, () -> edit.seal(false));
    }

    @Test
    void catchingAnIncorrectProductionRuleCannotReviveTheEdit() throws Exception {
        var incorrect = spy(RULE);
        doReturn(READY).when(incorrect).takeProduct(eq(READY), eq(2), anyLong());
        bind(incorrect);
        submit(READY, Transfer.Status.REJECTED, edit -> {
            assertThrows(IllegalStateException.class, () -> edit.take(quote, 2));
            assertFalse(edit.take(secondQuote, 1));
        });
    }

    @Test
    void duplicateTakeDiscardsAnAlreadyStagedDebitAndCredit() throws Exception {
        submit(READY, Transfer.Status.REJECTED, edit -> {
            assertTrue(edit.take(quote, 2));
            assertFalse(edit.take(quote, 2));
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 4})
    void writingTheProductionFieldFirstPreventsTakingEvenWhenValueIsUnchanged(int count) throws Exception {
        submit(READY, Transfer.Status.REJECTED, edit -> {
            edit.write(oven, "batch", new Batch(Long.MAX_VALUE, SAMPLE, count));
            assertFalse(edit.take(quote, 2));
        });
    }

    @ParameterizedTest
    @ValueSource(ints = {2, 4})
    void writingTheDebitedFieldVoidsTheEditEvenForTheNewOrOriginalValue(int count) throws Exception {
        submit(READY, Transfer.Status.REJECTED, edit -> {
            assertTrue(edit.take(quote, 2));
            edit.write(oven, "batch", new Batch(Long.MAX_VALUE, SAMPLE, count));
        });
    }

    @Test
    void settingsAndIndependentProductionWritesDoNotConflictWithTaking() throws Exception {
        var remaining = new Batch(Long.MAX_VALUE, SAMPLE, 2);
        var rescheduled = new Batch(Long.MAX_VALUE - 1, SAMPLE, 4);
        var batch = submit(READY, Transfer.Status.COMMITTED, edit -> {
            assertTrue(edit.require(second, 3, true));
            edit.write(second, "batch", READY);
            edit.write(oven, "growth", "扣取前");
            assertTrue(edit.take(quote, 2));
            edit.write(oven, "growth", "扣取后");
            edit.write(second, "batch", rescheduled);
            assertEquals(remaining, edit.read(oven, "batch", Batch.class, READY));
        });
        assertEquals(Set.of(oven.instanceId(), second.instanceId(), crate.instanceId()), batch.after().keySet());
        assertEquals(Map.of("batch", remaining, "growth", "扣取后"), batch.after().get(oven.instanceId()).fields());
        assertEquals(rescheduled, batch.after().get(second.instanceId()).fields().get("batch"));
        assertEquals(remaining, batch.after().get(crate.instanceId()).fields().get("batch"));
    }

    @Test
    void takingTheWholeOfferCommitsTheCreditAndClearsTheProduct() throws Exception {
        var stock = new Batch(Long.MAX_VALUE, SAMPLE, 2);
        var batch = submit(stock, Transfer.Status.COMMITTED, edit ->
                assertTrue(edit.take(new Transfer.Offer(oven, 3, SAMPLE, 2), 2)));
        assertEquals(new Batch(Long.MAX_VALUE, null, 0), batch.after().get(oven.instanceId()).fields().get("batch"));
        assertEquals(stock, batch.after().get(crate.instanceId()).fields().get("batch"));
    }

    @Test
    void differentInstancesOfOneMachineTypeCanBothSupplyTheSameTransaction() throws Exception {
        var batch = submit(READY, Transfer.Status.COMMITTED, edit -> {
            assertTrue(edit.take(quote, 1));
            assertTrue(edit.take(secondQuote, 1));
        });
        assertEquals(3, batch.after().size());
        for (var ref : List.of(oven, second)) {
            var remaining = new Batch(Long.MAX_VALUE, SAMPLE, 3);
            assertEquals(remaining, batch.after().get(ref.instanceId()).fields().get("batch"));
        }
        assertEquals(new Batch(Long.MAX_VALUE, SAMPLE, 2), batch.after().get(crate.instanceId()).fields().get("batch"));
    }

    @Test
    void rejectsDuplicateRulesAndSettingsAsProductionInventory() {
        assertThrows(IllegalStateException.class, () -> new WorkshopProduction(store, List.of(RULE, RULE)));
        assertThrows(IllegalStateException.class,
                () -> new WorkshopProduction(store, List.of(new Rule(OVEN, "growth"))));
    }

    /**
     * 一批待出炉或已就绪的成品。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Batch(long nextAt, @Nullable StackSample product, int productCount)
            implements IWorkshopProduction.IState {
    }

    /**
     * 到期产出四件，取走最后一件后清空样品。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    record Rule(NamespacedKey machine, String field) implements IWorkshopProduction<Batch> {
        @Override
        public Class<Batch> type() {
            return Batch.class;
        }

        @Override
        public Batch advanceTo(Batch state, long now) {
            return new Batch(Long.MAX_VALUE, SAMPLE, 4);
        }

        @Override
        public Batch takeProduct(Batch state, int amount, long now) {
            int remaining = state.productCount() - amount;
            return new Batch(state.nextAt(), remaining == 0 ? null : state.product(), remaining);
        }
    }
}
