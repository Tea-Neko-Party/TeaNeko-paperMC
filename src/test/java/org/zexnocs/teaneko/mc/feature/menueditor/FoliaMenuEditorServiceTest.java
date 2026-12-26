package org.zexnocs.teaneko.mc.feature.menueditor;

import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplate;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 经由公开编辑入口、库存事件和保存边界验证物品副本、授权及草稿生命周期。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class FoliaMenuEditorServiceTest {
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaMenuTemplateService templates = mock(FoliaMenuTemplateService.class);
    private FoliaMenuEditorService editor;
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "管理员");
    private final AtomicReference<Inventory> displayed = new AtomicReference<>(mock(Inventory.class));
    private final AtomicReference<FoliaMenuTemplate> saved = new AtomicReference<>();
    private final AtomicReference<Throwable> dispatchFailure = new AtomicReference<>();
    private final ArrayDeque<Runnable> entityTasks = new ArrayDeque<>();
    private MockedStatic<Bukkit> bukkit;
    private MockedStatic<ItemStack> items;

    @BeforeEach
    void prepare(@TempDir Path directory) throws IOException {
        var language = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("menu-editor.json");
        Files.writeString(language, """
                {"editor.teaneko.failed":"请查询日志。","editor.teaneko.selected":"已选第 {slot} 格。"}
                """);
        editor = new FoliaMenuEditorService(execution, templates, directory.toString());
        when(player.getUniqueId()).thenReturn(reference.uuid());
        when(player.hasPermission(FoliaMenuEditorService.PERMISSION)).thenReturn(true);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenAnswer(ignored -> displayed.get());
        when(player.getOpenInventory()).thenReturn(view);
        when(player.openInventory(any(Inventory.class))).thenAnswer(call -> {
            closeDisplayed();
            displayed.set(call.getArgument(0));
            return view;
        });
        doAnswer(call -> {
            closeDisplayed();
            displayed.set(mock(Inventory.class));
            return null;
        }).when(player).closeInventory();
        when(execution.supplyForPlayer(eq(reference), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            var result = new CompletableFuture<Object>();
            entityTasks.add(() -> {
                try {
                    result.complete(action.apply(player));
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        });
        when(execution.runForPlayer(eq(reference), any())).thenAnswer(call -> {
            Throwable dispatchError = dispatchFailure.getAndSet(null);
            if (dispatchError != null) {
                return CompletableFuture.failedFuture(dispatchError);
            }
            Consumer<Player> action = call.getArgument(1);
            var result = new CompletableFuture<Void>();
            entityTasks.add(() -> {
                try {
                    action.accept(player);
                    result.complete(null);
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        });
        bukkit = mockStatic(Bukkit.class);
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), any(Component.class)))
                .thenAnswer(call -> {
                    Inventory inventory = mock(Inventory.class);
                    when(inventory.getHolder(false)).thenReturn(call.getArgument(0));
                    when(inventory.getSize()).thenReturn(call.getArgument(1));
                    return inventory;
                });
        items = mockStatic(ItemStack.class);
        items.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                .thenAnswer(call -> mock(ItemStack.class));
        when(templates.find(anyString())).thenReturn(Optional.empty());
        when(templates.save(any(), nullable(FoliaMenuTemplate.class))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return CompletableFuture.completedFuture(null);
        });
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var manager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(server.getPluginManager()).thenReturn(manager);
        editor.initialize(plugin);
    }

    @AfterEach
    void release() {
        editor.close();
        drain();
        items.close();
        bukkit.close();
    }

    @Test
    void copiesCompleteIconsWithoutMovingPlayerItemsAndSavesAfterClosing() throws Exception {
        await(editor.create(reference, "example", 1));
        ItemStack original = mock(ItemStack.class);
        byte[] completeData = {8, 4, 2, 7};
        when(original.serializeAsBytes()).thenReturn(completeData);
        var selection = click(displayed.get(), ClickType.LEFT, 3, null, null);
        editor.onClick(selection);
        drain();
        var inventoryCopy = click(displayed.get(), ClickType.LEFT, 11, null, original);
        editor.onClick(inventoryCopy);
        drain();
        var cursorCopy = click(displayed.get(), ClickType.LEFT, 5, original, null);
        editor.onClick(cursorCopy);
        drain();
        for (var event : List.of(selection, inventoryCopy, cursorCopy)) {
            verify(event).setCancelled(true);
        }
        verify(player).sendMessage("已选第 6 格。");
        player.closeInventory();
        await(editor.setName(reference, "<gold>图标"));
        await(editor.setLore(reference, List.of("第一行", "第二行")));
        await(editor.save(reference));
        assertEquals(Base64.getEncoder().encodeToString(completeData), saved.get().slots().get(3).data());
        assertEquals(saved.get().slots().get(3).data(), saved.get().slots().get(5).data());
        assertEquals("<gold>图标", saved.get().slots().get(5).name());
        assertEquals(List.of("第一行", "第二行"), saved.get().slots().get(5).lore());
        verify(original, never()).setAmount(anyInt());
        verify(original, never()).setItemMeta(any());
        verify(player, never()).setItemOnCursor(any());
        verify(player, never()).getInventory();
        await(editor.reopen(reference));
        assertEquals(9, displayed.get().getSize());
    }

    @Test
    void deniesEveryVanillaTransferAndDelayedEditsAfterPermissionRevocation() throws Exception {
        await(editor.create(reference, "example", 1));
        Inventory inventory = displayed.get();
        ItemStack original = mock(ItemStack.class);
        when(original.serializeAsBytes()).thenReturn(new byte[]{1});
        for (ClickType click : List.of(ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT, ClickType.NUMBER_KEY,
                ClickType.DOUBLE_CLICK, ClickType.SWAP_OFFHAND, ClickType.DROP, ClickType.CONTROL_DROP)) {
            var event = click(inventory, click, 0, original, original);
            editor.onClick(event);
            verify(event).setCancelled(true);
        }
        var drag = mock(InventoryDragEvent.class);
        var view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(inventory);
        when(drag.getView()).thenReturn(view);
        editor.onDrag(drag);
        verify(drag).setCancelled(true);
        assertTrue(entityTasks.isEmpty());
        editor.onClick(click(inventory, ClickType.LEFT, 0, original, null));
        var saving = editor.save(reference).toCompletableFuture();
        when(player.hasPermission(FoliaMenuEditorService.PERMISSION)).thenReturn(false);
        drain();
        assertThrows(ExecutionException.class, () -> saving.get(1, TimeUnit.SECONDS));
        verify(templates, never()).save(any(), any());
        when(player.hasPermission(FoliaMenuEditorService.PERMISSION)).thenReturn(true);
        await(editor.save(reference));
        assertTrue(saved.get().slots().isEmpty());
    }

    @Test
    void keepsExpectedSnapshotAcrossFailedSaveAndBlocksChangesDuringWrite() throws Exception {
        var original = new FoliaMenuTemplate("example", "原题", 1, Map.of());
        when(templates.find("example")).thenReturn(Optional.of(original));
        await(editor.edit(reference, "example"));
        await(editor.setTitle(reference, "新题"));
        var writing = new CompletableFuture<Void>();
        when(templates.save(any(), eq(original))).thenReturn(writing);
        var save = editor.save(reference).toCompletableFuture();
        drain();
        assertFalse(save.isDone());
        var edit = editor.setTitle(reference, "不应写入").toCompletableFuture();
        drain();
        var rejected = assertThrows(ExecutionException.class, () -> edit.get(1, TimeUnit.SECONDS));
        assertEquals("菜单模板正在保存，请等待本次保存结束。", editor.feedback(rejected.getCause()));
        writing.completeExceptionally(new IllegalStateException("模板已经被外部修改。"));
        drain();
        assertThrows(ExecutionException.class, () -> save.get(1, TimeUnit.SECONDS));
        when(templates.save(any(), eq(original))).thenAnswer(call -> {
            saved.set(call.getArgument(0));
            return CompletableFuture.completedFuture(null);
        });
        await(editor.save(reference));
        assertEquals("新题", saved.get().title());
        FoliaMenuTemplate firstSaved = saved.get();
        await(editor.setTitle(reference, "再编辑"));
        await(editor.save(reference));
        verify(templates).save(argThat(template -> template.title().equals("再编辑")), eq(firstSaved));
    }

    @Test
    void failedIconCaptureDoesNotExposeSerializationErrors() throws Exception {
        await(editor.create(reference, "example", 1));
        var original = mock(ItemStack.class);
        when(original.serializeAsBytes()).thenThrow(new IllegalStateException("内部序列化详情"));
        editor.onClick(click(displayed.get(), ClickType.LEFT, 10, null, original));
        drain();
        verify(player).sendMessage("请查询日志。");
        verify(player, never()).sendMessage(contains("内部序列化详情"));
    }

    @Test
    void recoversDraftVersionWhenPostSaveEntityDispatchFails() throws Exception {
        await(editor.create(reference, "example", 1));
        dispatchFailure.set(new IllegalStateException("实体调度暂时失败。"));
        var firstSave = editor.save(reference).toCompletableFuture();
        drain();
        assertThrows(ExecutionException.class, () -> firstSave.get(1, TimeUnit.SECONDS));
        FoliaMenuTemplate persisted = saved.get();
        assertNotNull(persisted);
        await(editor.setTitle(reference, "恢复后标题"));
        await(editor.save(reference));
        verify(templates).save(argThat(template -> template.title().equals("恢复后标题")), eq(persisted));
    }

    @Test
    void quittingAndShutdownFinishPendingOpensWithoutCreatingWindows() {
        var opening = editor.create(reference, "example", 1).toCompletableFuture();
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(player);
        editor.onQuit(quit);
        assertTrue(opening.isCompletedExceptionally());
        drain();
        verify(player, never()).openInventory(any(Inventory.class));
        var another = editor.create(reference, "other", 1).toCompletableFuture();
        editor.close();
        assertTrue(another.isCompletedExceptionally());
        drain();
        verify(player, never()).openInventory(any(Inventory.class));
    }

    @Test
    void closingWindowsRetainProtectionAndRejectNewOperations() throws Exception {
        await(editor.create(reference, "example", 1));
        Inventory inventory = displayed.get();
        var closing = editor.closeAll().toCompletableFuture();
        assertFalse(closing.isDone());
        var event = click(inventory, ClickType.LEFT, 0, null, null);
        editor.onClick(event);
        verify(event).setCancelled(true);
        assertThrows(ExecutionException.class,
                () -> editor.reopen(reference).toCompletableFuture().get(1, TimeUnit.SECONDS));
        drain();
        closing.get(1, TimeUnit.SECONDS);
        verify(player).closeInventory();
    }

    private InventoryClickEvent click(Inventory inventory, ClickType type, int slot,
                                       @Nullable ItemStack cursor, @Nullable ItemStack current) {
        var event = mock(InventoryClickEvent.class);
        var view = mock(InventoryView.class);
        int slotCount = inventory.getSize() + 36;
        when(view.getTopInventory()).thenReturn(inventory);
        when(view.countSlots()).thenReturn(slotCount);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getClick()).thenReturn(type);
        when(event.getRawSlot()).thenReturn(slot);
        when(event.getCursor()).thenReturn(cursor);
        when(event.getCurrentItem()).thenReturn(current);
        return event;
    }

    private void closeDisplayed() {
        var event = mock(InventoryCloseEvent.class);
        when(event.getInventory()).thenReturn(displayed.get());
        when(event.getPlayer()).thenReturn(player);
        editor.onClosed(event);
    }

    private void await(CompletionStage<Void> stage) throws Exception {
        drain();
        stage.toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    private void drain() {
        int remaining = 100;
        while (!entityTasks.isEmpty()) {
            assertTrue(remaining-- > 0, "实体回调未能在有界次数内结束。");
            entityTasks.removeFirst().run();
        }
    }
}
