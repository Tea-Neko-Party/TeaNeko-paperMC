package org.zexnocs.teaneko.mc.feature.workshop.processing;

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
import org.zexnocs.teaneko.mc.core.item.FoliaItemService;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemDefinition;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.PlanterCropFixture;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingRecipe.Machines.*;
import static org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingStock.EMPTY;

/**
 * 通过正式配方索引和收成身份，核对工作台、加工投料、装载验真与可拆工作层。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.9.0
 * @version MC-1.14.0
 */
class ProcessingContentTest {
    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        var materials = new ArrayList<>(List.of(Material.GLASS, Material.PAPER, Material.GRINDSTONE, Material.BREWING_STAND,
                Material.BARREL, Material.FLOWER_POT, Material.HOPPER, Material.COBBLESTONE, Material.GRAVEL,
                Material.BLAZE_POWDER, Material.BONE_MEAL, Material.STRING, Material.SUGAR, Material.WHEAT,
                Material.SAND, Material.GUNPOWDER, Material.SPIDER_EYE, Material.SPRUCE_LOG, Material.JUNGLE_LOG,
                Material.OAK_LOG, Material.BIRCH_LOG, Material.CHERRY_LOG, Material.POPLAR_LOG,
                Material.PURPLE_DYE, Material.COCOA_BEANS, Material.CHORUS_FRUIT, Material.FURNACE, Material.IRON_INGOT,
                Material.CHEST, Material.BLAST_FURNACE));
        for (var wood : Material.values()) {
            if (wood.name().endsWith("_PLANKS")) {
                materials.add(wood);
            }
        }
        for (var material : materials) {
            var item = mock(ItemType.class);
            doReturn(item).when(Registry.ITEM).get(material.getKey());
            when(material.asItemType().translationKey()).thenReturn("item.minecraft." + material.getKey().getKey());
        }
    }

    @Test
    void workbenchAndIndexedOperationsUseTheSameRealItems(@TempDir Path directory) {
        var content = new ProcessingContent(directory.toString());
        var workshop = mock(IWorkshop.class);
        var services = new ProcessingBlock.Assembly(workshop, mock(), content, mock(), mock(), mock(), mock());
        var extractor = new ProcessingBlock.Extractor(services);
        var definitions = new ArrayList<IFoliaItemDefinition>(List.of(extractor, new ProcessingBlock.Grinder(services),
                new ProcessingBlock.Smelter(services), new ProcessingBlock.StorageInterface(services)));
        for (var recipe : ProcessingRecipe.values()) {
            if (recipe.vanilla == null) {
                definitions.add(PlanterCropFixture.HARVESTS.get(recipe.ingredient));
            }
        }
        var pod = new NamespacedKey("teaneko", "foldstar_pod");
        definitions.add(PlanterCropFixture.ITEMS.stream()
                .filter(item -> item.key().equals(pod)).findFirst().orElseThrow());
        for (String id : List.of("paddle_wheel", "reed")) {
            var part = mock(IFoliaItemDefinition.class);
            when(part.key()).thenReturn(new NamespacedKey("teaneko", id));
            when(part.version()).thenReturn(1);
            when(part.createStack()).thenAnswer(call -> ItemStack.of(Material.PAPER));
            definitions.add(part);
        }
        var plugin = mock(JavaPlugin.class);
        when(plugin.namespace()).thenReturn("teanekomc");
        var stacks = new FoliaItemStackFixture();
        var items = new FoliaItemService(() -> definitions);
        var recipes = new FoliaRecipeService(() -> List.of(content), items);
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.of(any(Material.class)))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), 1, new HashMap<>()));
            factory.when(() -> ItemStack.of(any(Material.class), anyInt()))
                    .thenAnswer(call -> stacks.stack(call.getArgument(0), call.getArgument(1), new HashMap<>()));
            factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call -> stacks.restore(call.getArgument(0)));
            items.initialize(plugin);
            recipes.initialize(plugin);
            var machines = Map.of(GRINDER, List.of("teaneko:cat_tail_ear", "minecraft:grindstone", "minecraft:barrel"),
                    EXTRACTOR, List.of("teaneko:paddle_wheel", "teaneko:reed", "minecraft:hopper", "minecraft:glass",
                            "minecraft:flower_pot"),
                    SMELTER, List.of("teaneko:paddle_wheel", "minecraft:furnace", "minecraft:glass", "minecraft:iron_ingot"),
                    STORAGE_INTERFACE, List.of("teaneko:reed", "minecraft:iron_ingot", "minecraft:oak_planks"));
            for (var machine : machines.entrySet()) {
                var entry = recipes.producing(new IFoliaRecipeItem.Registered(machine.getKey())).getFirst();
                var recipe = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
                assertEquals(FoliaStationRecipe.Station.SHAPELESS, recipe.station());
                assertTrue(recipe.requiresWorkbench());
                var inputs = new ArrayList<String>();
                for (int index = 0; index < recipe.inputs().size(); index++) {
                    var examples = entry.examples(index);
                    var stack = examples.getFirst();
                    if (examples.size() > 1) {
                        assertTrue(entry.matches(index, ItemStack.of(Material.POPLAR_PLANKS)));
                        stack = ItemStack.of(Material.OAK_PLANKS);
                        assertTrue(entry.matches(index, stack));
                    }
                    inputs.add(items.keyOf(stack).orElse(stack.getType().getKey()).asString());
                }
                assertEquals(machine.getValue().stream().sorted().toList(), inputs.stream().sorted().toList());
            }
            var expected = Map.ofEntries(
                    Map.entry("cobblestone", Material.GRAVEL), Map.entry("gravel", Material.SAND),
                    Map.entry("fire_ear", Material.GUNPOWDER), Map.entry("bone_tuft", Material.BONE_MEAL),
                    Map.entry("foldstar_bean", Material.PURPLE_DYE),
                    Map.entry("dream_cocoon", Material.SPIDER_EYE), Map.entry("brine_sugar", Material.SUGAR),
                    Map.entry("cat_tail_ear", Material.WHEAT), Map.entry("spruce_core", Material.SPRUCE_LOG),
                    Map.entry("jungle_core", Material.JUNGLE_LOG), Map.entry("oak_core", Material.OAK_LOG),
                    Map.entry("birch_core", Material.BIRCH_LOG), Map.entry("cherry_core", Material.CHERRY_LOG),
                    Map.entry("poplar_core", Material.POPLAR_LOG));
            var display = new ProcessingDisplay(content.messages, false);
            var directoryData = recipes.catalog();
            int checked = 0;
            for (var rule : List.of(content.grinderProduction(items), content.extractorProduction(items))) {
                assertEquals(rule.machine().equals(GRINDER) ? 5 : 9, recipes.recipes(rule.machine()).size());
                var usages = recipes.browse(new IFoliaRecipeItem.Registered(rule.machine())).using();
                var published = directoryData.rules().stream()
                        .filter(entry -> entry.scope().equals(rule.machine().asString())).toList();
                assertEquals(recipes.recipes(rule.machine()).size(), published.size());
                assertEquals(usages.stream().map(entry -> entry.recipe().id().asString()).toList(),
                        published.stream().map(entry -> entry.id()).toList());
                for (var declaration : recipes.recipes(rule.machine())) {
                    var input = recipes.entries().get(declaration.id()).examples(0).getFirst();
                    var recipe = ProcessingRecipe.identify(rule.machine(), input, items);
                    assertNotNull(recipe);
                    var output = expected.get(recipe.ingredient.getKey());
                    assertEquals(output, declaration.outputs().getFirst().getType());
                    boolean core = switch (output) {
                        case SPRUCE_LOG, JUNGLE_LOG, OAK_LOG, BIRCH_LOG, CHERRY_LOG, POPLAR_LOG -> true;
                        default -> false;
                    };
                    int amount = output == Material.SUGAR || core ? 3 : 1;
                    assertEquals(amount, declaration.outputs().getFirst().getAmount());
                    var exported = published.stream().filter(entry -> entry.id().equals(declaration.id().asString()))
                            .findFirst().orElseThrow();
                    int source = exported.inputs().getFirst().alternatives().getFirst();
                    assertEquals(recipe.ingredient.asString(), directoryData.items().get(source).key());
                    var product = exported.outputs().getFirst();
                    assertEquals(output.getKey().asString(), directoryData.items().get(product.item()).key());
                    assertEquals(amount, product.amount());
                    var active = EMPTY.accept(ProcessingStock.Feed.of(recipe, input, null), 1, 0);
                    rule.validateLoad(active);
                    assertSame(active, rule.advanceTo(active, 7999));
                    var done = rule.advanceTo(active, 8000);
                    rule.validateLoad(done);
                    assertEquals(output, done.product().item(1).getType());
                    assertEquals(amount, done.productCount());
                    assertEquals(0, done.inputCount());
                    if (core) {
                        verifyCore(recipes, items, rule, input, active, done, output);
                    }
                    display.recipe(recipe, 0);
                    display.recipe(recipe, 8);
                    checked++;
                }
            }
            assertEquals(expected.size(), checked);
            var bean = new NamespacedKey("teaneko", "foldstar_bean");
            var uses = recipes.browse(new IFoliaRecipeItem.Registered(bean)).using();
            assertEquals(1, uses.size());
            var grinding = uses.getFirst();
            assertEquals("teaneko:grinder/foldstar_bean", grinding.recipe().id().asString());
            assertEquals(uses, recipes.producing(new IFoliaRecipeItem.Vanilla(Material.PURPLE_DYE)));
            assertEquals(1, grinding.recipe().inputs().getFirst().amount());
            assertTrue(grinding.recipe().inputs().getFirst().consumed());
            assertTrue(grinding.matches(0, items.create(bean, 1)));
            assertFalse(grinding.matches(0, items.create(pod, 1)));
            assertFalse(grinding.matches(0, ItemStack.of(Material.COCOA_BEANS)));
            assertFalse(grinding.matches(0, ItemStack.of(Material.PAPER)));
            assertNull(ProcessingRecipe.identify(EXTRACTOR, items.create(bean, 1), items));
            var impostor = ItemStack.of(Material.PAPER);
            assertNull(ProcessingRecipe.identify(EXTRACTOR, impostor, items));
            var cocoon = items.create(ProcessingRecipe.DREAM_COCOON.ingredient, 1);
            assertNull(ProcessingRecipe.identify(GRINDER, cocoon, items));
            var wrong = new ProcessingStock.Feed(ProcessingRecipe.BRINE_SUGAR, StackSample.of(cocoon),
                    StackSample.of(ItemStack.of(Material.SUGAR)));
            assertThrows(IWorkshopProduction.InvalidStateException.class,
                    () -> content.extractorProduction(items).validateLoad(EMPTY.accept(wrong, 1, 0)));

            var instance = new FoliaBlockInstance(EXTRACTOR, UUID.randomUUID(), Material.GLASS);
            var ref = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 0, 64, 0), EXTRACTOR,
                    instance.instanceId(), UUID.randomUUID());
            when(workshop.find(instance.instanceId())).thenReturn(ref);
            when(workshop.online(ref)).thenReturn(true);
            var intake = new ProcessingInput(workshop, items);
            var ear = StackSample.of(items.create(ProcessingRecipe.CAT_TAIL_EAR.ingredient, 1));
            when(workshop.read(ref, ProcessingRecords.FIELD, ProcessingStock.class, EMPTY)).thenReturn(EMPTY);
            var dry = IndustryStock.initial(EXTRACTOR);
            when(workshop.read(ref, IndustryRecords.FIELD, IndustryStock.class, dry)).thenReturn(dry);
            var wheat = intake.inspect(ref, ear);
            assertEquals("teaneko:extractor/cat_tail_ear", wheat.recipe().asString());
            assertEquals(Material.WHEAT, wheat.result().item(1).getType());
            var edit = mock(IWorkshopEdit.class);
            when(edit.read(ref, ProcessingRecords.FIELD, ProcessingStock.class, EMPTY)).thenReturn(EMPTY);
            when(edit.read(ref, IndustryRecords.FIELD, IndustryStock.class, dry)).thenReturn(dry);
            assertEquals(0, intake.receive(edit, ref, ear, ProcessingRecipe.BRINE_SUGAR.id(), 8, 1));
            verify(edit, never()).write(any(), anyString(), any());
            assertEquals(1, intake.receive(edit, ref, ear, wheat.recipe(), 8, 1));
            var wet = IndustryStock.empty(IndustryStock.Line.SPRING);
            when(workshop.read(ref, IndustryRecords.FIELD, IndustryStock.class, dry)).thenReturn(wet);
            when(edit.read(ref, IndustryRecords.FIELD, IndustryStock.class, dry)).thenReturn(wet);
            assertEquals(0, intake.inspect(ref, ear).space());
            assertEquals(0, intake.receive(edit, ref, ear, wheat.recipe(), 8, 1));
            when(workshop.read(ref, IndustryRecords.FIELD, IndustryStock.class, dry)).thenReturn(dry);
            var feed = ProcessingStock.Feed.of(ProcessingRecipe.DREAM_COCOON, cocoon, null);
            var active = EMPTY.accept(feed, 1, 0);
            var blocked = new ProcessingStock(1, 0, feed, 1, StackSample.of(ItemStack.of(Material.SUGAR)),
                    1, 1, 1, Long.MAX_VALUE);
            when(workshop.read(ref, ProcessingRecords.FIELD, ProcessingStock.class, EMPTY))
                    .thenReturn(EMPTY, active, blocked, content.extractorProduction(items).advanceTo(active, 8000));
            assertNull(extractor.view(mock(), instance).detail());
            assertNotNull(extractor.view(mock(), instance).detail());
            assertNull(extractor.view(mock(), instance).detail());
            assertNull(extractor.view(mock(), instance).detail());
        } finally {
            recipes.close();
            items.close();
        }
    }

    /** 同一次登记应给原木提供一条单格手工方和一条提取途径，两种途径都只收真实木芯。 */
    private static void verifyCore(FoliaRecipeService recipes, FoliaItemService items, ProcessingCycle rule,
                                   ItemStack input, ProcessingStock active, ProcessingStock done, Material output) {
        assertEquals(EXTRACTOR, rule.machine());
        assertNull(ProcessingRecipe.identify(GRINDER, input, items));
        var paths = recipes.producing(new IFoliaRecipeItem.Vanilla(output));
        assertEquals(2, paths.size());
        var renamed = input.clone();
        renamed.editMeta(meta -> meta.displayName(Component.text("铁砧改名")));
        var mixed = input.clone();
        mixed.editMeta(meta -> meta.getPersistentDataContainer().set(
                ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, new byte[]{1}));
        var previous = input.clone();
        previous.editMeta(meta -> meta.itemName(Component.text("旧版收成名")));
        assertNull(ProcessingRecipe.identify(EXTRACTOR, renamed, items));
        assertNull(ProcessingRecipe.identify(EXTRACTOR, mixed, items));
        var amounts = new ArrayList<Integer>();
        for (var entry : paths) {
            var recipe = entry.recipe();
            assertEquals(1, recipe.inputs().size());
            var ingredient = recipe.inputs().getFirst();
            assertEquals(1, ingredient.amount());
            assertTrue(ingredient.consumed());
            assertTrue(entry.matches(0, input));
            assertTrue(entry.matches(0, previous));
            assertFalse(entry.matches(0, renamed));
            assertFalse(entry.matches(0, mixed));
            assertFalse(entry.matches(0, ItemStack.of(Material.PAPER)));
            var result = recipe.outputs().getFirst();
            assertEquals(output, result.getType());
            amounts.add(result.getAmount());
            if (recipe instanceof FoliaStationRecipe manual) {
                assertFalse(manual.requiresWorkbench());
                assertEquals(FoliaStationRecipe.Station.SHAPELESS, manual.station());
                assertEquals(1, result.getAmount());
            } else {
                assertEquals(3, result.getAmount());
            }
        }
        assertEquals(List.of(1, 3), amounts.stream().sorted().toList());

        var other = StackSample.of(ItemStack.of(output == Material.OAK_LOG ? Material.BIRCH_LOG : Material.OAK_LOG));
        var incompatible = new ProcessingStock(1, 0, active.feed(), 2, other, 1, 2, 2, Long.MAX_VALUE);
        rule.validateLoad(incompatible);
        assertSame(incompatible, rule.advanceTo(incompatible, 16000));
        var restart = rule.takeProduct(incompatible, 1, 16000);
        assertSame(restart, rule.advanceTo(restart, 23999));
        assertEquals(3, rule.advanceTo(restart, 24000).productCount());

        var blocked = new ProcessingStock(2, 0, active.feed(), 2, done.product(), 62, 0, 0, Long.MAX_VALUE);
        assertSame(blocked, rule.advanceTo(blocked, 16000));
        var resumed = rule.takeProduct(blocked, 1, 16000);
        assertEquals(24000, resumed.nextAt());
        var full = rule.advanceTo(resumed, 32000);
        assertEquals(64, full.productCount());
        assertEquals(1, full.inputCount());
        assertEquals(1, full.available());
        assertEquals(Long.MAX_VALUE, full.nextAt());
        var finished = rule.advanceTo(rule.takeProduct(full, 64, 32000), 40000);
        assertEquals(3, finished.productCount());
        assertEquals(0, finished.inputCount());
        assertEquals(0, finished.remaining());
    }
}
