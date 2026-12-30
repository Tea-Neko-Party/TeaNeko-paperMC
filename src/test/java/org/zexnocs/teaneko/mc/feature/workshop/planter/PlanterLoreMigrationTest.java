package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.IFoliaStorageBridge;

import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

import static net.kyori.adventure.text.Component.text;
import static net.kyori.adventure.text.format.NamedTextColor.GRAY;
import static net.kyori.adventure.text.format.NamedTextColor.WHITE;
import static net.kyori.adventure.text.format.TextDecoration.ITALIC;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterContent.AUTO;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterContent.POWERED;

/**
 * 用旧服正式背包的两行组件验证原槽更新。覆盖跨窗口入包、交付占用、退服与原槽被换走。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
class PlanterLoreMigrationTest extends PlanterTestFixture {
    private final FoliaOnlinePlayerRef ref = new FoliaOnlinePlayerRef(UUID.randomUUID(), "测试", UUID.randomUUID());
    private final FoliaPlayerDirectory players = mock();
    private final Player player = mock();
    private final PlayerInventory inventory = mock();
    private final ItemStack[] slots = new ItemStack[41];
    private final IFoliaStorageBridge bridge = mock();
    private final FoliaStorageService storage = mock();
    private final ArrayDeque<Runnable> ticks = new ArrayDeque<>();
    private final PlayerJoinEvent join = mock();
    private final PlayerInventorySlotChangeEvent acquired = mock();
    private PlanterLoreMigration migration;

    @BeforeEach
    void start() {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        when(player.getUniqueId()).thenReturn(ref.uuid());
        when(player.isValid()).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getSize()).thenReturn(slots.length);
        when(inventory.getItem(anyInt())).thenAnswer(call -> slots[call.getArgument(0, Integer.class)]);
        doAnswer(call -> {
            slots[call.getArgument(0, Integer.class)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), any());
        when(join.getPlayer()).thenReturn(player);
        when(acquired.getPlayer()).thenReturn(player);
        when(players.referenceOf(player)).thenReturn(ref);
        when(players.isOnline(ref)).thenReturn(true);
        when(storage.available()).thenReturn(true);
        when(storage.bridge()).thenReturn(bridge);
        var execution = mock(FoliaExecutionService.class);
        when(execution.runForPlayerLater(eq(ref), anyLong(), any())).thenAnswer(call -> {
            Consumer<Player> run = call.getArgument(2);
            var done = new CompletableFuture<Void>();
            ticks.add(() -> {
                try {
                    run.accept(player);
                    done.complete(null);
                } catch (RuntimeException failure) {
                    done.completeExceptionally(failure);
                    throw failure;
                }
            });
            return done;
        });
        migration = new PlanterLoreMigration(items, players, execution, storage, mock(ILogger.class));
        migration.initialize(plugin);
    }

    @AfterEach
    void closeMigration() {
        migration.close();
    }

    private ItemStack old(NamespacedKey key, int amount) {
        var stack = items.create(key, amount);
        String story = key.equals(POWERED) ? "拨轮和簧片都换了新的，穗刷还是老伙计。" : "补剂瓶旁的控制板上，嵌着一小块石英。";
        stack.editMeta(meta -> meta.lore(List.of(text(story, GRAY).decoration(ITALIC, false),
                text("可放置，用扳手右键拆回。功能暂未开放。", WHITE).decoration(ITALIC, false))));
        return stack;
    }

    @Test
    void bothTiersKeepTheirOriginalSlotCountCustomNameAndExtraDataAcrossLogins() {
        var marker = new NamespacedKey("other", "owner");
        var original = old(POWERED, 37);
        original.editMeta(meta -> meta.displayName(text("我的温室")));
        original.editPersistentDataContainer(pdc -> pdc.set(marker, PersistentDataType.STRING, "原数据"));
        slots[3] = original;
        slots[40] = old(AUTO, 1);
        when(acquired.getNewItemStack()).thenReturn(original);
        migration.joined(join);
        migration.acquired(acquired);
        assertSame(original, slots[3]);
        ticks.remove().run();
        assertTrue(ticks.isEmpty());
        assertEquals(37, slots[3].getAmount());
        assertEquals(items.create(POWERED, 1).getItemMeta().lore(), slots[3].getItemMeta().lore());
        var reverted = slots[3].clone();
        reverted.editMeta(meta -> meta.lore(original.getItemMeta().lore()));
        assertTrue(original.isSimilar(reverted));
        assertEquals(text("我的温室"), slots[3].getItemMeta().displayName());
        assertEquals("原数据", slots[3].getPersistentDataContainer().get(marker, PersistentDataType.STRING));
        assertTrue(items.create(AUTO, 1).isSimilar(slots[40]));
        assertEquals(1, slots[40].getAmount());
        migration.joined(join);
        ticks.remove().run();
        verify(inventory, times(2)).setItem(anyInt(), any());
        verify(inventory, never()).addItem(any(ItemStack[].class));
    }

    @Test
    void similarTextAloneCannotClaimPersonalizedOrInvalidItems() {
        slots[0] = old(POWERED, 1);
        var original = slots[0].getItemMeta().lore();
        slots[0].editMeta(meta -> meta.lore(List.of(original.getFirst(), original.getLast(), text("私人说明"))));
        slots[1] = old(POWERED, 1);
        slots[1].editMeta(meta -> meta.lore(List.of(text("自定义故事"), original.getLast())));
        slots[2] = old(POWERED, 1);
        slots[2].editMeta(meta -> meta.lore(List.of(original.getFirst(), original.getLast().decoration(ITALIC, true))));
        slots[3] = old(POWERED, 1);
        slots[3].editMeta(meta -> meta.setItemModel(new NamespacedKey("other", "skin")));
        slots[4] = old(POWERED, 1);
        slots[4].editPersistentDataContainer(data -> data.set(new NamespacedKey("teanekomc", "item/version"),
                PersistentDataType.INTEGER, 2));
        slots[5] = old(POWERED, 1);
        slots[5].editMeta(meta -> meta.itemName(text("私有名称")));
        slots[6] = ItemStack.of(Material.GLASS);
        slots[6].editMeta(meta -> meta.lore(original));
        slots[7] = items.create(PlanterContent.PLANTER, 1);
        slots[7].editMeta(meta -> meta.lore(original));
        migration.joined(join);
        ticks.remove().run();
        verify(inventory, never()).setItem(anyInt(), any());
    }

    @Test
    void onlyLiveInventoryMayChangeAfterDeliveryReleasesThePlayer() {
        var original = old(AUTO, 4);
        var unrelated = ItemStack.of(Material.STONE);
        slots[0] = unrelated;
        slots[14] = original;
        when(acquired.getNewItemStack()).thenReturn(original);
        when(bridge.held(ref.uuid())).thenReturn(true, false);
        migration.acquired(acquired);
        ticks.remove().run();
        assertSame(original, slots[14]);
        migration.acquired(acquired);
        ticks.remove().run();
        assertSame(unrelated, slots[0]);
        assertTrue(items.create(AUTO, 1).isSimilar(slots[14]));
        assertEquals(4, slots[14].getAmount());
        verify(inventory, times(1)).setItem(anyInt(), any());
        verify(inventory, never()).addItem(any(ItemStack[].class));
    }

    @Test
    void unavailableBridgeAndRefusedWriteNeverGiveAnotherStackOrRetry() {
        var first = old(POWERED, 3);
        var second = old(AUTO, 2);
        slots[4] = first;
        slots[7] = second;
        migration.joined(join);
        when(storage.available()).thenReturn(false);
        ticks.remove().run();
        verify(inventory, never()).setItem(anyInt(), any());

        when(storage.available()).thenReturn(true);
        doNothing().when(inventory).setItem(eq(4), any());
        migration.joined(join);
        ticks.remove().run();
        assertSame(first, slots[4]);
        assertSame(second, slots[7]);
        verify(inventory, times(1)).setItem(anyInt(), any());
        verify(inventory, never()).addItem(any(ItemStack[].class));
        verify(player).updateInventory();
        assertTrue(ticks.isEmpty());
    }

    @Test
    void replacingTheSlotOrInvalidatingTheConnectionNeverRestoresTheOldStack() {
        var original = old(POWERED, 7);
        slots[0] = original;
        var changed = ItemStack.of(Material.GLASS, 4);
        when(bridge.held(ref.uuid())).thenAnswer(call -> {
            slots[0] = changed;
            return false;
        });
        migration.joined(join);
        ticks.remove().run();
        assertSame(changed, slots[0]);
        slots[0] = original;
        when(players.isOnline(ref)).thenReturn(false);
        migration.joined(join);
        ticks.remove().run();
        when(players.isOnline(ref)).thenReturn(true);
        migration.joined(join);
        migration.close();
        ticks.remove().run();
        verify(inventory, never()).setItem(anyInt(), any());
    }
}
