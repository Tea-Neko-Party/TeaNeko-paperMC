package org.zexnocs.teaneko.mc.core.content;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.SpringBeanGraph;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.scanner.BeanScanner;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockViews;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockViewProvider;
import org.zexnocs.teaneko.mc.core.block.interfaces.IFoliaBlockDeclarations;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.initializer.FoliaInitializerLifecycle;
import org.zexnocs.teaneko.mc.core.initializer.TeaNekoInitializerScanner;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.item.interfaces.IFoliaItemDeclarations;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;
import org.zexnocs.teaneko.mc.core.recipe.interfaces.IFoliaRecipeDeclarations;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;
import org.zexnocs.teaneko.mc.core.render.api.FoliaBlockView;

import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证模块与独立定义的完整收集、配方延迟创建和真实 Spring 构造依赖。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class FoliaContentCatalogTest {
    private static final NamespacedKey MODULE = new NamespacedKey("test", "module");
    private static final NamespacedKey ITEM = new NamespacedKey("test", "item");

    @Test
    void mergesModuleAndStandaloneDeclarationsWithoutRunningRecipeFactories() {
        var module = mock(IFoliaContentModule.class);
        var standaloneItem = mock(IFoliaItemDefinition.class);
        var contributedItem = mock(IFoliaItemDefinition.class);
        var standaloneBlock = mock(IFoliaBlockDefinition.class);
        var contributedBlock = mock(IFoliaBlockDefinition.class);
        var standaloneRecipes = mock(IFoliaRecipeProvider.class);
        var contributedItems = new ArrayList<>(List.of(contributedItem));
        when(module.key()).thenReturn(MODULE);
        when(module.items()).thenReturn(contributedItems);
        when(module.blocks()).thenReturn(List.of(contributedBlock));
        var catalog = FoliaContentTestFixture.catalog(module, standaloneItem, standaloneBlock, standaloneRecipes);
        try {
            assertEquals(List.of(standaloneItem, contributedItem), catalog.itemDefinitions());
            assertEquals(List.of(standaloneBlock, contributedBlock), catalog.blockDefinitions());
            assertEquals(Set.of(MODULE), catalog.moduleKeys());
            assertEquals(2, catalog.recipeProviders().size());
            contributedItems.clear();
            assertEquals(2, catalog.itemDefinitions().size());
            assertThrows(UnsupportedOperationException.class, () -> catalog.itemDefinitions().clear());
            assertThrows(UnsupportedOperationException.class, () -> catalog.blockDefinitions().clear());
            assertThrows(UnsupportedOperationException.class, () -> catalog.recipeProviders().clear());
            assertThrows(UnsupportedOperationException.class, () -> catalog.moduleKeys().clear());
            verify(module).items();
            verify(module).blocks();
            verify(module, never()).recipes(any());
            verifyNoInteractions(standaloneRecipes);

            var items = mock(FoliaItemService.class);
            catalog.recipeProviders().forEach(provider -> provider.recipes(items));
            verify(module).recipes(items);
            verify(standaloneRecipes).recipes(items);
        } finally {
            catalog.close();
        }
    }

    @Test
    void moduleCannotReenterCollectionOrRepublishAfterClosingItsCatalog() {
        var module = mock(IFoliaContentModule.class, CALLS_REAL_METHODS);
        when(module.key()).thenReturn(MODULE);
        var loader = FoliaContentTestFixture.loader(module);
        var plugin = mock(JavaPlugin.class);
        var calls = new AtomicInteger();
        doAnswer(invocation -> {
            if (calls.incrementAndGet() == 1) {
                assertThrows(IllegalStateException.class, () -> loader.initialize(plugin));
                loader.close();
            }
            return List.of();
        }).when(module).items();
        try {
            assertThrows(IllegalStateException.class, () -> loader.initialize(plugin));
            assertThrows(IllegalStateException.class, loader.publication()::moduleKeys);
            assertEquals(1, calls.get());
            loader.initialize(plugin);
            assertEquals(Set.of(MODULE), loader.publication().moduleKeys());
        } finally {
            loader.close();
        }
    }

    @Test
    void duplicateModuleIdsNeverPublishPartialDeclarations() {
        var first = mock(IFoliaContentModule.class, CALLS_REAL_METHODS);
        var second = mock(IFoliaContentModule.class, CALLS_REAL_METHODS);
        when(first.key()).thenReturn(MODULE);
        when(second.key()).thenReturn(MODULE);
        var loader = FoliaContentTestFixture.loader(first, second);
        var catalog = loader.publication();
        try {
            assertThrows(IllegalStateException.class, () -> loader.initialize(mock(JavaPlugin.class)));
            assertThrows(IllegalStateException.class, catalog::itemDefinitions);
            assertThrows(IllegalStateException.class, catalog::blockDefinitions);
            assertThrows(IllegalStateException.class, catalog::recipeProviders);
            assertThrows(IllegalStateException.class, catalog::moduleKeys);
        } finally {
            loader.close();
        }
    }

    @Test
    void declarationFailureCanBeCorrectedBeforeExplicitReinitialization() {
        var module = mock(IFoliaContentModule.class, CALLS_REAL_METHODS);
        when(module.key()).thenReturn(MODULE);
        when(module.items()).thenThrow(new IllegalStateException("读取模块声明失败。"));
        var loader = FoliaContentTestFixture.loader(module);
        var catalog = loader.publication();
        try {
            assertThrows(IllegalStateException.class, () -> loader.initialize(mock(JavaPlugin.class)));
            assertThrows(IllegalStateException.class, catalog::moduleKeys);
            doReturn(List.of()).when(module).items();
            loader.initialize(mock(JavaPlugin.class));
            assertEquals(Set.of(MODULE), catalog.moduleKeys());
        } finally {
            loader.close();
        }
    }

    @Test
    void rejectsNullDeclarationsAndEndsPublishedDirectoryOnClose() {
        var module = mock(IFoliaContentModule.class, CALLS_REAL_METHODS);
        when(module.key()).thenReturn(MODULE);
        when(module.blocks()).thenReturn(null);
        var loader = FoliaContentTestFixture.loader(module);
        var catalog = loader.publication();
        try {
            assertThrows(IllegalStateException.class, () -> loader.initialize(mock(JavaPlugin.class)));
            assertThrows(IllegalStateException.class, catalog::blockDefinitions);
            when(module.blocks()).thenReturn(List.of());
            loader.initialize(mock(JavaPlugin.class));
            assertThrows(IllegalStateException.class, () -> loader.initialize(mock(JavaPlugin.class)));
            loader.close();
            loader.close();
            assertThrows(IllegalStateException.class, catalog::moduleKeys);
        } finally {
            loader.close();
        }
    }

    @Test
    void emptyDirectoryNeedsNoProductionContent() {
        var catalog = FoliaContentTestFixture.catalog();
        try {
            assertTrue(catalog.itemDefinitions().isEmpty());
            assertTrue(catalog.blockDefinitions().isEmpty());
            assertTrue(catalog.recipeProviders().isEmpty());
            assertTrue(catalog.moduleKeys().isEmpty());
        } finally {
            catalog.close();
        }
    }

    @Test
    void invalidItemStopsBothConsumersButLeavesTheSharedDeclarationsAvailableUntilShutdown() {
        try (var context = new AnnotationConfigApplicationContext()) {
            var execution = mock(FoliaExecutionService.class);
            var invalid = mock(IFoliaItemDefinition.class);
            var provider = mock(IFoliaRecipeProvider.class);
            when(invalid.key()).thenReturn(ITEM);
            when(invalid.version()).thenReturn(0);
            var directory = mock(FoliaPlayerDirectory.class);
            when(directory.publication()).thenCallRealMethod();
            when(execution.publication()).thenCallRealMethod();
            context.registerBean(FoliaPlayerDirectory.class, () -> directory);
            context.registerBean(FoliaExecutionService.class, () -> execution);
            var render = mock(FoliaRenderService.class);
            when(render.publication()).thenCallRealMethod();
            context.registerBean(FoliaRenderService.class, () -> render);
            context.registerBean(ILogger.class, () -> mock(ILogger.class));
            context.register(FoliaBlockViews.class);
            context.registerBean(IFoliaItemDefinition.class, () -> invalid);
            context.registerBean(IFoliaRecipeProvider.class, () -> provider);
            context.register(BeanScanner.class, TeaNekoInitializerScanner.class, FoliaContentLoader.class,
                    FoliaContentCatalog.class,
                    FoliaItemService.class, FoliaRecipeService.class, FoliaBlockService.class);
            SpringBeanGraph.requireDirectInjection(context.getDefaultListableBeanFactory());
            context.refresh();
            var plugin = mock(JavaPlugin.class);
            when(plugin.namespace()).thenReturn("teanekomc");
            when(plugin.getLogger()).thenReturn(mock(Logger.class));
            var declarations = context.getBean(IFoliaItemDeclarations.class);
            var items = context.getBean(IFoliaItemRegistry.class);
            var recipes = context.getBean(FoliaRecipeService.class);
            var blocks = context.getBean(FoliaBlockService.class);
            try (var lifecycle = new FoliaInitializerLifecycle(context.getBean(TeaNekoInitializerScanner.class))) {
                lifecycle.start(plugin);
                assertEquals(List.of(invalid), declarations.itemDefinitions());
                verify(invalid).version();
                assertThrows(IllegalStateException.class, items::keys);
                assertThrows(IllegalStateException.class, () -> recipes.recipes(MODULE));
                assertThrows(IllegalStateException.class, blocks::keys);
                verify(provider, never()).recipes(any());
                verify(execution, never()).forEachLoadedChunk(any());
            }
            assertThrows(IllegalStateException.class, declarations::itemDefinitions);
        }
    }

    @Test
    void springCanCreateDefinitionsAndModulesThatInjectTheirRuntimeServices(@TempDir Path directory) {
        try (var context = new AnnotationConfigApplicationContext()) {
            var execution = mock(FoliaExecutionService.class);
            when(execution.forEachLoadedChunk(any())).thenReturn(CompletableFuture.completedFuture(null));
            context.registerBean(FoliaExecutionService.class, () -> execution);
            context.registerBean(ILogger.class, () -> mock(ILogger.class));
            context.registerBean(FoliaRenderService.class, () -> mock(FoliaRenderService.class));
            context.register(FoliaBlockViews.class, FoliaContentLoader.class, FoliaContentCatalog.class,
                    FoliaItemService.class, FoliaRecipeService.class, FoliaBlockService.class, ServiceAwareItem.class,
                    ServiceAwareRecipes.class, ServiceAwareBlock.class, ServiceAwareModule.class);
            var beans = context.getDefaultListableBeanFactory();
            SpringBeanGraph.requireDirectInjection(beans);
            context.refresh();
            SpringBeanGraph.assertAcyclic(beans, FoliaContentLoader.class, FoliaContentCatalog.class,
                    FoliaBlockViews.class, FoliaBlockService.class, ServiceAwareItem.class, ServiceAwareBlock.class,
                    ServiceAwareRecipes.class, ServiceAwareModule.class);
            var loader = context.getBean(FoliaContentLoader.class);
            var catalog = context.getBean(FoliaContentCatalog.class);
            assertSame(catalog, loader.publication());
            var views = context.getBean(FoliaBlockViews.class);
            var items = context.getBean(FoliaItemService.class);
            var recipes = context.getBean(FoliaRecipeService.class);
            var blocks = context.getBean(FoliaBlockService.class);
            var definition = context.getBean(ServiceAwareItem.class);
            var provider = context.getBean(ServiceAwareRecipes.class);
            var blockDefinition = context.getBean(ServiceAwareBlock.class);
            var module = context.getBean(ServiceAwareModule.class);
            assertSame(catalog, context.getBean(IFoliaItemDeclarations.class));
            assertSame(catalog, context.getBean(IFoliaBlockDeclarations.class));
            assertSame(catalog, context.getBean(IFoliaRecipeDeclarations.class));
            assertSame(items, context.getBean(IFoliaItemRegistry.class));
            assertSame(items, definition.items);
            assertSame(recipes, provider.recipes);
            assertSame(blocks, blockDefinition.blocks);
            assertSame(items, module.items);
            assertSame(recipes, module.recipes);
            assertSame(blocks, module.blocks);
            var plugin = mock(JavaPlugin.class);
            when(plugin.getDataFolder()).thenReturn(directory.toFile());
            var server = mock(Server.class);
            var pluginManager = mock(PluginManager.class);
            when(plugin.namespace()).thenReturn("teanekomc");
            when(plugin.getServer()).thenReturn(server);
            when(server.getPluginManager()).thenReturn(pluginManager);
            try {
                loader.initialize(plugin);
                assertEquals(List.of(blockDefinition), catalog.blockDefinitions());
                assertEquals(0, module.recipeCalls);
                assertThrows(IllegalStateException.class, items::keys);
                items.initialize(plugin);
                recipes.initialize(plugin);
                views.initialize(plugin);
                blocks.initialize(plugin);
                assertEquals(Set.of(ITEM), module.visibleItems);
                assertEquals(Set.of(ITEM), blocks.keys());
                assertEquals(1, module.recipeCalls);
                assertEquals(1, provider.recipeCalls);
                verify(execution).forEachLoadedChunk(any());
                verify(pluginManager).registerEvents(any(), same(plugin));
            } finally {
                blocks.close();
                views.close();
                recipes.close();
                items.close();
                loader.close();
            }
        }
    }

    /**
     * 真实构造注入运行服务的独立物品声明，用于复现原有列表注入的创建循环。
     *
     * @author zExNocs
     * @date 2026/12/22
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    static final class ServiceAwareItem implements IFoliaItemDefinition {
        private final FoliaItemService items;
        private final Material material = mock(Material.class);

        ServiceAwareItem(FoliaItemService items) {
            this.items = items;
            when(material.isItem()).thenReturn(true);
            when(material.isBlock()).thenReturn(true);
        }

        @Override
        public NamespacedKey key() {
            return ITEM;
        }

        @Override
        public ItemStack createStack() {
            return stack(1, new HashMap<>());
        }

        /** 物品副本独立持有数量和持久字段，供真实服务验证载体并写入身份。 */
        private ItemStack stack(int initialAmount, Map<NamespacedKey, Object> values) {
            var data = mock(PersistentDataContainer.class);
            when(data.has(any(NamespacedKey.class)))
                    .thenAnswer(call -> values.containsKey(call.getArgument(0, NamespacedKey.class)));
            when(data.get(any(), any())).thenAnswer(call -> values.get(call.getArgument(0, NamespacedKey.class)));
            doAnswer(call -> {
                values.put(call.getArgument(0), call.getArgument(2));
                return null;
            }).when(data).set(any(), any(), any());
            var amount = new AtomicInteger(initialAmount);
            var stack = mock(ItemStack.class);
            when(stack.getType()).thenReturn(material);
            when(stack.getAmount()).thenAnswer(call -> amount.get());
            when(stack.isEmpty()).thenAnswer(call -> amount.get() <= 0);
            when(stack.getMaxStackSize()).thenReturn(64);
            when(stack.getPersistentDataContainer()).thenReturn(data);
            when(stack.clone()).thenAnswer(call -> stack(amount.get(), new HashMap<>(values)));
            doAnswer(call -> {
                amount.set(call.getArgument(0));
                return null;
            }).when(stack).setAmount(anyInt());
            when(stack.editPersistentDataContainer(any())).thenAnswer(call -> {
                Consumer<PersistentDataContainer> editor = call.getArgument(0);
                editor.accept(data);
                return true;
            });
            return stack;
        }
    }

    /**
     * 同一方块同时提供外观并注入运行服务，初始化时才应展开外观提供器。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.0.0
     * @version MC-1.5.0
     */
    static final class ServiceAwareBlock implements IFoliaBlockDefinition, IFoliaBlockViewProvider {
        private final FoliaBlockService blocks;
        private final ServiceAwareItem item;

        ServiceAwareBlock(FoliaBlockService blocks, ServiceAwareItem item) {
            this.blocks = blocks;
            this.item = item;
        }

        @Override
        public NamespacedKey key() {
            return ITEM;
        }

        @Override
        public Material carrier() {
            return item.material;
        }

        @Override
        public @Nullable FoliaBlockView view(Block block, FoliaBlockInstance instance) {
            return null;
        }
    }

    /**
     * 真实构造注入配方服务的独立提供器，不在构造期间调用尚未就绪的服务。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    static final class ServiceAwareRecipes implements IFoliaRecipeProvider {
        private final FoliaRecipeService recipes;
        private int recipeCalls;

        ServiceAwareRecipes(FoliaRecipeService recipes) {
            this.recipes = recipes;
        }

        @Override
        public Collection<FoliaProcessingRecipe> recipes(IFoliaItemRegistry items) {
            recipeCalls++;
            return List.of();
        }
    }

    /**
     * 在统一内容目录中贡献声明，并验证配方工厂到物品就绪之后才被调用。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    static final class ServiceAwareModule implements IFoliaContentModule {
        private final FoliaItemService items;
        private final FoliaRecipeService recipes;
        private final FoliaBlockService blocks;
        private Set<NamespacedKey> visibleItems = Set.of();
        private int recipeCalls;

        ServiceAwareModule(FoliaItemService items, FoliaRecipeService recipes, FoliaBlockService blocks) {
            this.items = items;
            this.recipes = recipes;
            this.blocks = blocks;
        }

        @Override
        public NamespacedKey key() {
            return MODULE;
        }

        @Override
        public Collection<FoliaProcessingRecipe> recipes(IFoliaItemRegistry items) {
            visibleItems = items.keys();
            recipeCalls++;
            return List.of();
        }
    }
}
