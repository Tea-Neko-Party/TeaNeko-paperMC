package org.zexnocs.teaneko.mc.feature.itembrowser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.feature.itembrowser.command.FoliaItemBrowserCommand;
import org.zexnocs.teaneko.mc.feature.itembrowser.command.FoliaRecipeBrowserCommand;

import java.io.File;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证浏览指令的权限与反馈，以及分类声明通过真实浏览器入口生成首屏时的按需渲染。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
class FoliaItemBrowserTest {
    private final IFoliaItemRegistry items = mock(IFoliaItemRegistry.class);
    private final IClassScanner classes = mock(IClassScanner.class);
    private final FoliaMenuService menus = FoliaMenuActionFixture.menus();
    private final FoliaOnlinePlayerRef player = new FoliaOnlinePlayerRef(UUID.randomUUID(), "管理员");
    private final FoliaCommandActor actor = mock(FoliaCommandActor.class);
    private final JavaPlugin plugin = mock(JavaPlugin.class);

    @BeforeEach
    void prepare(@TempDir File folder) {
        when(plugin.getDataFolder()).thenReturn(folder);
    }

    @Test
    void opensWithVanillaAndTexturedIconsAndKeepsUnknownCategoriesVisible() throws Exception {
        var vanilla = category("materials", "材料", "");
        var custom = category("machines", "机器", "icons:category/machine");
        when(classes.getClassesWithAnnotation(FoliaItemCategory.class))
                .thenReturn(Map.of(FoliaItemBrowserTest.class, vanilla, FoliaItemBrowser.class, custom));
        when(items.modelCategories()).thenReturn(Map.of(
                new NamespacedKey("test", "a"), "materials",
                new NamespacedKey("test", "b"), "machines",
                new NamespacedKey("test", "c"), "未登记"));
        when(actor.player()).thenReturn(Optional.of(player));
        var opened = new CompletableFuture<Void>();
        when(menus.open(eq(player), eq(FoliaItemBrowser.PERMISSION), any())).thenAnswer(call -> {
            Supplier<? extends IFoliaInventoryMenu> layout = call.getArgument(2);
            assertEquals(5, layout.get().buttons().size());
            return opened;
        });
        Map<Material, ItemMeta> metadata = new HashMap<>();
        var browser = new FoliaItemBrowser(items, classes, menus, mock(FoliaRecipeService.class));
        try (var stacks = mockStatic(ItemStack.class)) {
            stacks.when(() -> ItemStack.of(any(Material.class))).thenAnswer(call -> {
                var icon = mock(ItemStack.class);
                var meta = mock(ItemMeta.class);
                metadata.put(call.getArgument(0), meta);
                when(icon.serializeAsBytes()).thenReturn(new byte[]{1});
                when(icon.editMeta(any())).thenAnswer(edit -> {
                    Consumer<ItemMeta> editor = edit.getArgument(0);
                    editor.accept(meta);
                    return true;
                });
                return icon;
            });
            browser.initialize(plugin);
            assertTrue(metadata.isEmpty());
            var command = new FoliaItemBrowserCommand(browser);
            var result = command.open(data(), List.of()).toCompletableFuture();
            assertFalse(result.isDone());
            opened.complete(null);
            result.get(1, TimeUnit.SECONDS);
            verify(metadata.get(Material.CHEST)).itemName(Component.text("全部物品", NamedTextColor.GOLD));
            verify(metadata.get(Material.STONE)).itemName(Component.text("未登记", NamedTextColor.GOLD));
            verify(metadata.get(vanilla.icon())).itemName(Component.text("材料", NamedTextColor.GOLD));
            verify(metadata.get(vanilla.icon()), never()).setItemModel(any());
            verify(metadata.get(custom.icon())).setItemModel(new NamespacedKey("icons", "category/machine"));
            verify(items, never()).create(any(), anyInt());
        } finally {
            browser.close();
        }
    }

    @Test
    void rejectsConflictingIconsAndAllowsExplicitRetry() {
        var first = category("same", "材料", "");
        var second = category("same", "工具", "");
        when(classes.getClassesWithAnnotation(FoliaItemCategory.class))
                .thenReturn(Map.of(FoliaItemBrowserTest.class, first, FoliaItemBrowser.class, second))
                .thenReturn(Map.of(FoliaItemBrowserTest.class, first));
        var browser = new FoliaItemBrowser(items, classes, menus, mock(FoliaRecipeService.class));
        try {
            assertThrows(IllegalArgumentException.class, () -> browser.initialize(plugin));
            browser.initialize(plugin);
        } finally {
            browser.close();
        }
    }

    @Test
    void emptyRegistryStillHasTheAllItemsEntry() {
        var categories = FoliaBrowserCategory.collect(Map.of(), Map.of(), text -> text);
        assertEquals(1, categories.size());
        assertEquals("全部物品", categories.getFirst().name());
        assertTrue(categories.getFirst().keys().isEmpty());
    }

    @Test
    void commandDefaultsToOpAndCompletesConsoleUsageAndRevocationFeedback() throws Exception {
        var metadata = FoliaItemBrowserCommand.class.getAnnotation(TeaNekoMCCommand.class);
        assertEquals(TeaNekoMCCommand.PermissionDefault.OP, metadata.permissionDefault());
        assertEquals(FoliaItemBrowser.PERMISSION, metadata.permission());
        assertEquals(1, metadata.actions().length);
        assertEquals(FoliaItemBrowser.GIVE_PERMISSION, metadata.actions()[0].value());
        assertEquals(TeaNekoMCCommand.PermissionDefault.OP, metadata.actions()[0].permissionDefault());
        var browser = mock(FoliaItemBrowser.class);
        var command = new FoliaItemBrowserCommand(browser);
        when(actor.sendMessage(anyString())).thenReturn(CompletableFuture.completedFuture(null));
        command.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.open(data(), List.of("多余参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage(contains("游戏内管理员"));
        verify(actor).sendMessage(contains("用法"));
        verifyNoInteractions(browser);
        when(actor.player()).thenReturn(Optional.of(player));
        when(browser.open(player)).thenReturn(CompletableFuture.failedStage(new SecurityException("已撤权")));
        command.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage(contains("没有浏览"));
    }

    @Test
    void recipeCommandOpensOnlyThePlayerViewAndAwaitsAllFeedback() throws Exception {
        var metadata = FoliaRecipeBrowserCommand.class.getAnnotation(TeaNekoMCCommand.class);
        assertEquals(TeaNekoMCCommand.PermissionDefault.TRUE, metadata.permissionDefault());
        assertEquals(FoliaItemBrowser.RECIPE_PERMISSION, metadata.permission());
        assertEquals(0, metadata.actions().length);
        var browser = mock(FoliaItemBrowser.class);
        var command = new FoliaRecipeBrowserCommand(browser);
        when(actor.sendMessage(anyString())).thenReturn(CompletableFuture.completedFuture(null));
        command.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.open(data(), List.of("多余参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage(contains("游戏内打开"));
        verify(actor).sendMessage(contains("用法：/recipes"));
        verifyNoInteractions(browser);
        when(actor.player()).thenReturn(Optional.of(player));
        var opened = new CompletableFuture<Void>();
        when(browser.openRecipes(player)).thenReturn(opened)
                .thenReturn(CompletableFuture.failedStage(new SecurityException("已撤权")));
        var result = command.open(data(), List.of()).toCompletableFuture();
        assertFalse(result.isDone());
        opened.complete(null);
        result.get(1, TimeUnit.SECONDS);
        command.open(data(), List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage(contains("没有查看配方图鉴的权限"));
        verify(browser, never()).open(any());
    }

    private CommandData<FoliaCommandContext> data() {
        var context = mock(FoliaCommandContext.class);
        when(context.actor()).thenReturn(actor);
        return CommandData.<FoliaCommandContext>builder().rawData(context).build();
    }

    /** 独立测试中没有服务端材料注册表，用可存放的材料替身执行图标校验。 */
    private static FoliaItemCategory category(String id, String name, String model) {
        var material = mock(Material.class);
        when(material.isItem()).thenReturn(true);
        var declaration = mock(FoliaItemCategory.class);
        when(declaration.value()).thenReturn(id);
        when(declaration.name()).thenReturn(name);
        when(declaration.icon()).thenReturn(material);
        when(declaration.model()).thenReturn(model);
        return declaration;
    }
}
