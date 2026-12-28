package org.zexnocs.teaneko.mc.feature.wand;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;

import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;
import static org.zexnocs.teaneko.mc.feature.wand.WandContent.DUSK_BELL_WAND;

/**
 * 真实物品注册表配合玩家实体队列，核对旧杖迁移的识别、原槽保护和登录代次。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
class WandMigrationTest {
    private final JavaPlugin plugin = mock();
    private final Player player = mock();
    private final PlayerInventory inventory = mock();
    private final ItemStack[] slots = new ItemStack[41];
    private final FoliaPlayerDirectory players = mock();
    private final FoliaExecutionService execution = mock();
    private final IFoliaStorageBridge guard = mock();
    private final FoliaOnlinePlayerRef ref = new FoliaOnlinePlayerRef(UUID.randomUUID(), "测试", UUID.randomUUID());
    private final ArrayDeque<Runnable> ticks = new ArrayDeque<>();
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final NamespacedKey marker = new NamespacedKey("other", "mark");
    private FoliaItemService items;
    private WandMigration migration;
    private MockedStatic<ItemStack> factory;

    @BeforeEach
    void start(@TempDir Path directory) {
        FoliaMenuTypeFixture.initialize();
        doReturn(mock(ItemType.class)).when(Registry.ITEM).get(Material.ECHO_SHARD.getKey());
        var server = mock(Server.class);
        doReturn(mock(PluginManager.class)).when(server).getPluginManager();
        when(plugin.getServer()).thenReturn(server);
        when(plugin.namespace()).thenReturn("teanekomc");
        when(player.isValid()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(ref.uuid());
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getSize()).thenReturn(slots.length);
        when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.getArgument(0, Integer.class)]);
        doAnswer(call -> {
            slots[call.getArgument(0, Integer.class)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), any());
        when(players.onlinePlayers()).thenReturn(Set.of());
        when(players.referenceOf(player)).thenReturn(ref);
        when(players.isOnline(ref)).thenReturn(true);
        when(execution.runForPlayerLater(eq(ref), anyLong(), any())).thenAnswer(call -> {
            Consumer<Player> step = call.getArgument(2);
            var result = new CompletableFuture<Void>();
            ticks.add(() -> {
                try {
                    step.accept(player);
                    result.complete(null);
                } catch (RuntimeException failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        });
        factory = mockStatic(ItemStack.class);
        factory.when(() -> ItemStack.of(any(Material.class)))
                .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
        factory.when(() -> ItemStack.of(any(Material.class), anyInt())).thenAnswer(call -> {
            var target = stacks.stack(call.getArgument(0), call.getArgument(1), new HashMap<>());
            doAnswer(copy -> {
                var source = copy.getArgument(0, ItemStack.class);
                doReturn(source.getPersistentDataContainer()).when(target).getPersistentDataContainer();
                return null;
            }).when(target).copyDataFrom(any(), any());
            return target;
        });
        items = new FoliaItemService(catalog(new WandContent(directory.toString())));
        items.initialize(plugin);
        var storage = mock(FoliaStorageService.class);
        when(storage.available()).thenReturn(true);
        when(storage.bridge()).thenReturn(guard);
        migration = new WandMigration(items, players, execution, storage, mock(ILogger.class));
        migration.initialize(plugin);
    }

    @AfterEach
    void stop() {
        try (var ignored = factory) {
            migration.close();
            items.close();
        }
    }

    private ItemStack legacy(Object version) {
        return stacks.stack(Material.STICK, 37, new HashMap<>(Map.of(
                new NamespacedKey(plugin, "item/type"), DUSK_BELL_WAND.asString(),
                new NamespacedKey(plugin, "item/version"), version, marker, "原数据")));
    }

    @Test
    void loginAndAcquisitionOnlyReplaceMatchingOldStacksOnceInTheirActualSlots() {
        var old = legacy(1);
        slots[40] = old;
        slots[0] = stacks.stack(Material.STICK, 64, new HashMap<>());
        slots[1] = stacks.stack(Material.ECHO_SHARD, 6, new HashMap<>());
        slots[2] = legacy(2);
        slots[3] = legacy("1");
        slots[4] = items.create(DUSK_BELL_WAND, 64);
        slots[5] = legacy(1);
        slots[5].editPersistentDataContainer(data -> data.set(new NamespacedKey(plugin, "item/type"),
                PersistentDataType.STRING, "teaneko:other"));
        var previous = slots.clone();
        var join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(player);
        var slot = mock(PlayerInventorySlotChangeEvent.class);
        when(slot.getPlayer()).thenReturn(player);
        when(slot.getNewItemStack()).thenReturn(old);
        migration.joined(join);
        migration.acquired(slot);
        assertSame(old, slots[40]);
        ticks.remove().run();
        assertTrue(ticks.isEmpty());
        assertEquals(Optional.of(DUSK_BELL_WAND), items.keyOf(slots[40]));
        assertEquals(37, slots[40].getAmount());
        assertEquals("原数据", slots[40].getPersistentDataContainer().get(marker, PersistentDataType.STRING));
        for (int slotIndex = 0; slotIndex < 40; slotIndex++) {
            assertSame(previous[slotIndex], slots[slotIndex]);
        }
        migration.acquired(slot);
        ticks.remove().run();
        verify(inventory, times(1)).setItem(anyInt(), any());
    }

    @Test
    void movedReplacedOrRetiredHandsAreNeverOverwrittenFromAnEventSnapshot() {
        var old = legacy(1);
        slots[0] = old;
        var held = new PlayerItemHeldEvent(player, 1, 0);
        migration.selected(held);
        var other = stacks.stack(Material.STICK, 6, new HashMap<>());
        slots[0] = other;
        ticks.remove().run();
        assertSame(other, slots[0]);
        slots[40] = old;
        migration.swapped(new PlayerSwapHandItemsEvent(player, old, other));
        when(players.isOnline(ref)).thenReturn(false);
        ticks.remove().run();
        assertSame(old, slots[40]);
        verify(inventory, never()).setItem(anyInt(), any());
    }

    @Test
    void protectedDeliveryRejectsTheWriteThenSelectingAgainConvertsWithoutGivingAnotherItem() {
        var old = legacy(1);
        slots[0] = old;
        var held = new PlayerItemHeldEvent(player, 1, 0);
        when(guard.held(ref.uuid())).thenReturn(true, false);
        migration.selected(held);
        ticks.remove().run();
        assertSame(old, slots[0]);
        verify(inventory, never()).setItem(anyInt(), any());
        migration.selected(held);
        ticks.remove().run();
        assertEquals(Optional.of(DUSK_BELL_WAND), items.keyOf(slots[0]));
        assertEquals(37, slots[0].getAmount());
        verify(inventory, never()).addItem(any(ItemStack[].class));
    }

    @Test
    void differentReadbackPreservesTheLiveSlotAndStopsWithoutTouchingOtherStacks() {
        slots[0] = legacy(1);
        var second = legacy(1);
        slots[1] = second;
        var other = stacks.stack(Material.DIAMOND, 9, new HashMap<>());
        doAnswer(call -> {
            slots[0] = other;
            return null;
        }).when(inventory).setItem(eq(0), any());
        migration.selected(new PlayerItemHeldEvent(player, 1, 0));
        ticks.remove().run();
        assertSame(other, slots[0]);
        assertSame(second, slots[1]);
        verify(inventory, times(1)).setItem(anyInt(), any());
        verify(player).updateInventory();
    }
}
