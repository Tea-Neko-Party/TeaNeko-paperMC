package org.zexnocs.teaneko.mc.core.recipe.station;

import io.papermc.paper.event.player.PlayerStonecutterRecipeSelectEvent;
import org.bukkit.Keyed;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.block.Block;
import org.bukkit.block.Crafter;
import org.bukkit.event.block.BlockCookEvent;
import org.bukkit.event.block.CrafterCraftEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.view.StonecutterView;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeProvider;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture.catalog;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaIngredientMatchers.*;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.*;
import static org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe.Station.*;

/**
 * 从真实的物品身份、内容声明和工作站注册入口验证配方与事件双重限制。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.1.0
 * @version MC-1.8.0
 */
class FoliaStationServiceTest {
    private static final NamespacedKey SAMPLE = new NamespacedKey("test", "cup");
    private static final NamespacedKey ID = new NamespacedKey("test", "shaped");
    private static final NamespacedKey MIX = new NamespacedKey("test", "mix");
    private final FoliaItemStackFixture stacks = new FoliaItemStackFixture();
    private final JavaPlugin plugin = mock();
    private final Server server = mock();
    private final PluginManager plugins = mock();
    private final Material paper = mock();
    private final Map<NamespacedKey, Recipe> installed = new HashMap<>();
    private FoliaItemService items;
    private FoliaRecipeService recipes;
    private FoliaStationService stations;
    private ItemStack plain;
    private ItemStack custom;
    private ItemStack broken;
    private ItemStack result;

    @BeforeEach
    void prepare() {
        when(plugin.namespace()).thenReturn("teanekomc");
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(plugins);
        when(server.hasRecipe(any())).thenAnswer(call -> installed.containsKey(call.getArgument(0)));
        when(server.addRecipes(any())).thenAnswer(call -> {
            Iterable<Recipe> incoming = call.getArgument(0);
            for (var recipe : incoming) {
                assertNull(installed.put(((Keyed) recipe).getKey(), recipe));
            }
            return true;
        });
        when(server.removeRecipes(any())).thenAnswer(call -> {
            Iterable<NamespacedKey> keys = call.getArgument(0);
            keys.forEach(installed::remove);
            return true;
        });
        when(paper.isItem()).thenReturn(true);
        plain = stacks.stack(paper, 1, new HashMap<>());
        broken = stacks.stack(paper, 1, new HashMap<>(Map.of(
                new NamespacedKey("teanekomc", "item/version"), 1)));
        result = stacks.stack(mock(Material.class), 2, new HashMap<>());
        var definition = mock(IFoliaItemDefinition.class);
        when(definition.key()).thenReturn(SAMPLE);
        when(definition.version()).thenReturn(1);
        when(definition.createStack()).thenReturn(plain);
        items = new FoliaItemService(catalog(definition));
        items.initialize(plugin);
        custom = items.create(SAMPLE, 1);
    }

    @AfterEach
    void close() {
        if (stations != null) {
            stations.close();
        }
        if (recipes != null) {
            recipes.close();
        }
        items.close();
    }

    /** 通过注册给插件管理器的本轮监听器投递事件，不直接构造运行规则。 */
    private FoliaStationListener install(FoliaStationRecipe... declared) {
        IFoliaRecipeProvider provider = ignored -> List.of(declared);
        recipes = new FoliaRecipeService(catalog(provider), items);
        recipes.initialize(plugin);
        stations = new FoliaStationService(recipes, items);
        stations.initialize(plugin);
        var listener = ArgumentCaptor.forClass(FoliaStationListener.class);
        verify(plugins).registerEvents(listener.capture(), eq(plugin));
        return listener.getValue();
    }

    @Test
    void protectsDefaultCraftingFromDamagedAndValidIdentitiesWithoutARecipeProvider() {
        var listener = install();
        var vanilla = new ShapelessRecipe(NamespacedKey.minecraft("book"), result);
        assertFalse(denied(listener, vanilla, plain, plain, plain, null));
        assertTrue(denied(listener, vanilla, plain, custom, plain, null));
        assertTrue(denied(listener, vanilla, broken, plain, null, null));
        var prepare = mock(PrepareItemCraftEvent.class);
        var inventory = mock(CraftingInventory.class);
        when(prepare.getInventory()).thenReturn(inventory);
        when(inventory.getMatrix()).thenReturn(new ItemStack[]{plain, custom, null, null});
        listener.prepareCraft(prepare);
        verify(inventory).setResult(null);
        verify(inventory, never()).setMatrix(any());
        verify(server, never()).addRecipes(any());
    }

    @Test
    void shapedProtectsTheActualSlotsAndProductAcrossOffsetsAndMirroring() {
        var listener = install(shaped(ID, result, Map.of('C', custom(SAMPLE), 'P', exact(plain)), "CP", " C"));
        var shaped = assertInstanceOf(ShapedRecipe.class, installed.get(ID));
        var choices = shaped.getChoiceMap();
        assertTrue(choices.get('C').test(custom));
        assertFalse(choices.get('C').test(broken));
        assertFalse(choices.get('C').test(plain));
        assertFalse(choices.get('P').test(custom));
        assertFalse(denied(listener, shaped, custom, plain, null, custom));
        assertFalse(denied(listener, shaped, null, null, null, null, plain, custom, null, custom, null));
        assertTrue(denied(listener, shaped, custom, custom, null, custom));
        assertTrue(denied(listener, shaped, custom, plain, plain, custom));
        assertTrue(denied(listener, shaped, plain, plain, null, plain));
        assertTrue(denied(listener, shaped, broken, plain, null, custom));
        assertTrue(denied(listener, shaped, custom, plain, null, null));

        var inventory = mock(CraftingInventory.class);
        when(inventory.getMatrix()).thenReturn(new ItemStack[]{custom, plain, null, custom});
        var prepare = mock(PrepareItemCraftEvent.class);
        when(prepare.getRecipe()).thenReturn(shaped);
        when(prepare.getInventory()).thenReturn(inventory);
        when(inventory.getResult()).thenReturn(result);
        listener.prepareCraft(prepare);
        verify(inventory, never()).setResult(any());
        when(inventory.getResult()).thenReturn(plain);
        listener.prepareCraft(prepare);
        verify(inventory).setResult(null);
    }

    @Test
    void shapelessCanReassignAnOverlappingAlternativeButNeverSpendOneSlotTwice() {
        var listener = install(shapeless(MIX, result, anyOf(custom(SAMPLE), exact(plain)), custom(SAMPLE)));
        var recipe = assertInstanceOf(ShapelessRecipe.class, installed.get(MIX));
        assertFalse(denied(listener, recipe, custom, null, null, plain));
        assertFalse(denied(listener, recipe, null, custom, null, custom));
        assertTrue(denied(listener, recipe, plain, plain, null, null));
        assertTrue(denied(listener, recipe, custom.asQuantity(2), null, null, null));
        assertTrue(denied(listener, recipe, custom, plain, plain, null));

        var auto = mock(CrafterCraftEvent.class);
        var block = mock(Block.class);
        var crafter = mock(Crafter.class);
        var inventory = mock(CrafterInventory.class);
        when(auto.getBlock()).thenReturn(block);
        when(block.getState(false)).thenReturn(crafter);
        when(crafter.getInventory()).thenReturn(inventory);
        when(inventory.getContents()).thenReturn(new ItemStack[]{custom, plain, null, null, null, null, null, null, null});
        when(auto.getRecipe()).thenReturn(recipe);
        when(auto.getResult()).thenReturn(result);
        listener.craftAutomatically(auto);
        verify(auto, never()).setCancelled(true);
        var vanilla = new ShapelessRecipe(NamespacedKey.minecraft("book"), result);
        when(auto.getRecipe()).thenReturn(vanilla);
        listener.craftAutomatically(auto);
        verify(auto).setCancelled(true);
    }

    /** 批量取出必须以事件发生时的原料和产量为准。 */
    private boolean denied(FoliaStationListener listener, Recipe recipe, ItemStack... contents) {
        var inventory = mock(CraftingInventory.class);
        when(inventory.getMatrix()).thenReturn(contents);
        var event = mock(CraftItemEvent.class);
        when(event.getClick()).thenReturn(ClickType.SHIFT_LEFT);
        when(event.getRecipe()).thenReturn(recipe);
        when(event.getInventory()).thenReturn(inventory);
        when(event.getCurrentItem()).thenReturn(result);
        var cancelled = new AtomicBoolean();
        doAnswer(call -> {
            cancelled.set(call.getArgument(0));
            return null;
        }).when(event).setCancelled(anyBoolean());
        listener.takeResult(event);
        return cancelled.get();
    }

    /** 同样两格原料在背包和工作台都摆得下，限制必须来自声明，不能依赖图案尺寸或特殊身份。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void workbenchOnlyProtectsPreviewPickupAndCrafterWithoutChangingOrdinaryRecipes(boolean ordered) {
        var original = ordered
                ? shaped(ID, result, Map.of('C', custom(SAMPLE), 'P', exact(plain)), "CP")
                : shapeless(ID, result, exact(plain), exact(plain));
        var restricted = original.workbenchOnly();
        assertFalse(original.requiresWorkbench());
        assertTrue(restricted.requiresWorkbench());
        var ordinary = ordered
                ? shaped(MIX, result, Map.of('C', custom(SAMPLE), 'P', exact(plain)), "CP")
                : shapeless(MIX, result, exact(plain), exact(plain));
        var listener = install(restricted, ordinary);
        var recipe = assertInstanceOf(CraftingRecipe.class, installed.get(ID));
        var unrestricted = assertInstanceOf(CraftingRecipe.class, installed.get(MIX));
        ItemStack first = ordered ? custom : plain;
        var small = new ItemStack[]{first, plain, null, null};
        var large = new ItemStack[]{null, null, null, null, null, null, null, plain, first};

        var inventory = mock(CraftingInventory.class);
        var preview = mock(PrepareItemCraftEvent.class);
        when(preview.getRecipe()).thenReturn(recipe);
        when(preview.getInventory()).thenReturn(inventory);
        when(inventory.getResult()).thenReturn(result);
        when(inventory.getMatrix()).thenReturn(large);
        listener.prepareCraft(preview);
        verify(inventory, never()).setResult(any());
        assertFalse(denied(listener, recipe, large));
        when(inventory.getMatrix()).thenReturn(small);
        listener.prepareCraft(preview);
        verify(inventory).setResult(null);
        verify(inventory, never()).setMatrix(any());
        assertTrue(denied(listener, recipe, small));
        assertFalse(denied(listener, unrestricted, small));
        assertFalse(denied(listener, unrestricted, large));

        var auto = mock(CrafterCraftEvent.class);
        var block = mock(Block.class);
        var crafter = mock(Crafter.class);
        var slots = mock(CrafterInventory.class);
        when(auto.getBlock()).thenReturn(block);
        when(block.getState(false)).thenReturn(crafter);
        when(crafter.getInventory()).thenReturn(slots);
        when(slots.getContents()).thenReturn(large);
        when(auto.getResult()).thenReturn(result);
        when(auto.getRecipe()).thenReturn(unrestricted);
        listener.craftAutomatically(auto);
        verify(auto, never()).setCancelled(true);
        when(auto.getRecipe()).thenReturn(recipe);
        listener.craftAutomatically(auto);
        verify(auto).setCancelled(true);
    }

    @Test
    void workbenchRestrictionRejectsNonCraftingDeclarations() {
        var cooking = cooking(ID, FURNACE, result, custom(SAMPLE), 0, 160);
        assertThrows(IllegalStateException.class, cooking::workbenchOnly);
        assertFalse(cooking.requiresWorkbench());
    }

    @Test
    void acceptsOnlyTheDeclaredCookingInputsAndNeverUsesTheSpecialItemAsFuel() {
        var declared = List.of(FURNACE, BLAST_FURNACE, SMOKER, CAMPFIRE).stream()
                .map(station -> cooking(new NamespacedKey("test", station.name().toLowerCase(Locale.ROOT)),
                        station, result, custom(SAMPLE), 0.75f, 160))
                .toArray(FoliaStationRecipe[]::new);
        var listener = install(declared);
        assertEquals(4, installed.size());
        for (var recipe : installed.values()) {
            CookingRecipe<?> cooking = assertInstanceOf(CookingRecipe.class, recipe);
            assertEquals(160, cooking.getCookingTime());
            assertEquals(0.75f, cooking.getExperience());
            assertTrue(cooking.getInputChoice().test(custom));
            assertFalse(cooking.getInputChoice().test(plain));
            BlockCookEvent event = recipe instanceof CampfireRecipe ? mock(BlockCookEvent.class)
                    : mock(FurnaceSmeltEvent.class);
            doReturn(cooking).when(event).getRecipe();
            when(event.getSource()).thenReturn(custom);
            when(event.getResult()).thenReturn(result);
            listener.cook(event);
            verify(event, never()).setCancelled(true);
            when(event.getRecipe()).thenReturn(null);
            listener.cook(event);
            verify(event).setCancelled(true);
        }
        var burn = mock(FurnaceBurnEvent.class);
        when(burn.getFuel()).thenReturn(custom);
        listener.burn(burn);
        verify(burn).setCancelled(true);
    }

    @Test
    void smithingChecksAllThreePositionsAndStonecuttingRechecksSelectionOnPickup() {
        var listener = install(smithing(ID, result, exact(plain), custom(SAMPLE), exact(plain)),
                stonecutting(MIX, result, custom(SAMPLE)));
        var smith = assertInstanceOf(SmithingTransformRecipe.class, installed.get(ID));
        assertFalse(smith.willCopyDataComponents());
        var inventory = mock(SmithingInventory.class);
        when(inventory.getRecipe()).thenReturn(smith);
        when(inventory.getInputTemplate()).thenReturn(plain);
        when(inventory.getInputEquipment()).thenReturn(custom);
        when(inventory.getInputMineral()).thenReturn(plain);
        var preview = mock(PrepareSmithingEvent.class);
        when(preview.getInventory()).thenReturn(inventory);
        when(preview.getResult()).thenReturn(result);
        listener.prepareSmithing(preview);
        verify(preview, never()).setResult(any());
        when(inventory.getInputTemplate()).thenReturn(custom);
        listener.prepareSmithing(preview);
        verify(preview).setResult(null);
        var take = mock(SmithItemEvent.class);
        when(take.getInventory()).thenReturn(inventory);
        when(take.getRawSlot()).thenReturn(3);
        when(take.getCurrentItem()).thenReturn(result);
        listener.takeResult(take);
        verify(take).setCancelled(true);

        var stone = assertInstanceOf(StonecuttingRecipe.class, installed.get(MIX));
        var cutter = mock(StonecutterInventory.class);
        when(cutter.getInputItem()).thenReturn(custom);
        var selection = mock(PlayerStonecutterRecipeSelectEvent.class);
        when(selection.getStonecutterInventory()).thenReturn(cutter);
        when(selection.getStonecuttingRecipe()).thenReturn(stone);
        listener.selectStonecutting(selection);
        verify(selection, never()).setCancelled(true);
        var view = mock(StonecutterView.class);
        when(view.getRecipes()).thenReturn(List.of(stone));
        var click = mock(InventoryClickEvent.class);
        when(click.getView()).thenReturn(view);
        when(click.getInventory()).thenReturn(cutter);
        when(click.getRawSlot()).thenReturn(1);
        when(click.getCurrentItem()).thenReturn(result);
        listener.takeResult(click);
        verify(click, never()).setCancelled(true);
        when(view.getSelectedRecipeIndex()).thenReturn(-1);
        listener.takeResult(click);
        verify(click).setCancelled(true);
        when(cutter.getInputItem()).thenReturn(broken);
        listener.selectStonecutting(selection);
        verify(selection).setCancelled(true);
    }

    @Test
    void collisionPreflightDoesNotRemoveTheOtherOwnersRecipe() {
        var other = new ShapelessRecipe(ID, result);
        installed.put(ID, other);
        var declaration = shapeless(ID, result, custom(SAMPLE));
        assertThrows(IllegalStateException.class, () -> install(declaration));
        assertSame(other, installed.get(ID));
        verifyNoInteractions(plugins);
        verify(server, never()).addRecipes(any());
        verify(server, never()).removeRecipes(any());
    }

    @Test
    void oldRecipeCopiesCannotReadTheRegistryAfterRestart() {
        install(shapeless(ID, result, custom(SAMPLE)));
        var old = assertInstanceOf(ShapelessRecipe.class, installed.get(ID)).getChoiceList().getFirst();
        assertTrue(old.test(custom));
        stations.close();
        items.close();
        assertFalse(old.test(custom));
        items.initialize(plugin);
        stations.initialize(plugin);
        var current = assertInstanceOf(ShapelessRecipe.class, installed.get(ID)).getChoiceList().getFirst();
        assertTrue(current.test(custom));
        assertFalse(old.test(custom));
    }

    @Test
    void partialBatchIsRolledBackAndNewRegistrationsCloseExactlyOnce() {
        doAnswer(call -> {
            Iterable<Recipe> batch = call.getArgument(0);
            var first = batch.iterator().next();
            installed.put(((Keyed) first).getKey(), first);
            return true;
        }).doAnswer(call -> {
            Iterable<Recipe> batch = call.getArgument(0);
            batch.forEach(recipe -> installed.put(((Keyed) recipe).getKey(), recipe));
            return true;
        }).when(server).addRecipes(any());
        var first = shapeless(ID, result, custom(SAMPLE));
        var second = shapeless(MIX, result, exact(plain));
        assertThrows(IllegalStateException.class, () -> install(first, second));
        assertTrue(installed.isEmpty());
        stations.initialize(plugin);
        assertEquals(2, installed.size());
        stations.close();
        stations.close();
        assertTrue(installed.isEmpty());
        verify(server, times(2)).removeRecipes(any());
    }
}
