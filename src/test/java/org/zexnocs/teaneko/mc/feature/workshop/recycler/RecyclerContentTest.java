package org.zexnocs.teaneko.mc.feature.workshop.recycler;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.ItemType;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.content.FoliaContentTestFixture;
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.feature.breeding.CropTestData;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.PlanterCropFixture;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerInputs.Ingredient;

import java.nio.file.Path;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.AMBER;
import static org.zexnocs.teaneko.mc.feature.workshop.recycler.RecyclerRecords.MACHINE;

/**
 * 从真实作物、物品服务与配方目录检查原料识别、芽珀装载、工作台选项与用途反查。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class RecyclerContentTest {
    @BeforeAll
    static void materials() {
        FoliaMenuTypeFixture.initialize();
        var keys = new HashSet<NamespacedKey>();
        for (var material : List.of(Material.PAPER, Material.COMPOSTER, Material.HOPPER, Material.GLASS,
                Material.HONEYCOMB, Material.WHEAT, Material.BONE_MEAL, Material.WHEAT_SEEDS, Material.DANDELION,
                Material.TORCHFLOWER_SEEDS, Material.BEETROOT_SEEDS, Material.PUMPKIN_SEEDS, Material.MELON_SEEDS,
                Material.CARROT, Material.POTATO, Material.MOSS_CARPET, Material.OXEYE_DAISY, Material.PINK_TULIP,
                Material.GHAST_TEAR, Material.BLAZE_POWDER, Material.SLIME_BALL, Material.BEETROOT, Material.PUMPKIN,
                Material.MELON_SLICE, Material.SUGAR, Material.OAK_FENCE_GATE, Material.GLASS_BOTTLE)) {
            keys.add(material.getKey());
        }
        for (var row : HybridFile.bundled().species().values()) {
            var binding = row.binding();
            if (binding.menuFallback() != null) {
                keys.add(binding.menuFallback());
            }
            if (binding.product() != null && binding.product().menuFallback() != null) {
                keys.add(binding.product().menuFallback());
            }
        }
        for (var key : keys) {
            var type = mock(ItemType.class);
            when(type.translationKey()).thenReturn("item.minecraft." + key.getKey());
            doReturn(type).when(Registry.ITEM).get(key);
        }
    }

    @Test
    void allSeedBagsAndPlainHarvestsAreIdentifiedWithoutAcceptingLookalikes(@TempDir Path directory) {
        var content = new RecyclerContent(directory.toString());
        var machine = new RecyclerBlock(mock(), mock(), content);
        var definitions = new ArrayList<IFoliaItemDefinition>();
        for (var item : PlanterCropFixture.ITEMS) {
            if (item instanceof ICropSeedItem || PlanterCropFixture.HARVESTS.containsKey(item.key())) {
                definitions.add(item);
            }
        }
        for (var part : List.of("paddle_wheel", "reed")) {
            var definition = mock(IFoliaItemDefinition.class);
            when(definition.key()).thenReturn(new NamespacedKey("teaneko", part));
            when(definition.version()).thenReturn(1);
            when(definition.createStack()).thenAnswer(call -> ItemStack.of(Material.PAPER));
            definitions.add(definition);
        }
        definitions.add(machine);
        definitions.add(content);
        var catalog = FoliaContentTestFixture.catalog(definitions.toArray());
        var items = new FoliaItemService(catalog);
        var recipes = new FoliaRecipeService(catalog, items);
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        var stacks = new FoliaItemStackFixture();
        var breeding = CropTestData.breeding();
        var inputs = new RecyclerInputs(breeding, items);
        try (breeding; var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.of(any(Material.class), anyInt()))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), call.getArgument(1), new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any()))
                    .thenAnswer(call -> stacks.restore(call.getArgument(0)));
            items.initialize(plugin);
            inputs.initialize(plugin);
            int vanilla = 0;
            int registered = 0;
            for (var key : breeding.seedKeys()) {
                var type = breeding.species(key);
                var initial = type.initial();
                var seed = items.create(key, 1);
                var value = new RecyclerValue(-1, initial.growth(), initial.yield(), initial.resistance());
                assertEquals(new Ingredient(value, initial.potential()), inputs.identify(seed), key.asString());
                var harvest = type.product().factory().apply(items, 1);
                var product = new Ingredient(new RecyclerValue(type.tier(), 0, 0, 0), 0);
                assertEquals(product, inputs.identify(harvest), key.asString());
                harvest.editMeta(meta -> {
                    meta.itemName(Component.text("旧收成"));
                    meta.lore(List.of(Component.text("旧说明")));
                });
                if (items.hasIdentity(harvest)) {
                    registered++;
                    assertEquals(product, inputs.identify(harvest), key.asString());
                    assertEquals(Component.text("旧收成"), harvest.getItemMeta().itemName());
                    assertEquals(List.of(Component.text("旧说明")), harvest.getItemMeta().lore());
                } else {
                    vanilla++;
                    assertNull(inputs.identify(harvest));
                }
                harvest.editMeta(meta -> meta.displayName(Component.text("改名")));
                assertNull(inputs.identify(harvest));
            }
            assertEquals(17, vanilla);
            assertEquals(18, registered);
            verifyDamagedHarvest(items, inputs, plugin);
            var wheat = breeding.starter(Material.WHEAT_SEEDS).orElseThrow();
            var custom = new CropStrain(wheat.species(), 21, wheat.baseSeconds(), 200, 100, 1, Map.of("limit", 3));
            var bag = ICropSeedItem.create(items, breeding.species(wheat.species()), custom, 2,
                    PlanterCropFixture.LABELS);
            var actual = new Ingredient(new RecyclerValue(-1, 200, 100, 1), 21);
            assertEquals(actual, inputs.identify(bag));
            bag.editMeta(meta -> {
                meta.itemName(Component.text("旧麦种"));
                meta.lore(List.of(Component.text("旧版特性")));
            });
            assertEquals(actual, inputs.identify(bag));
            bag.editPersistentDataContainer(data -> data.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY,
                    new byte[]{1, 2, 3}));
            assertNull(inputs.identify(bag));
            var corrupt = ItemStack.of(Material.WHEAT);
            corrupt.editPersistentDataContainer(data -> data.set(new NamespacedKey(plugin, "item/version"),
                    PersistentDataType.INTEGER, 1));
            assertNull(inputs.identify(corrupt));
            assertNull(inputs.identify(items.create(MACHINE, 1)));
            var amber = items.create(AMBER, 64);
            assertEquals(Material.PAPER, amber.getType());
            assertEquals(64, amber.getAmount());
            assertNull(inputs.identify(amber));
            var cycle = new RecyclerCycle(items);
            var stock = new RecyclerStock(1, 123, StackSample.of(amber), 64);
            cycle.validateLoad(stock);
            assertSame(stock, cycle.advanceTo(stock, Long.MAX_VALUE));
            assertEquals(stock.withdraw(3), cycle.takeProduct(stock, 3, 0));
            assertThrows(IWorkshopProduction.InvalidStateException.class, () -> cycle.validateLoad(
                    new RecyclerStock(1, 123, StackSample.of(items.create(wheat.species(), 1)), 1)));
            var instance = new FoliaBlockInstance(MACHINE, UUID.randomUUID(), Material.GLASS);
            assertNull(machine.view(mock(), instance).detail());
            assertEquals("materials", items.recipeCategories().get(AMBER));
            assertEquals("machines", items.recipeCategories().get(MACHINE));
            recipes.initialize(plugin);
            verifyRecipe(recipes, items);
        } finally {
            inputs.close();
            recipes.close();
            items.close();
            catalog.close();
        }
    }

    /** 专属主产物可沿用旧文字，但模型、身份、版本和额外数据不能绕过素样品核对。 */
    private static void verifyDamagedHarvest(FoliaItemService items, RecyclerInputs inputs, JavaPlugin plugin) {
        var key = new NamespacedKey("teaneko", "spruce_core");
        var old = items.create(key, 1);
        old.editMeta(meta -> meta.lore(List.of(Component.text("旧版木芯"))));
        assertNotNull(inputs.identify(old));
        var differentModel = old.clone();
        differentModel.editMeta(meta -> meta.setItemModel(AMBER));
        assertNull(inputs.identify(differentModel));
        var extra = old.clone();
        extra.editPersistentDataContainer(data -> data.set(new NamespacedKey("test", "extra"),
                PersistentDataType.INTEGER, 1));
        assertNull(inputs.identify(extra));
        var strain = old.clone();
        strain.editPersistentDataContainer(data -> data.set(ICropSeedItem.STRAIN,
                PersistentDataType.BYTE_ARRAY, new byte[]{42}));
        assertNull(inputs.identify(strain));
        var wrongVersion = old.clone();
        wrongVersion.editPersistentDataContainer(data -> data.set(new NamespacedKey(plugin, "item/version"),
                PersistentDataType.INTEGER, items.definitionVersion(key) + 1));
        assertNull(inputs.identify(wrongVersion));
        var wrongMaterial = ItemStack.of(Material.WHEAT);
        wrongMaterial.editPersistentDataContainer(data -> {
            data.set(new NamespacedKey(plugin, "item/type"), PersistentDataType.STRING, key.asString());
            data.set(new NamespacedKey(plugin, "item/version"), PersistentDataType.INTEGER,
                    items.definitionVersion(key));
        });
        assertNull(inputs.identify(wrongMaterial));
    }

    /** 三个二选一格共同构成八种搭配。各格的全部示例都必须能反查且不能补别的格。 */
    private static void verifyRecipe(FoliaRecipeService recipes, FoliaItemService items) {
        assertTrue(recipes.producing(new IFoliaRecipeItem.Registered(AMBER)).isEmpty());
        assertTrue(recipes.using(new IFoliaRecipeItem.Registered(AMBER)).isEmpty());
        var matches = recipes.producing(new IFoliaRecipeItem.Registered(MACHINE));
        assertEquals(1, matches.size());
        var entry = matches.getFirst();
        var recipe = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
        assertTrue(recipe.requiresWorkbench());
        assertEquals(FoliaStationRecipe.Station.SHAPELESS, recipe.station());
        var groups = new HashSet<Set<String>>();
        for (int slot = 0; slot < recipe.inputs().size(); slot++) {
            var options = new HashSet<String>();
            for (var example : entry.examples(slot)) {
                var key = items.keyOf(example);
                options.add(key.orElse(example.getType().getKey()).getKey());
                var query = key.<IFoliaRecipeItem>map(IFoliaRecipeItem.Registered::new)
                        .orElseGet(() -> new IFoliaRecipeItem.Vanilla(example.getType()));
                assertEquals(matches, recipes.using(query));
            }
            assertTrue(groups.add(options));
        }
        assertEquals(Set.of(Set.of("paddle_wheel"), Set.of("reed"), Set.of("composter"), Set.of("hopper"),
                Set.of("fire_ear"), Set.of("bone_tuft"), Set.of("spruce_core", "jungle_core"),
                Set.of("air_bladder", "dream_cocoon"), Set.of("brine_sugar", "gel_bead")), groups);
        for (int choice = 0; choice < 8; choice++) {
            var matrix = new ArrayList<>(List.of(ItemStack.of(Material.HOPPER), ItemStack.of(Material.COMPOSTER)));
            for (String key : List.of("reed", "paddle_wheel", "bone_tuft", "fire_ear",
                    (choice & 1) == 0 ? "spruce_core" : "jungle_core",
                    (choice & 2) == 0 ? "air_bladder" : "dream_cocoon",
                    (choice & 4) == 0 ? "brine_sugar" : "gel_bead")) {
                matrix.add(items.create(new NamespacedKey("teaneko", key), 1));
            }
            var matched = new HashSet<Integer>();
            for (var item : matrix) {
                int matchesForItem = 0;
                for (int input = 0; input < recipe.inputs().size(); input++) {
                    if (entry.matches(input, item)) {
                        assertTrue(matched.add(input));
                        matchesForItem++;
                    }
                }
                assertEquals(1, matchesForItem);
            }
            assertEquals(9, matched.size());
        }
    }
}
