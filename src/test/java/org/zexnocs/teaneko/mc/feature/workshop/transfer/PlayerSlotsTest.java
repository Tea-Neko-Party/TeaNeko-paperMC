package org.zexnocs.teaneko.mc.feature.workshop.transfer;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.COMMITTED;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.REJECTED;
import static org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status.UNCERTAIN;

/**
 * 使用完整品样副本、可读回的储物槽和玩家持久字段，核对报价、改槽、回执与恢复边界。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class PlayerSlotsTest {
    private static final NamespacedKey KIND = new NamespacedKey("test", "kind");
    private static final NamespacedKey RECEIPT = new NamespacedKey("teaneko", "workshop/player_receipt");
    private final UUID owner = UUID.randomUUID();
    private final UUID operation = UUID.randomUUID();
    private final Player player = mock(Player.class);
    private final PlayerInventory inventory = mock(PlayerInventory.class);
    private final PersistentDataContainer data = mock(PersistentDataContainer.class);
    private final FoliaOnlinePlayerRef actor = new FoliaOnlinePlayerRef(owner, "Tester", UUID.randomUUID());
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final StorageFixture disk = new StorageFixture();
    private final PlayerSlots endpoint = new PlayerSlots(mock(ILogger.class), execution, disk.storage);
    private final FoliaItemStackFixture items = new FoliaItemStackFixture();
    private final ItemStack[] slots = new ItemStack[3];
    private final List<Integer> writes = new ArrayList<>();
    private final Map<NamespacedKey, String> stored = new HashMap<>();
    private MockedStatic<ItemStack> factory;
    private StackSample sample;
    private int failAfter;
    private int failBefore;

    @BeforeEach
    void prepare() {
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> items.restore(call.getArgument(0)));
        sample = StackSample.of(items.stack(Material.WHEAT, 5, Map.of(KIND, "ear")));
        when(execution.runForPlayer(eq(actor), any())).thenAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            action.accept(player);
            return CompletableFuture.completedFuture(null);
        });
        when(player.getUniqueId()).thenReturn(owner);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(data.has(any(NamespacedKey.class))).thenAnswer(call -> stored.containsKey(call.getArgument(0)));
        when(data.get(any(), eq(PersistentDataType.STRING))).thenAnswer(call -> stored.get(call.getArgument(0)));
        doAnswer(call -> stored.put(call.getArgument(0), call.getArgument(2)))
                .when(data).set(any(), eq(PersistentDataType.STRING), anyString());
        doAnswer(call -> stored.remove(call.getArgument(0))).when(data).remove(any(NamespacedKey.class));
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(inventory.getStorageContents()).thenAnswer(call -> slots.clone());
        when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.getArgument(0, Integer.class)]);
        doAnswer(call -> {
            int index = call.getArgument(0);
            writes.add(index);
            if (writes.size() == failBefore) {
                throw new IllegalStateException("模拟恢复槽位失败。");
            }
            slots[index] = call.getArgument(1);
            if (writes.size() == failAfter) {
                throw new IllegalStateException("模拟写入后异常。");
            }
            return null;
        }).when(inventory).setItem(anyInt(), any());
    }

    @AfterEach
    void release() {
        factory.close();
    }

    @Test
    void originalStackCountIsRequiredBeforePlanningAndAtDeliveryEvenForOneItem() throws Exception {
        slots[1] = sample.item(5);
        assertNull(endpoint.deposit(player, 1, sample, 6, 1));
        assertNull(endpoint.deposit(player, 1, sample, 4, 1));
        var plan = endpoint.deposit(player, 1, sample, 5, 1);
        assertNotNull(plan);
        slots[1] = sample.item(4);
        assertEquals(REJECTED, deliver(plan));
        assertEquals(4, slots[1].getAmount());
        assertTrue(writes.isEmpty());
        assertNull(stored.get(RECEIPT));
    }

    @Test
    void onlyTheSelectedStackIsDebitedAndTheLatestReceiptSurvivesAnotherService() throws Exception {
        slots[0] = sample.item(11);
        slots[1] = sample.item(5);
        slots[2] = items.stack(Material.WHEAT, 5, Map.of(KIND, "other"));
        assertNull(endpoint.deposit(player, 2, sample, 5, 1));
        assertNull(endpoint.deposit(player, 3, sample, 5, 1));
        assertNull(endpoint.deposit(player, 1, sample, 5, 0));
        var plan = endpoint.deposit(player, 1, sample, 5, 2);
        assertNotNull(plan);
        assertEquals("player:" + owner, plan.endpoint());
        assertEquals(List.of(new Transfer.Slot(1, sample, 5, sample, 3)), plan.slots());
        assertEquals(5, slots[1].getAmount());
        assertNull(stored.get(RECEIPT));
        assertEquals(COMMITTED, deliver(plan));
        assertEquals(3, slots[1].getAmount());
        assertEquals(11, slots[0].getAmount());
        var restart = new PlayerSlots(mock(ILogger.class), execution, disk.storage);
        assertEquals(operation.toString(), stored.get(RECEIPT));
        slots[1] = sample.item(5);
        assertThrows(IllegalStateException.class, () -> restart.endpoint(player, actor, operation, plan, p -> true));
        assertEquals(5, slots[1].getAmount());
        assertEquals(List.of(1), writes);
        var all = restart.deposit(player, 1, sample, 5, 64);
        assertNotNull(all);
        assertEquals(5, all.amount());
        var next = UUID.randomUUID();
        var target = restart.endpoint(player, actor, next, all, p -> true);
        assertEquals(operation.toString(), target.target().beforeReceipt());
        assertEquals(COMMITTED, await(disk.deliver(target, next, all)));
        assertNull(slots[1]);
        assertEquals(next.toString(), stored.get(RECEIPT));
    }

    @Test
    void fullBackpackAndChangedTypeCountLimitOrOwnerRejectWithoutWriting() throws Exception {
        slots[0] = sample.item(64);
        slots[1] = items.stack(Material.WHEAT, 1, Map.of(KIND, "other"));
        slots[2] = sample.item(64);
        assertNull(endpoint.withdraw(player, sample, 8));
        slots[2] = sample.item(59);
        var plan = endpoint.withdraw(player, sample, 64);
        assertNotNull(plan);
        assertEquals(5, plan.amount());
        slots[2] = sample.item(60);
        assertEquals(REJECTED, deliver(plan));
        slots[2] = slots[1].asQuantity(59);
        assertEquals(REJECTED, deliver(plan));
        slots[2] = sample.item(59);
        when(inventory.getMaxStackSize()).thenReturn(63);
        assertEquals(REJECTED, deliver(plan));
        when(inventory.getMaxStackSize()).thenReturn(64);
        var original = endpoint.endpoint(player, actor, operation, plan, p -> true);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        assertThrows(IllegalArgumentException.class,
                () -> endpoint.endpoint(player, actor, operation, plan, p -> true));
        assertEquals(REJECTED, await(disk.deliver(original, operation, plan)));
        assertTrue(writes.isEmpty());
        assertTrue(stored.isEmpty());
        when(player.getUniqueId()).thenReturn(owner);
        assertEquals(COMMITTED, deliver(plan));
        assertEquals(List.of(2), writes);
        assertEquals(64, slots[2].getAmount());
        assertEquals(1, slots[1].getAmount());
    }

    @Test
    void savedPlanFillsMatchingStackBeforeAnEarlierEmptySlotAndKeepsComponents() throws Exception {
        slots[1] = sample.item(62);
        var plan = endpoint.withdraw(player, sample, 7);
        assertNotNull(plan);
        assertNull(slots[0]);
        assertEquals(62, slots[1].getAmount());
        var json = JsonMapper.shared();
        var restored = json.readValue(json.writeValueAsBytes(plan), Transfer.Plan.class);
        assertEquals(COMMITTED, deliver(restored));
        assertEquals(5, slots[0].getAmount());
        assertEquals(64, slots[1].getAmount());
        assertTrue(slots[0].isSimilar(sample.item(1)));
        assertNull(slots[2]);
        assertEquals(operation.toString(), stored.get(RECEIPT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void secondWriteRestoresInReverseIncludingThePartiallyWrittenSlot(boolean failedRestore) throws Exception {
        slots[0] = sample.item(62);
        var plan = endpoint.withdraw(player, sample, 7);
        assertNotNull(plan);
        failAfter = 2;
        failBefore = failedRestore ? 3 : 0;
        assertEquals(failedRestore ? UNCERTAIN : REJECTED, deliver(plan));
        verify(disk.bridge, failedRestore ? never() : times(1)).release(anyString(), any());
        assertEquals(List.of(0, 1, 1, 0), writes);
        assertEquals(62, slots[0].getAmount());
        if (failedRestore) {
            assertEquals(5, slots[1].getAmount());
        } else {
            assertNull(slots[1]);
        }
        assertNull(stored.get(RECEIPT));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedReceiptRestoresThePreviousOperationAndTheOriginalStack(boolean hadPrevious) throws Exception {
        var previous = hadPrevious ? UUID.randomUUID() : null;
        if (hadPrevious) {
            stored.put(RECEIPT, previous.toString());
        }
        doAnswer(call -> {
            stored.put(RECEIPT, hadPrevious ? "写入不完整" : operation.toString());
            throw new IllegalStateException("模拟回执写入后异常。");
        }).when(data).set(RECEIPT, PersistentDataType.STRING, operation.toString());
        slots[1] = sample.item(3);
        var plan = endpoint.deposit(player, 1, sample, 3, 3);
        assertNotNull(plan);
        assertEquals(REJECTED, deliver(plan));
        verify(disk.bridge).release(anyString(), any());
        assertEquals(hadPrevious ? previous.toString() : null, stored.get(RECEIPT));
        assertEquals(3, slots[1].getAmount());
        assertTrue(slots[1].isSimilar(sample.item(1)));
    }

    @Test
    void damagedReceiptOrUnconfirmedRestorationNeverAuthorizesAnotherDelivery() throws Exception {
        var plan = endpoint.withdraw(player, sample, 1);
        assertNotNull(plan);
        var original = endpoint.endpoint(player, actor, operation, plan, p -> true);
        stored.put(RECEIPT, "无法辨认");
        assertThrows(IllegalStateException.class, () -> endpoint.endpoint(player, actor, operation, plan, p -> true));
        assertEquals(UNCERTAIN, await(disk.deliver(original, operation, plan)));
        assertTrue(writes.isEmpty());
        stored.clear();
        doAnswer(call -> {
            stored.put(RECEIPT, operation.toString());
            throw new IllegalStateException("模拟回执部分写入。");
        }).when(data).set(RECEIPT, PersistentDataType.STRING, operation.toString());
        doNothing().when(data).remove(RECEIPT);
        assertEquals(UNCERTAIN, deliver(plan));
        assertNull(slots[0]);
        verify(disk.bridge, never()).release(anyString(), any());
    }

    /** 调度器在回调进入后报告离线，也必须等待原生写者和终态释放各自的真实结果。 */
    @Test
    void lateWritesOutliveEntityCancellationAndOnlyReleaseAfterTheAfterImage() throws Exception {
        var plan = endpoint.withdraw(player, sample, 4);
        assertNotNull(plan);
        var target = endpoint.endpoint(player, actor, operation, plan, p -> true);
        var request = new AtomicReference<FoliaStorageRequest>();
        var before = new CompletableFuture<Optional<FoliaStorageFact>>();
        var after = new CompletableFuture<Optional<FoliaStorageFact>>();
        var released = new CompletableFuture<Void>();
        doAnswer(call -> {
            Consumer<Player> action = call.getArgument(1);
            action.accept(player);
            return CompletableFuture.failedFuture(new CancellationException("实体已退休。"));
        }).when(execution).runForPlayer(eq(actor), any());
        doAnswer(call -> {
            request.set(call.getArgument(0));
            return before;
        }).when(disk.bridge).capture(any());
        doAnswer(call -> {
            BooleanSupplier action = call.getArgument(1);
            return action.getAsBoolean() ? after : CompletableFuture.completedFuture(Optional.empty());
        }).when(disk.bridge).apply(any(), any());
        doReturn(released).when(disk.bridge).release(anyString(), any());

        var result = disk.deliver(target, operation, plan).toCompletableFuture();
        assertFalse(result.isDone());
        assertTrue(writes.isEmpty());
        assertNull(stored.get(RECEIPT));
        verify(disk.bridge).player(owner, RECEIPT.toString());
        assertEquals(List.of(new FoliaStorageRequest.Slot(0, 0, 4)), request.get().slots());
        assertEquals(sample.encoded(), request.get().sample());
        assertEquals(operation.toString(), request.get().afterReceipt());
        var fact = StorageFixture.before(request.get());
        before.complete(Optional.of(fact));
        assertFalse(result.isDone());
        assertEquals(List.of(0), writes);
        assertEquals(4, slots[0].getAmount());
        assertEquals(operation.toString(), stored.get(RECEIPT));
        verify(disk.bridge, never()).release(anyString(), any());
        after.complete(Optional.of(StorageFixture.after(fact)));
        verify(disk.bridge).release(fact.unit(), fact.token());
        assertFalse(result.isDone());
        released.complete(null);
        assertEquals(COMMITTED, await(result));
        assertEquals(List.of(0), writes);
    }

    /** 前像失败不得执行改槽，后像失败不得将已经改变的现场当作拒绝后重试。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedNativeWriterKeepsProtectionRegardlessOfWhetherSlotsWereChanged(boolean after) throws Exception {
        var plan = endpoint.withdraw(player, sample, 3);
        assertNotNull(plan);
        var failed = CompletableFuture.failedFuture(new IllegalStateException("模拟玩家档写入失败。"));
        if (after) {
            doAnswer(call -> {
                BooleanSupplier action = call.getArgument(1);
                return action.getAsBoolean() ? failed : CompletableFuture.completedFuture(Optional.empty());
            }).when(disk.bridge).apply(any(), any());
        } else {
            doReturn(failed).when(disk.bridge).capture(any());
        }
        assertEquals(UNCERTAIN, deliver(plan));
        assertEquals(after ? List.of(0) : List.of(), writes);
        assertEquals(after ? operation.toString() : null, stored.get(RECEIPT));
        verify(disk.bridge, never()).release(anyString(), any());
    }

    @Test
    void retirementBeforeEntryRejectsAndLateCallbackCannotResurrectTheRequest() throws Exception {
        var plan = endpoint.withdraw(player, sample, 1);
        assertNotNull(plan);
        var retired = new AtomicReference<Consumer<Player>>();
        doAnswer(call -> {
            retired.set(call.getArgument(1));
            return CompletableFuture.failedFuture(new CancellationException("原连接已经断开。"));
        }).when(execution).runForPlayer(eq(actor), any());
        assertEquals(REJECTED, deliver(plan));
        retired.get().accept(player);
        verify(disk.bridge, never()).capture(any());
        assertTrue(writes.isEmpty());
        assertTrue(stored.isEmpty());
    }

    /** 玩家权限和业务准入都在改槽窗口内生效，任一方失效都不能碰第一槽。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void revocationInsideTheNativeWindowPreventsTheFirstWrite(boolean revokePlayer) throws Exception {
        var plan = endpoint.withdraw(player, sample, 1);
        assertNotNull(plan);
        var allowed = new AtomicBoolean(true);
        var target = endpoint.endpoint(player, actor, operation, plan, p -> allowed.get());
        var ticket = disk.ticket(target, operation, plan);
        var before = await(target.capture(ticket, () -> true)).orElseThrow();
        var permit = new Delivery.Permit(before, () -> true);
        doAnswer(call -> {
            if (revokePlayer) {
                allowed.set(false);
            } else {
                permit.revoke();
            }
            BooleanSupplier action = call.getArgument(1);
            return CompletableFuture.completedFuture(action.getAsBoolean()
                    ? Optional.of(StorageFixture.after(call.getArgument(0))) : Optional.empty());
        }).when(disk.bridge).apply(any(), any());
        assertTrue(await(target.apply(permit)).isEmpty());
        verify(disk.bridge).apply(any(), any());
        assertFalse(permit.claimed());
        assertTrue(writes.isEmpty());
        assertTrue(stored.isEmpty());
        await(target.release(ticket, REJECTED));
        verify(disk.bridge).release(ticket.target().unit(), ticket.token());
    }

    @Test
    void rejectionCannotReleasePendingNativeWriteOrPreventLaterCommit() throws Exception {
        var plan = endpoint.withdraw(player, sample, 1);
        assertNotNull(plan);
        var target = endpoint.endpoint(player, actor, operation, plan, p -> true);
        var ticket = disk.ticket(target, operation, plan);
        var before = await(target.capture(ticket, () -> true)).orElseThrow();
        var saved = new CompletableFuture<Void>();
        doAnswer(call -> {
            BooleanSupplier action = call.getArgument(1);
            FoliaStorageFact fact = call.getArgument(0);
            return action.getAsBoolean() ? saved.thenApply(ignored -> Optional.of(StorageFixture.after(fact)))
                    : CompletableFuture.completedFuture(Optional.empty());
        }).when(disk.bridge).apply(any(), any());
        var writing = target.apply(new Delivery.Permit(before, () -> true));
        assertEquals(operation.toString(), stored.get(RECEIPT));
        assertFalse(writing.toCompletableFuture().isDone());
        var failure = assertThrows(ExecutionException.class, () -> await(target.release(ticket, REJECTED)));
        assertInstanceOf(IllegalStateException.class, failure.getCause());
        verify(disk.bridge, never()).release(anyString(), any());
        saved.complete(null);
        assertEquals(Delivery.Phase.AFTER, await(writing).orElseThrow().phase());
        await(target.release(ticket, COMMITTED));
        verify(disk.bridge).release(ticket.target().unit(), ticket.token());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void changedStackOrReceiptAfterCaptureCannotConsumeThePermit(boolean receiptChanged) throws Exception {
        slots[1] = sample.item(5);
        var plan = endpoint.deposit(player, 1, sample, 5, 1);
        assertNotNull(plan);
        var target = endpoint.endpoint(player, actor, operation, plan, p -> true);
        var ticket = disk.ticket(target, operation, plan);
        var before = await(target.capture(ticket, () -> true)).orElseThrow();
        var permit = new Delivery.Permit(before, () -> true);
        var next = UUID.randomUUID();
        if (receiptChanged) {
            stored.put(RECEIPT, next.toString());
        } else {
            slots[1] = sample.item(4);
        }
        assertTrue(await(target.apply(permit)).isEmpty());
        assertFalse(permit.claimed());
        assertTrue(writes.isEmpty());
        assertEquals(receiptChanged ? 5 : 4, slots[1].getAmount());
        assertEquals(receiptChanged ? next.toString() : null, stored.get(RECEIPT));
        verify(disk.bridge, never()).apply(any(), any());
        await(target.release(ticket, REJECTED));
        verify(disk.bridge).release(ticket.target().unit(), ticket.token());
    }

    @Test
    void duplicateCallbacksNeverCaptureOrApplyTwiceAndOnlyTheOriginalTicketCanRelease() throws Exception {
        var plan = endpoint.withdraw(player, sample, 1);
        assertNotNull(plan);
        var target = endpoint.endpoint(player, actor, operation, plan, p -> true);
        var ticket = disk.ticket(target, operation, plan);
        var before = await(target.capture(ticket, () -> true)).orElseThrow();
        assertThrows(ExecutionException.class, () -> await(target.capture(ticket, () -> true)));
        var after = await(target.apply(new Delivery.Permit(before, () -> true))).orElseThrow();
        assertEquals(Delivery.Phase.AFTER, after.phase());
        assertThrows(ExecutionException.class, () -> await(target.apply(new Delivery.Permit(before, () -> true))));
        assertEquals(List.of(0), writes);
        verify(disk.bridge).capture(any());
        verify(disk.bridge).apply(any(), any());
        await(target.release(disk.ticket(target, operation, plan), COMMITTED));
        assertThrows(ExecutionException.class, () -> await(target.release(ticket, REJECTED)));
        verify(disk.bridge, never()).release(anyString(), any());
        await(target.release(ticket, COMMITTED));
        await(target.release(ticket, COMMITTED));
        verify(disk.bridge).release(ticket.target().unit(), ticket.token());
    }

    /** 默认在原连接持续有效、玩家授权未撤回的条件下完成整次交付。 */
    private Transfer.Status deliver(Transfer.Plan plan) throws Exception {
        var target = endpoint.endpoint(player, actor, operation, plan, p -> true);
        return await(disk.deliver(target, operation, plan));
    }

    private static <T> T await(CompletionStage<T> result) throws Exception {
        return result.toCompletableFuture().get(3, TimeUnit.SECONDS);
    }
}
