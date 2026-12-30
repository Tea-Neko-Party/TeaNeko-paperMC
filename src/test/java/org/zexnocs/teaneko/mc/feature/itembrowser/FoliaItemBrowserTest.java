package org.zexnocs.teaneko.mc.feature.itembrowser;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.support.GenericApplicationContext;
import org.zexnocs.teaneko.core.scanner.ClassScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IClassScanner;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemCategory;
import org.zexnocs.teaneko.mc.core.item.api.FoliaItemModel;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuActionFixture;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.menu.IFoliaInventoryMenu;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.itembrowser.command.FoliaItemBrowserCommand;
import org.zexnocs.teaneko.mc.feature.itembrowser.command.FoliaRecipeBrowserCommand;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证浏览指令的权限与反馈，以及分类声明通过真实浏览器入口生成首屏时的按需渲染。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.0.0
 * @version MC-1.14.0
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
            var data = FoliaCommandFixture.data(FoliaItemBrowserCommand.class, actor);
            var result = command.open(data, List.of()).toCompletableFuture();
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
    void catalogsSharePublicCategoriesAndKeepPrivateModelsInPreviewOnly() throws Exception {
        FoliaMenuTypeFixture.initialize();
        try (var context = new GenericApplicationContext(); var factory = mockStatic(ItemStack.class)) {
            AutoConfigurationPackages.register(context, "org.zexnocs.teaneko.mc.feature");
            context.refresh();
            var scanner = new ClassScanner(context);
            var itemType = mock(ItemType.class);
            for (var category : scanner.getClassesWithAnnotation(FoliaItemCategory.class).values()) {
                doReturn(itemType).when(Registry.ITEM).get(category.icon().getKey());
            }
            // 两份分类快照通过同一物品标识关联，避免共用模型的物品被合并。
            Map<NamespacedKey, String> previews = new HashMap<>();
            Map<NamespacedKey, String> published = new HashMap<>();
            var models = scanner.getClassesWithAnnotation(FoliaItemModel.class).values();
            for (var model : models) {
                var key = new NamespacedKey("test", "item_" + previews.size());
                previews.put(key, model.category());
                if (!model.recipeCategory().isEmpty()) {
                    published.put(key, model.recipeCategory());
                }
            }
            var byCategory = models.stream().collect(Collectors.groupingBy(FoliaItemModel::recipeCategory,
                    Collectors.mapping(FoliaItemModel::value, Collectors.toSet())));
            var previewMachines = models.stream()
                    .filter(model -> model.category().equals("machines") || model.recipeCategory().equals("machines"))
                    .filter(model -> List.of(model.variants()).contains(model.value() + "/block"))
                    .map(FoliaItemModel::value).sorted().toList();
            var publicMachines = Set.of("planter", "collector", "silo", "workshop_hub", "grinder",
                    "extractor", "recycler", "transporter", "powered_planter", "auto_planter",
                    "smelter", "storage_interface");
            var machines = new HashSet<>(publicMachines);
            machines.addAll(List.of("seed_cabinet", "relay_post",
                    "power_furnace", "energy_box", "stone_generator", "press", "order_desk",
                    "assembler", "seedling_sorter"));
            assertEquals(machines.stream().map(id -> "teaneko:machines/" + id).sorted().toList(), previewMachines);
            assertEquals(publicMachines.stream().map(id -> "teaneko:machines/" + id).collect(Collectors.toSet()),
                    byCategory.get("machines"));
            var materials = Set.of("teaneko:machines/parts/paddle_wheel", "teaneko:machines/parts/reed",
                    "teaneko:machines/parts/bud_amber");
            assertEquals(materials, byCategory.get("materials"));
            var tools = Set.of("teaneko:tools/dusk_bell_wand", "teaneko:tools/wrench");
            assertEquals(tools, byCategory.get("tools"));
            var products = new HashSet<>(Set.of("teaneko:crops/cat_tail_ear", "teaneko:crops/night_dew",
                    "teaneko:crops/fire_ear", "teaneko:crops/bone_tuft", "teaneko:crops/gel_bead"));
            var seeds = new HashSet<>(Set.of("teaneko:crops/wheat_seedling", "teaneko:crops/dandelion_seedling",
                    "teaneko:crops/beetroot_seedling", "teaneko:crops/pumpkin_seedling", "teaneko:crops/melon_seedling",
                    "teaneko:crops/carrot_seedling", "teaneko:crops/potato_seedling", "teaneko:crops/night_moss",
                    "teaneko:crops/cat_tail", "teaneko:crops/fire_wheat", "teaneko:crops/bone_daisy",
                    "teaneko:crops/gel_flower"));
            var declarations = HybridFile.bundled().species();
            var newProducts = new HashSet<NamespacedKey>();
            for (var row : declarations.values()) {
                if (row.binding().kind().equals("standard")) {
                    seeds.add(row.model().asString());
                    var product = Objects.requireNonNull(row.binding().product());
                    if (product.kind().equals("paper")) {
                        products.add(Objects.requireNonNull(product.model()).asString());
                        newProducts.add(product.id());
                    }
                }
            }
            assertEquals(products, byCategory.get("products"));
            assertEquals(seeds, byCategory.get("seeds"));
            when(items.modelCategories()).thenReturn(Map.copyOf(previews));
            when(items.recipeCategories()).thenReturn(Map.copyOf(published));
            var stacks = new FoliaItemStackFixture();
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any(byte[].class)))
                    .thenAnswer(call -> stacks.restore(call.getArgument(0)));
            var window = new FoliaMenuActionFixture(mock(Player.class), player, UUID.randomUUID());
            int productCount = 5 + newProducts.size();
            int seedCount = declarations.size();
            when(menus.open(eq(player), eq(FoliaItemBrowser.PERMISSION), any())).thenAnswer(call -> {
                Supplier<? extends IFoliaInventoryMenu> layout = call.getArgument(2);
                assertCategories(window, layout.get(),
                        List.of("全部物品", "机器", "材料", "模型测试", "栽培插件", "产物", "种子", "农用物资", "工具"),
                        List.of(previews.size(), machines.size(), materials.size(), 1, 6,
                                productCount, seedCount, 3, tools.size()));
                return CompletableFuture.completedFuture(null);
            });
            when(menus.openForViewer(eq(player), eq(FoliaItemBrowser.RECIPE_PERMISSION), any())).thenAnswer(call -> {
                Function<Player, ? extends IFoliaInventoryMenu> layout = call.getArgument(2);
                assertCategories(window, layout.apply(window.player()),
                        List.of("全部物品", "机器", "材料", "栽培插件", "产物", "种子", "农用物资", "工具"),
                        List.of(published.size(), publicMachines.size(), materials.size(), 6,
                                productCount, seedCount, 3, tools.size()));
                return CompletableFuture.completedFuture(null);
            });
            var browser = new FoliaItemBrowser(items, scanner, menus, mock());
            try {
                browser.initialize(plugin);
                browser.open(player).toCompletableFuture().get(1, TimeUnit.SECONDS);
                browser.openRecipes(player).toCompletableFuture().get(1, TimeUnit.SECONDS);
                verify(items, never()).create(any(), anyInt());
            } finally {
                browser.close();
            }
        }
    }

    /** 核对首页的真实图标、顺序和可见物品数量，末行另有页码。 */
    private static void assertCategories(FoliaMenuActionFixture window, IFoliaInventoryMenu layout,
                                         List<String> names, List<Integer> counts) {
        var buttons = layout.buttons();
        assertEquals(names.size() + 1, buttons.size());
        for (int slot = 0; slot < names.size(); slot++) {
            var meta = window.icon(buttons, slot).getItemMeta();
            assertEquals(Component.text(names.get(slot), NamedTextColor.GOLD), meta.itemName());
            assertEquals(List.of(Component.text("共 " + counts.get(slot) + " 种物品", NamedTextColor.GRAY)), meta.lore());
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
        var categories = FoliaBrowserCategory.collect(Map.of(), Map.of(), "全部物品");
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
        var data = FoliaCommandFixture.data(FoliaItemBrowserCommand.class, actor);
        when(actor.sendMessage(anyString())).thenReturn(CompletableFuture.completedFuture(null));
        command.open(data, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.open(data, List.of("多余参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage(contains("游戏内管理员"));
        verify(actor).sendMessage(contains("用法"));
        verifyNoInteractions(browser);
        when(actor.player()).thenReturn(Optional.of(player));
        when(browser.open(player)).thenReturn(CompletableFuture.failedStage(new SecurityException("已撤权")));
        command.open(data, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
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
        var data = FoliaCommandFixture.data(FoliaRecipeBrowserCommand.class, actor);
        when(actor.sendMessage(anyString())).thenReturn(CompletableFuture.completedFuture(null));
        command.open(data, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.open(data, List.of("多余参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage(contains("游戏内打开"));
        verify(actor).sendMessage(contains("用法：/recipes"));
        verifyNoInteractions(browser);
        when(actor.player()).thenReturn(Optional.of(player));
        var opened = new CompletableFuture<Void>();
        when(browser.openRecipes(player)).thenReturn(opened)
                .thenReturn(CompletableFuture.failedStage(new SecurityException("已撤权")));
        var result = command.open(data, List.of()).toCompletableFuture();
        assertFalse(result.isDone());
        opened.complete(null);
        result.get(1, TimeUnit.SECONDS);
        command.open(data, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(actor).sendMessage(contains("没有查看配方图鉴的权限"));
        verify(browser, never()).open(any());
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
