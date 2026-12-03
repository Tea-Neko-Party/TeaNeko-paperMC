package org.zexnocs.teaneko.mc.core.block;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.IFoliaBlockDefinition;
import org.zexnocs.teaneko.mc.core.block.state.FoliaBlockState;
import org.zexnocs.teaneko.mc.core.content.FoliaContentCatalog;
import org.zexnocs.teaneko.mc.core.content.api.IFoliaContentModule;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredient;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaInventorySlots;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaProcessingRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaIngredientMatcher;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用内容模块串联真实物品身份、方块生命周期、区域唤醒、加工提交和区块持久字段。
 * Bukkit 库存、PDC 与调度器使用受控替身，服务之间不互相模拟。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaContentIntegrationTest {
    private static final NamespacedKey TYPE = new NamespacedKey("test", "fixture");
    private static final NamespacedKey INPUT = new NamespacedKey("test", "input");
    private static final NamespacedKey OUTPUT = new NamespacedKey("test", "output");
    private static final NamespacedKey PROGRESS = new NamespacedKey("test", "completed");
    private final Map<ItemStack, Map<NamespacedKey, Object>> itemData = new IdentityHashMap<>();

    @Test
    void identityPlacementProcessingAndUnloadRecoverySharePersistentState() throws Exception {
        try (var fixture = new FoliaChunkDataFixture(-1, 2);
             var materials = mockStatic(Material.class, CALLS_REAL_METHODS)) {
            Material carrier = mock(Material.class);
            when(carrier.name()).thenReturn("STONE");
            when(carrier.isBlock()).thenReturn(true);
            when(carrier.isItem()).thenReturn(true);
            materials.when(() -> Material.valueOf("STONE")).thenReturn(carrier);
            Block block = fixture.block(-1, 64, 32, carrier);
            var globalQueue = new ArrayDeque<Dispatch>();
            var regionQueue = new ArrayDeque<Dispatch>();
            JavaPlugin plugin = plugin(fixture, block, globalQueue, regionQueue);
            var execution = new FoliaExecutionService(mock(FoliaPlayerDirectory.class));
            var beans = new DefaultListableBeanFactory();
            var catalog = new FoliaContentCatalog(beans.getBeanProvider(IFoliaContentModule.class),
                    beans.getBeanProvider(IFoliaItemDefinition.class),
                    beans.getBeanProvider(IFoliaBlockDefinition.class),
                    beans.getBeanProvider(IFoliaRecipeProvider.class));
            var items = new FoliaItemService(catalog);
            var recipes = new FoliaRecipeService(catalog, items);
            var blocks = new FoliaBlockService(catalog, items, execution);
            Inventory inventory = inventory(null, null);
            var definition = new BlockDefinition(carrier, recipes, inventory, blocks);
            var declarations = List.<IFoliaItemDefinition>of(
                    new ItemDefinition(TYPE, () -> stack(carrier, 1, new HashMap<>())),
                    new ItemDefinition(INPUT, () -> stack(carrier, 1, new HashMap<>())),
                    new ItemDefinition(OUTPUT, () -> stack(carrier, 1, new HashMap<>())));
            beans.registerSingleton("fixtureContent", new TestModule(declarations, List.of(definition)));
            try {
                execution.initialize(plugin);
                catalog.initialize(plugin);
                items.initialize(plugin);
                recipes.initialize(plugin);
                blocks.initialize(plugin);
                globalQueue.remove().fire();
                regionQueue.remove().fire();

                ItemStack placedItem = items.create(TYPE, 1);
                inventory.setItem(0, items.create(TYPE, 4));
                assertTrue(recipes.plan(TYPE, FoliaInventorySlots.of(inventory, 0),
                        FoliaInventorySlots.of(inventory, 1)).isEmpty());
                inventory.setItem(0, items.create(INPUT, 4));
                var instance = blocks.attach(block, items.keyOf(placedItem).orElseThrow(), placedItem);
                var firstWake = definition.pending;
                assertEquals(instance, blocks.find(block).orElseThrow());
                assertEquals(0, definition.progress.read(block, instance).orElseThrow());
                assertEquals(1, regionQueue.size());

                regionQueue.remove().fire();
                firstWake.get(1, TimeUnit.SECONDS);
                assertEquals(2, inventory.getItem(0).getAmount());
                assertEquals(OUTPUT, items.keyOf(inventory.getItem(1)).orElseThrow());
                assertEquals(1, inventory.getItem(1).getAmount());
                var savedProgress = new FoliaBlockState<>(blocks, PROGRESS, PersistentDataType.INTEGER);
                assertEquals(1, savedProgress.read(block, instance).orElseThrow());

                var interruptedWake = definition.pending;
                Dispatch interruptedTask = regionQueue.remove();
                blocks.unloaded(fixture.chunk);
                assertTrue(interruptedWake.isCancelled());
                verify(interruptedTask.task()).cancel();
                interruptedTask.fire();
                assertEquals(1, savedProgress.read(block, instance).orElseThrow());
                assertEquals(2, inventory.getItem(0).getAmount());
                assertEquals(1, inventory.getItem(1).getAmount());
                assertEquals(instance, blocks.find(block).orElseThrow());

                blocks.loaded(fixture.chunk);
                blocks.loaded(fixture.chunk);
                assertEquals(List.of(1), definition.restoredProgress);
                assertEquals(1, regionQueue.size());
                var resumedWake = definition.pending;
                regionQueue.remove().fire();
                resumedWake.get(1, TimeUnit.SECONDS);
                assertNull(inventory.getItem(0));
                assertEquals(2, inventory.getItem(1).getAmount());
                assertEquals(OUTPUT, items.keyOf(inventory.getItem(1)).orElseThrow());
                assertEquals(2, savedProgress.read(block, instance).orElseThrow());
                assertEquals(instance, blocks.find(block).orElseThrow());
                assertTrue(regionQueue.isEmpty());
            } finally {
                blocks.close();
                recipes.close();
                items.close();
                catalog.close();
                execution.close();
            }
        }
    }

    /** 配置实际执行域服务使用的可控调度器，仅测试代码手动推进已捕获的回调。 */
    private static JavaPlugin plugin(FoliaChunkDataFixture fixture, Block block,
                                     ArrayDeque<Dispatch> globalQueue, ArrayDeque<Dispatch> regionQueue) {
        var plugin = mock(JavaPlugin.class);
        var server = mock(Server.class);
        var global = mock(GlobalRegionScheduler.class);
        var region = mock(RegionScheduler.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        when(server.getRegionScheduler()).thenReturn(region);
        when(server.getAsyncScheduler()).thenReturn(mock(AsyncScheduler.class));
        when(server.getWorlds()).thenReturn(List.of(fixture.world));
        when(server.getWorld(fixture.worldId)).thenReturn(fixture.world);
        when(server.isOwnedByCurrentRegion(fixture.world, -1, 2)).thenReturn(true);
        when(fixture.world.getLoadedChunks()).thenReturn(new Chunk[]{fixture.chunk});
        when(fixture.world.isChunkLoaded(-1, 2)).thenReturn(true);
        when(fixture.world.getChunkAt(-1, 2)).thenReturn(fixture.chunk);
        when(fixture.world.getBlockAt(-1, 64, 32)).thenReturn(block);
        when(global.run(eq(plugin), any())).thenAnswer(call -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), call.getArgument(1));
            globalQueue.add(dispatch);
            return dispatch.task();
        });
        when(region.run(eq(plugin), eq(fixture.world), eq(-1), eq(2), any())).thenAnswer(call -> {
            var dispatch = new Dispatch(mock(ScheduledTask.class), call.getArgument(4));
            regionQueue.add(dispatch);
            return dispatch.task();
        });
        when(region.runDelayed(eq(plugin), eq(fixture.world), eq(-1), eq(2), any(), anyLong()))
                .thenAnswer(call -> {
                    var dispatch = new Dispatch(mock(ScheduledTask.class), call.getArgument(4));
                    regionQueue.add(dispatch);
                    return dispatch.task();
                });
        return plugin;
    }

    /** 同时保留组件身份、数量修改和独立副本，使物品盖章与配方相似性检查通过真实服务连接。 */
    private ItemStack stack(Material material, int initialAmount, Map<NamespacedKey, Object> values) {
        var data = mock(PersistentDataContainer.class);
        when(data.has(any())).thenAnswer(call -> values.containsKey(call.getArgument(0)));
        when(data.get(any(), any())).thenAnswer(call -> values.get(call.getArgument(0)));
        doAnswer(call -> {
            values.put(call.getArgument(0), call.getArgument(2));
            return null;
        }).when(data).set(any(), any(), any());
        var amount = new AtomicInteger(initialAmount);
        var stack = mock(ItemStack.class);
        itemData.put(stack, values);
        when(stack.getType()).thenReturn(material);
        when(stack.getAmount()).thenAnswer(call -> amount.get());
        when(stack.isEmpty()).thenAnswer(call -> amount.get() <= 0);
        when(stack.getMaxStackSize()).thenReturn(64);
        when(stack.getPersistentDataContainer()).thenReturn(data);
        when(stack.isSimilar(any())).thenAnswer(call -> {
            ItemStack other = call.getArgument(0);
            return other != null && other.getType() == material && values.equals(itemData.get(other));
        });
        when(stack.clone()).thenAnswer(call -> stack(material, amount.get(), new HashMap<>(values)));
        when(stack.asQuantity(anyInt())).thenAnswer(call -> stack(material, call.getArgument(0), new HashMap<>(values)));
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

    private static Inventory inventory(ItemStack... contents) {
        var inventory = mock(Inventory.class);
        when(inventory.getSize()).thenReturn(contents.length);
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(inventory.getItem(anyInt())).thenAnswer(call -> contents[call.getArgument(0, Integer.class)]);
        doAnswer(call -> {
            contents[call.getArgument(0, Integer.class)] = call.getArgument(1);
            return null;
        }).when(inventory).setItem(anyInt(), any());
        return inventory;
    }

    /**
     * 测试范围内的物品声明，身份注册和写入仍由真实物品服务执行。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record ItemDefinition(NamespacedKey key, Supplier<ItemStack> factory) implements IFoliaItemDefinition {
        @Override
        public ItemStack createStack() {
            return factory.get();
        }
    }

    /**
     * 一个模块贡献关联声明，配方在物品注册完成后才创建带身份的产物。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record TestModule(List<IFoliaItemDefinition> items,
                              List<IFoliaBlockDefinition> blocks) implements IFoliaContentModule {
        @Override
        public NamespacedKey key() {
            return new NamespacedKey("test", "content");
        }

        @Override
        public List<FoliaProcessingRecipe> recipes(FoliaItemService registeredItems) {
            return List.of(new FoliaProcessingRecipe(new NamespacedKey("test", "conversion"), TYPE,
                    List.of(new FoliaIngredient(IFoliaIngredientMatcher.custom(INPUT), 2, true)),
                    List.of(registeredItems.create(OUTPUT, 1))));
        }
    }

    /**
     * 只用于验证扩展契约的两次加工定义，以持久字段决定卸载恢复后的剩余工作。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class BlockDefinition implements IFoliaBlockDefinition {
        private final Material carrier;
        private final FoliaRecipeService recipes;
        private final Inventory inventory;
        private final FoliaBlockState<Integer> progress;
        private final List<Integer> restoredProgress = new ArrayList<>();
        private final FoliaBlockService blocks;
        private CompletableFuture<Void> pending;

        private BlockDefinition(Material carrier, FoliaRecipeService recipes, Inventory inventory,
                                FoliaBlockService blocks) {
            this.carrier = carrier;
            this.recipes = recipes;
            this.inventory = inventory;
            this.blocks = blocks;
            this.progress = new FoliaBlockState<>(blocks, PROGRESS, PersistentDataType.INTEGER);
        }

        @Override
        public NamespacedKey key() {
            return TYPE;
        }

        @Override
        public Material carrier() {
            return carrier;
        }

        /** 初始化持久进度，并通过方块服务请求第一次区域唤醒。 */
        @Override
        public void onPlaced(Block block, FoliaBlockInstance instance,
                             @Nullable ItemStack sourceItem) {
            progress.write(block, instance, 0);
            pending = blocks.wakeAfter(block, instance, 20L).toCompletableFuture();
        }

        /** 重新读取保存的完成次数，只恢复剩余工作。 */
        @Override
        public void onLoaded(Block block, FoliaBlockInstance instance) {
            int completed = progress.read(block, instance).orElseThrow();
            restoredProgress.add(completed);
            if (completed < 2) {
                pending = blocks.wakeAfter(block, instance, 20L).toCompletableFuture();
            }
        }

        /** 使用实际配方计划和提交 API，成功写入库存后再推进持久完成次数。 */
        @Override
        public void onWake(Block block, FoliaBlockInstance instance) {
            var input = FoliaInventorySlots.of(inventory, 0);
            var output = FoliaInventorySlots.of(inventory, 1);
            var plan = recipes.plan(TYPE, input, output).orElseThrow();
            if (!recipes.commit(plan, input, output)) {
                throw new IllegalStateException("测试加工的库存条件意外变化。");
            }
            int completed = progress.read(block, instance).orElseThrow() + 1;
            progress.write(block, instance, completed);
            if (completed < 2) {
                pending = blocks.wakeAfter(block, instance, 20L).toCompletableFuture();
            }
        }
    }

    /**
     * 保存调度器回调，可在取消后再次推进以验证生产服务会屏蔽迟到执行。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record Dispatch(ScheduledTask task, Consumer<ScheduledTask> callback) {
        void fire() {
            callback.accept(task);
        }
    }
}
