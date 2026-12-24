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
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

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
    private final PlayerSlots endpoint = new PlayerSlots(mock(ILogger.class));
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
    void originalStackCountIsRequiredBeforePlanningAndAtDeliveryEvenForOneItem() {
        slots[1] = sample.item(5);
        assertNull(endpoint.deposit(player, 1, sample, 6, 1));
        assertNull(endpoint.deposit(player, 1, sample, 4, 1));
        var plan = endpoint.deposit(player, 1, sample, 5, 1);
        assertNotNull(plan);
        slots[1] = sample.item(4);
        assertEquals(REJECTED, endpoint.execute(player, operation, plan));
        assertEquals(4, slots[1].getAmount());
        assertTrue(writes.isEmpty());
        assertNull(endpoint.receipt(player));
    }

    @Test
    void onlyTheSelectedStackIsDebitedAndTheLatestReceiptSurvivesAnotherService() {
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
        assertNull(endpoint.receipt(player));
        assertEquals(COMMITTED, endpoint.execute(player, operation, plan));
        assertEquals(3, slots[1].getAmount());
        assertEquals(11, slots[0].getAmount());
        var restart = new PlayerSlots(mock(ILogger.class));
        assertEquals(operation, restart.receipt(player));
        slots[1] = sample.item(5);
        assertEquals(COMMITTED, restart.execute(player, operation, plan));
        assertEquals(5, slots[1].getAmount());
        assertEquals(List.of(1), writes);
        var all = restart.deposit(player, 1, sample, 5, 64);
        assertNotNull(all);
        assertEquals(5, all.amount());
        assertEquals(COMMITTED, restart.execute(player, UUID.randomUUID(), all));
        assertNull(slots[1]);
    }

    @Test
    void fullBackpackAndChangedTypeCountLimitOrOwnerRejectWithoutWriting() {
        slots[0] = sample.item(64);
        slots[1] = items.stack(Material.WHEAT, 1, Map.of(KIND, "other"));
        slots[2] = sample.item(64);
        assertNull(endpoint.withdraw(player, sample, 8));
        slots[2] = sample.item(59);
        var plan = endpoint.withdraw(player, sample, 64);
        assertNotNull(plan);
        assertEquals(5, plan.amount());
        slots[2] = sample.item(60);
        assertEquals(REJECTED, endpoint.execute(player, operation, plan));
        slots[2] = slots[1].asQuantity(59);
        assertEquals(REJECTED, endpoint.execute(player, operation, plan));
        slots[2] = sample.item(59);
        when(inventory.getMaxStackSize()).thenReturn(63);
        assertEquals(REJECTED, endpoint.execute(player, operation, plan));
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        assertEquals(REJECTED, endpoint.execute(player, operation, plan));
        assertTrue(writes.isEmpty());
        assertTrue(stored.isEmpty());
        when(player.getUniqueId()).thenReturn(owner);
        assertEquals(COMMITTED, endpoint.execute(player, operation, plan));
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
        assertEquals(COMMITTED, endpoint.execute(player, operation, restored));
        assertEquals(5, slots[0].getAmount());
        assertEquals(64, slots[1].getAmount());
        assertTrue(slots[0].isSimilar(sample.item(1)));
        assertNull(slots[2]);
        assertEquals(operation, endpoint.receipt(player));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void secondWriteRestoresInReverseIncludingThePartiallyWrittenSlot(boolean failedRestore) {
        slots[0] = sample.item(62);
        var plan = endpoint.withdraw(player, sample, 7);
        assertNotNull(plan);
        failAfter = 2;
        failBefore = failedRestore ? 3 : 0;
        assertEquals(failedRestore ? UNCERTAIN : REJECTED, endpoint.execute(player, operation, plan));
        assertEquals(List.of(0, 1, 1, 0), writes);
        assertEquals(62, slots[0].getAmount());
        if (failedRestore) {
            assertEquals(5, slots[1].getAmount());
        } else {
            assertNull(slots[1]);
        }
        assertNull(endpoint.receipt(player));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void failedReceiptRestoresThePreviousOperationAndTheOriginalStack(boolean hadPrevious) {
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
        assertEquals(REJECTED, endpoint.execute(player, operation, plan));
        assertEquals(previous, endpoint.receipt(player));
        assertEquals(3, slots[1].getAmount());
        assertTrue(slots[1].isSimilar(sample.item(1)));
    }

    @Test
    void damagedReceiptOrUnconfirmedRestorationNeverAuthorizesAnotherDelivery() {
        var plan = endpoint.withdraw(player, sample, 1);
        assertNotNull(plan);
        stored.put(RECEIPT, "无法辨认");
        assertEquals(UNCERTAIN, endpoint.execute(player, operation, plan));
        assertTrue(writes.isEmpty());
        stored.clear();
        doAnswer(call -> {
            stored.put(RECEIPT, operation.toString());
            throw new IllegalStateException("模拟回执部分写入。");
        }).when(data).set(RECEIPT, PersistentDataType.STRING, operation.toString());
        doNothing().when(data).remove(RECEIPT);
        assertEquals(UNCERTAIN, endpoint.execute(player, operation, plan));
        assertNull(slots[0]);
    }
}
