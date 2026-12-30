package org.zexnocs.teaneko.mc.feature.workshop.planter;

import io.papermc.paper.event.player.PlayerInventorySlotChangeEvent;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopProduction.InvalidStateException;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Mother;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Preview;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import tools.jackson.databind.json.JsonMapper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.GZIPInputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status.*;

/**
 * 用真实育种物品、身份服务和可恢复的物品副本核对栽培盆配方与基础盆的生命周期、结算和库存。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
class PlanterCycleTest extends PlanterTestFixture {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private State restore(State state) {
        var decoded = JSON.readValue(JSON.writeValueAsBytes(state), State.class);
        cycle.validateLoad(decoded);
        assertEquals(state, decoded);
        return decoded;
    }

    @Test
    void workbenchRecipesPublishBothDirectionsAndProtectRegisteredIngredients() {
        var recipes = new FoliaRecipeService(() -> List.of(content::recipes), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            var categories = Map.of(PlanterContent.PLANTER, "machines", PlanterContent.HERBICIDE, "supplies",
                    PlanterContent.POWERED, "machines", PlanterContent.AUTO, "machines",
                    PlanterContent.FERTILIZER, "modules", PlanterContent.GLEANER, "modules",
                    PlanterContent.WEEDER, "modules", PlanterContent.COUNTER, "modules",
                    PlanterContent.JOINT, "modules", PlanterContent.RESERVE, "modules");
            assertEquals(categories.keySet(), recipes.entries().keySet());
            for (var item : content.items()) {
                var product = new IFoliaRecipeItem.Registered(item.key());
                var entries = recipes.browse(product).producing();
                assertEquals(1, entries.size());
                var recipe = assertInstanceOf(FoliaStationRecipe.class, entries.getFirst().recipe());
                assertTrue(recipe.requiresWorkbench());
                assertEquals(1, recipe.outputs().getFirst().getAmount());
                assertEquals("neko_tech", items.modelCategories().get(item.key()));
                assertEquals(categories.get(item.key()), items.recipeCategories().get(item.key()));
                assertEquals(2, product.icon(items).getItemMeta().lore().size());
            }
            var planter = recipes.using(new IFoliaRecipeItem.Registered(PlanterContent.EAR)).getFirst();
            assertEquals(PlanterContent.PLANTER, planter.recipe().id());
            var shaped = assertInstanceOf(FoliaStationRecipe.class, planter.recipe());
            assertEquals(List.of("E", "D", "C"), shaped.shape());
            assertTrue(planter.matches(0, items.create(PlanterContent.EAR, 1)));
            assertFalse(planter.matches(0, items.create(TWIN, 1)));
            assertFalse(planter.matches(0, ItemStack.of(Material.PAPER)));
            assertTrue(planter.matches(1, ItemStack.of(Material.DIRT)));
            assertTrue(planter.matches(2, ItemStack.of(Material.COMPOSTER)));
            var reedUses = recipes.using(new IFoliaRecipeItem.Registered(REED));
            assertEquals(Set.of(PlanterContent.FERTILIZER, PlanterContent.GLEANER, PlanterContent.WEEDER,
                    PlanterContent.COUNTER, PlanterContent.POWERED, PlanterContent.AUTO,
                    PlanterContent.JOINT, PlanterContent.RESERVE),
                    Set.copyOf(reedUses.stream().map(entry -> entry.recipe().id()).toList()));
            var weeder = recipes.using(new IFoliaRecipeItem.Registered(PlanterContent.HERBICIDE)).getFirst();
            assertEquals(PlanterContent.WEEDER, weeder.recipe().id());
            var shears = ItemStack.of(Material.SHEARS);
            assertTrue(weeder.matches(1, shears));
            var joint = recipes.entries().get(PlanterContent.JOINT);
            assertTrue(joint.matches(3, shears));
            shears.editMeta(meta -> meta.displayName(Component.text("私人物品")));
            assertFalse(weeder.matches(1, shears));
            assertFalse(joint.matches(3, shears));
            assertFalse(recipes.entries().get(PlanterContent.COUNTER).matches(3, items.create(TWIN, 1)));
        } finally {
            recipes.close();
        }
    }

    @Test
    void upgradesAndModulesKeepSeparateCoreChoicesAndConsumeTheRightParts() {
        var recipes = new FoliaRecipeService(() -> List.of(content::recipes), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            var second = List.of("spruce_core", "jungle_core");
            var third = List.of("oak_core", "birch_core", "cherry_core", "poplar_core");
            var expected = Map.of(
                    PlanterContent.POWERED, List.of("planter", "paddle_wheel", "reed", "spruce_core", "spruce_core",
                            "air_bladder", "air_bladder"),
                    PlanterContent.AUTO, List.of("powered_planter", "reed", "reed", "reed", "reed", "oak_core",
                            "oak_core", "bud_amber", "bud_amber"),
                    PlanterContent.JOINT, List.of("paddle_wheel", "reed", "piston", "shears", "spruce_core",
                            "spruce_core", "bud_amber"),
                    PlanterContent.RESERVE, List.of("reed", "hopper", "copper_ingot", "air_bladder", "air_bladder",
                            "gel_bead", "bud_amber"));
            var catalog = recipes.catalog();
            for (var row : expected.entrySet()) {
                var entry = recipes.entries().get(row.getKey());
                var rule = catalog.rules().stream().filter(it -> it.id().equals(row.getKey().asString()))
                        .findFirst().orElseThrow();
                var recipe = assertInstanceOf(FoliaStationRecipe.class, entry.recipe());
                assertEquals(FoliaStationRecipe.Station.SHAPELESS, recipe.station());
                assertEquals(row.getValue().size(), rule.inputs().size());
                for (int slot = 0; slot < rule.inputs().size(); slot++) {
                    var example = entry.examples(slot).getFirst();
                    var part = row.getValue().get(slot);
                    assertEquals(part, items.keyOf(example).orElse(example.getType().getKey()).getKey());
                    if (!part.endsWith("_core")) {
                        continue;
                    }
                    var cores = row.getKey().equals(PlanterContent.AUTO) ? third : second;
                    var options = rule.inputs().get(slot).alternatives().stream()
                            .map(index -> catalog.items().get(index).key()).toList();
                    assertEquals(cores.stream().map(id -> "teaneko:" + id).toList(), options);
                    for (var core : cores) {
                        var key = new NamespacedKey("teaneko", core);
                        assertTrue(entry.matches(slot, items.create(key, 1)));
                        assertTrue(recipes.browse(new IFoliaRecipeItem.Registered(key)).using().contains(entry));
                    }
                    assertFalse(entry.matches(slot, ItemStack.of(Material.PAPER)));
                    assertFalse(entry.matches(slot, items.create(TWIN, 1)));
                }
            }
            var powered = recipes.entries().get(PlanterContent.POWERED);
            var auto = recipes.entries().get(PlanterContent.AUTO);
            assertFalse(powered.matches(0, items.create(PlanterContent.AUTO, 1)));
            assertFalse(auto.matches(0, items.create(PlanterContent.PLANTER, 1)));
            assertFalse(powered.matches(3, sample("oak_core").item(1)));
            assertFalse(powered.matches(3, ItemStack.of(Material.SPRUCE_LOG)));
            assertFalse(auto.matches(5, ItemStack.of(Material.OAK_LOG)));
            assertFalse(auto.matches(6, sample("spruce_core").item(1)));
            assertFalse(auto.matches(8, sample("gel_bead").item(1)));
        } finally {
            recipes.close();
        }
    }

    @Test
    void guideRequiresTheRealSlotAndAppearsOncePerPlayer() {
        var guide = new PlanterGuide(items, content);
        var event = mock(PlayerInventorySlotChangeEvent.class);
        var player = mock(Player.class);
        var inventory = mock(PlayerInventory.class);
        var data = ItemStack.of(Material.PAPER).getItemMeta().getPersistentDataContainer();
        var ear = items.create(PlanterContent.EAR, 1);
        var seed = items.create(TWIN, 1);
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(player.getInventory()).thenReturn(inventory);
        when(inventory.getSize()).thenReturn(41);
        when(event.getPlayer()).thenReturn(player);
        when(event.getNewItemStack()).thenReturn(ear);
        var dew = sample("night_dew").item(1);
        when(inventory.getItem(0)).thenReturn(seed, dew, ear);
        guide.onSlotChange(event);
        guide.onSlotChange(event);
        verify(player, never()).sendMessage(any(Component.class));
        guide.onSlotChange(event);
        new PlanterGuide(items, content).onSlotChange(event);
        verify(player).sendMessage(any(Component.class));
        verify(player).discoverRecipe(PlanterContent.PLANTER);
        var basic = items.create(PlanterContent.PLANTER, 1);
        var powered = items.create(PlanterContent.POWERED, 1);
        when(event.getNewItemStack()).thenReturn(basic, powered, powered);
        when(inventory.getItem(0)).thenReturn(basic, basic, powered);
        guide.onSlotChange(event);
        verify(player).discoverRecipe(PlanterContent.POWERED);
        guide.onSlotChange(event);
        verify(player, never()).discoverRecipe(PlanterContent.AUTO);
        guide.onSlotChange(event);
        verify(player).discoverRecipe(PlanterContent.AUTO);
        verify(player).discoverRecipes(List.of(PlanterContent.JOINT, PlanterContent.RESERVE));
        verify(player).sendMessage(any(Component.class));
    }

    @Test
    void seedyStillCostsTimeAndPlumpContributesToTheReducedRate() {
        var ready = seed(new CropStrain(TWIN, 21, 180, 100, 100, 200, Map.of("seedy", 1, "plump", 3)));
        assertEquals(198_000, cycle.duration(ready));
        assertEquals(0.42, cycle.extraYield(ready), 1e-9);
    }

    @Test
    void seedPreviewUsesRealRoomButComparisonUsesEmptyStorageAndUnspentFertilizer() {
        var wheat = new NamespacedKey("teaneko", "fire_wheat");
        var current = seed(new CropStrain(wheat, 21, 200, 25, 15, 200, Map.of())).mother();
        var candidate = seed(new CropStrain(wheat, 21, 200, 28, 14, 200, Map.of())).mother().original();
        var joint = install(State.empty(PlanterContent.AUTO), "joint");
        var feeder = cycle.apply(joint, PUT_PLUGIN, sample("planter_fertilizer"), 1, 0, 1).state();
        var setup = cycle.apply(feeder, PUT_PLUGIN, sample("planter_reserve"), 1, 0, 2).state();
        var full = new State(2, 0, 0, 0, IDLE, null, null, false, Module.NONE,
                null, true, false, 1, 0, null, 0, current.product(), 64, setup.rack());
        var quote = cycle.apply(full, PUT_SEED, current.original(), 1, 0).state();
        assertEquals(new Preview(0, 0, 0), cycle.preview(quote));
        var room = cycle.takeProduct(full, 1, 0);
        var waiting = cycle.apply(room, PUT_SEED, current.original(), 1, 0).state();
        assertEquals(new Preview(1, 352_000, 1), cycle.preview(waiting));

        var fed = cycle.apply(room, PUT_SUPPLY, sample("nitrophosphate"), 1, 0, 2).state();
        var offered = cycle.apply(fed, PUT_SEED, current.original(), 1, 0).state();
        var running = cycle.apply(fed, PUT_SEED_AUTO, current.original(), 1, 0).state();
        assertEquals(new Preview(running.round().shares(), running.round().duration(), 0), cycle.preview(offered));
        var compared = cycle.compare(running, candidate);
        assertEquals(new Preview(2, 352_000, 1), compared.current());
        assertEquals(new Preview(1, 337_379, 1), compared.candidate());
        assertFalse(compared.incompatible());
        assertTrue(cycle.compare(running, sample("cat_tail")).incompatible());

        var normal = act(waiting, TOGGLE_FERTILIZER, 0);
        var faster = seed(new CropStrain(wheat, 21, 200, 28, 15, 200, Map.of())).mother().original();
        var originalSpeed = cycle.compare(normal, faster);
        assertEquals(new Preview(2, 440_000, 0), originalSpeed.current());
        assertEquals(new Preview(2, 421_723, 0), originalSpeed.candidate());
    }

    @ParameterizedTest
    @CsvSource({"62,0,64", "63,0,64", "63,1,64"})
    void onlyRealSpaceAtMaturityCanHoldTheSecondItem(int count, int take, int expected) {
        var ready = seed(new CropStrain(TWIN, 11, 180, 100, 100, 100, Map.of()));
        var stock = new State(1, 0, 0, 0, IDLE, ready.mother(), null, false, Module.NONE,
                null, false, false, 1, 0, null, 0, ready.mother().product(), count);
        var running = act(stock, RESUME, 0);
        if (take > 0) {
            running = cycle.takeProduct(running, take, 179_999);
        }
        var full = cycle.advanceTo(restore(running), 180_000);
        assertEquals(expected, full.productCount());
        assertEquals(FULL, full.status());
        var stopped = act(full, STOP, 180_001);
        assertEquals(IDLE, cycle.takeProduct(stopped, 1, 180_002).status());
    }

    @Test
    void fullBufferDoesNotCountAsAnotherRoundAndTheCounterIsBounded() {
        var ready = seed(new CropStrain(TWIN, 11, 180, 100, 100, 100, Map.of()));
        var quota = act(install(ready, "counter"), TOGGLE_BATCH, 0);
        assertEquals(0, cycle.apply(quota, MINUS_EIGHT, null, 1, 0).amount());
        for (int index = 0; index < 8; index++) {
            quota = act(quota, PLUS_EIGHT, 0);
        }
        assertEquals(64, quota.target());
        assertEquals(0, cycle.apply(quota, PLUS_ONE, null, 1, 0).amount());
        var full = cycle.advanceTo(act(quota, RESUME, 0), 86_400_000);
        assertEquals(FULL, full.status());
        assertEquals(64 - full.rounds(), full.remaining());
        var next = cycle.takeProduct(restore(full), 1, 86_400_000);
        assertEquals(full.remaining(), next.remaining());
        var again = cycle.advanceTo(next, 86_580_000);
        assertEquals(full.remaining() - 1, again.remaining());
    }

    @ParameterizedTest
    @CsvSource({
            "wheat_seedling,WHEAT,370984,", "dandelion_seedling,DANDELION,303572,",
            "beetroot_seedling,BEETROOT,377894,", "pumpkin_seedling,PUMPKIN,513370,",
            "melon_seedling,MELON_SLICE,432813,", "carrot_seedling,CARROT,303572,",
            "potato_seedling,POTATO,377894,", "night_moss,PAPER,503859,night_dew",
            "cat_tail,PAPER,556475,cat_tail_ear", "fire_wheat,PAPER,618307,fire_ear",
            "bone_daisy,PAPER,556475,bone_tuft", "gel_flower,PAPER,618307,gel_bead"
    })
    void acceptsOneRegisteredSeedAndKeepsOnlyItsProduct(String id, Material material, long duration,
                                                        @Nullable String custom) {
        var key = new NamespacedKey("teaneko", id);
        var type = breeding.species(key);
        var mother = type.tier() == 0 ? type.initial()
                : new CropStrain(key, 0, type.initial().baseSeconds(), 4, 4, 3, Map.of());
        var ready = seed(mother);
        assertEquals(duration, cycle.duration(ready));
        var running = act(ready, RESUME, 0);
        assertEquals((duration + 1) / 2, running.nextAt());
        assertEquals(0, cycle.apply(running, RESUME, null, 1, 1).amount());
        var harvest = restore(cycle.advanceTo(restore(running), duration));
        var output = harvest.product().item(1);
        assertEquals(material, output.getType());
        assertEquals(running.round().harvest(), harvest.productCount());
        assertEquals(PlanterProduct.SEEDS.get(key), PlanterProduct.identify(items, harvest.product()));
        assertTrue(harvest.product().similar(StackSample.of(PlanterProduct.SEEDS.get(key).create(items))));
        if (custom != null) {
            assertEquals(new NamespacedKey("teaneko", custom), items.keyOf(output).orElseThrow());
        } else {
            assertTrue(items.keyOf(output).isEmpty());
        }
        assertFalse(output.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        assertEquals(cycle.seed(ready), cycle.seed(harvest));
        var taken = restore(act(harvest, ABORT_SEED, duration + 1));
        assertNull(cycle.seed(taken));
        assertEquals(harvest.productCount(), taken.productCount());
        assertFalse(taken.removable());
        assertTrue(cycle.takeProduct(taken, taken.productCount(), duration + 2).removable());
    }

    /** 逐种核对真实品系、落盘恢复和库存。育种时间与三维不同不拆分同种木芯。 */
    @ParameterizedTest
    @CsvSource({
            "wood_grass,228,spruce_core",
            "bamboo_grass,252,jungle_core",
            "oak_sapling,266,oak_core",
            "birch_sapling,280,birch_core",
            "cherry_sapling,294,cherry_core",
            "willow_sapling,266,poplar_core"
    })
    void woodPacketsKeepTheirStrainAndDeliverOnlyTheNamedCore(String id, int seconds, String core) {
        var key = new NamespacedKey("teaneko", id);
        var strain = new CropStrain(key, 1, seconds, 8, 1, 7, Map.of("locked", 1, "reserve", 1));
        var ready = seed(strain);
        var packet = cycle.seed(ready);
        var active = restore(act(ready, RESUME, 0));
        var harvested = restore(cycle.advanceTo(active, active.round().duration()));
        assertEquals(strain, cycle.strain(harvested));
        assertEquals(packet, cycle.seed(harvested));
        var stored = harvested.product();
        assertEquals(new NamespacedKey("teaneko", core), items.keyOf(stored.item(1)).orElseThrow());
        assertFalse(stored.item(1).getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        assertEquals(PlanterProduct.SEEDS.get(key), PlanterProduct.identify(items, stored));
        assertTrue(stored.similar(sample(core)));
        assertEquals(0, cycle.apply(EMPTY, PUT_SEED, stored, 1, 0).amount());
        var taken = restore(act(harvested, ABORT_SEED, active.round().duration() + 1));
        assertFalse(taken.removable());
        var empty = cycle.takeProduct(taken, taken.productCount(), taken.at() + 1);
        assertTrue(restore(empty).removable());
    }

    @Test
    void standardPacketsResumeWithTheirOwnProductAndCannotBeCollectedAsStock() {
        for (var row : HybridFile.bundled().species().values()) {
            var product = row.binding().product();
            if (product == null) {
                continue;
            }
            var packet = StackSample.of(items.create(row.id(), 1));
            assertThrows(IllegalArgumentException.class, () -> PlanterProduct.identify(items, packet));
            var planted = cycle.apply(EMPTY, PUT_SEED, packet, 1, 0);
            assertEquals(1, planted.amount(), row.id().asString());
            var running = restore(act(planted.state(), RESUME, 0));
            var harvest = restore(cycle.advanceTo(running, running.round().duration()));
            assertEquals(packet, cycle.seed(harvest));
            var output = harvest.product().item(1);
            assertEquals(product.id(), items.keyOf(output).orElseGet(() -> output.getType().getKey()));
            assertFalse(output.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
            var route = PlanterProduct.identify(items, harvest.product());
            assertTrue(output.isSimilar(route.create(items)));
            assertEquals(0, cycle.apply(EMPTY, PUT_SEED, harvest.product(), 1, 0).amount());
        }
    }

    @Test
    void versionOneSeedNamedLikeTheHarvestKeepsItsIdentityAndExactBytesAfterRecovery() {
        // MC-1.3.0 双尾麦样本与田间旧种兼容测试共用同一份原始字节。
        var bytes = Base64.getDecoder().decode("AQAQdGVhbmVrbzpjYXRfdGFpbAYEBQALR2cgWXkgUnIgVHQAAAABAAZzcHJpbmcG");
        var seed = items.create(TWIN, 2);
        seed.editMeta(meta -> {
            meta.itemName(Component.text("猫尾穗"));
            meta.getPersistentDataContainer().set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, bytes);
        });
        var original = StackSample.of(seed);
        var planted = cycle.apply(EMPTY, PUT_SEED, original, 2, 0);
        assertEquals(1, planted.amount());
        var running = restore(act(planted.state(), RESUME, 0));
        var stopped = act(running, STOP, 1);
        var harvested = restore(cycle.advanceTo(stopped, running.round().duration()));
        assertEquals(IDLE, harvested.status());
        assertEquals(PlanterProduct.EAR, PlanterProduct.identify(items, harvested.product()));
        assertEquals(original, cycle.seed(harvested));
        assertArrayEquals(bytes, cycle.seed(harvested).item(1).getPersistentDataContainer()
                .get(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY));
    }

    @ParameterizedTest
    @CsvSource({"beetroot_seedling,sugar", "melon_seedling,juicy", "carrot_seedling,fork",
            "potato_seedling,eyes", "night_moss,dew", "fire_wheat,sunny", "bone_daisy,companion"})
    void fieldOnlyBonusesCannotAddProductsOrSeedsToPlanterRounds(String id, String trait) {
        var key = new NamespacedKey("teaneko", id);
        int seconds = breeding.species(key).initial().baseSeconds();
        var plain = seed(new CropStrain(key, 11, seconds, 100, 100, 100, Map.of()));
        var special = seed(new CropStrain(key, 11, seconds, 100, 100, 100, Map.of(trait, 3)));
        var baseline = act(plain, RESUME, 0);
        var running = act(special, RESUME, 0);
        assertEquals(baseline.round(), running.round());
        var harvest = restore(cycle.advanceTo(running, running.round().duration()));
        assertEquals(baseline.round().harvest(), harvest.productCount());
        assertEquals(PlanterProduct.SEEDS.get(key), PlanterProduct.identify(items, harvest.product()));
        assertEquals(special.mother(), harvest.mother());
    }

    @Test
    void plainInputsDamagedSeedsAndMismatchedProductsCannotBeInserted() {
        assertTrue(restore(State.empty()).removable());
        var invalid = items.create(TWIN, 1);
        invalid.editPersistentDataContainer(pdc ->
                pdc.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, new byte[]{3}));
        for (var material : List.of(Material.WHEAT_SEEDS, Material.DANDELION, Material.BEETROOT_SEEDS,
                Material.PUMPKIN_SEEDS, Material.MELON_SEEDS, Material.CARROT, Material.POTATO, Material.PAPER)) {
            assertEquals(0, cycle.apply(EMPTY, PUT_SEED, StackSample.of(ItemStack.of(material)), 1, 0).amount());
        }
        for (var input : List.of(sample("cat_tail_ear"), sample("night_dew"), sample("fire_ear"), sample("bone_tuft"),
                sample("gel_bead"), StackSample.of(invalid))) {
            assertEquals(0, cycle.apply(EMPTY, PUT_SEED, input, 1, 0).amount());
        }
        var ready = seed(breeding.species(TWIN).initial());
        assertEquals(0, cycle.apply(ready, PUT_SEED, sample("cat_tail"), 1, 0).amount());
        var stopped = act(act(ready, RESUME, 0), STOP, 1);
        var taken = act(stopped, TAKE_SEED, 556_475);
        assertTrue(cycle.incompatible(taken.product(), sample("wheat_seedling")));
        assertThrows(IllegalArgumentException.class, () -> cycle.incompatible(taken.product(), StackSample.of(invalid)));
        assertEquals(0, cycle.apply(taken, PUT_SEED, sample("wheat_seedling"), 1, taken.at()).amount());
        assertEquals(1, cycle.apply(taken, PUT_SEED, sample("cat_tail"), 1, taken.at()).amount());
    }

    private static State idle(@Nullable Mother mother, @Nullable StackSample stock) {
        return new State(1, 0, 0, 0, IDLE, mother, null, false, Module.NONE, null, false, false, 1, 0,
                null, 0, stock, stock == null ? 0 : 1);
    }

    @Test
    void unseededPlanterMustVerifyTheInstalledModuleAndItsSupplyBeforeTheNextSeed() {
        var feeder = install(EMPTY, "fertilizer");
        var fertilizer = sample("nitrophosphate");
        var wrongSupply = new State(1, 0, 0, 0, IDLE, null, null, false, Module.FERTILIZER, feeder.plugin(),
                false, false, 1, 0, sample("herbicide"), 1, null, 0);
        var wrongModule = new State(1, 0, 0, 0, IDLE, null, null, false, Module.FERTILIZER, sample("planter_weeder"),
                false, false, 1, 0, fertilizer, 1, null, 0);
        assertThrows(InvalidStateException.class, () -> restore(wrongSupply));
        assertThrows(InvalidStateException.class, () -> restore(wrongModule));
        var stocked = cycle.apply(feeder, PUT_SUPPLY, fertilizer, 1, 0).state();
        var planted = cycle.apply(restore(stocked), PUT_SEED_AUTO, sample("cat_tail"), 1, 2).state();
        assertTrue(planted.round().fertilized());
        assertNull(planted.supply());
    }

    @Test
    void recoveryRejectsWrongOriginalStrainLockedProductAndOrphanStockWithoutRewriting() {
        var valid = seed(breeding.species(TWIN).initial()).mother();
        var key = valid.species();
        var data = valid.data();
        var original = valid.original();
        var product = valid.product();
        var altered = ICropSeedItem.encode(new CropStrain(TWIN, 0, 180, 5, 4, 3, Map.of()));
        var renamed = product.item(1);
        renamed.editMeta(meta -> meta.displayName(Component.text("旧版收获物")));
        var old = StackSample.of(renamed);
        var preserved = new Mother(original, key, data, false, old);
        assertEquals(old, restore(idle(preserved, old)).mother().product());
        var damaged = original.item(1);
        damaged.editMeta(meta -> meta.getPersistentDataContainer().set(
                ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, new byte[]{3}));
        var corrupt = StackSample.of(damaged);
        assertEquals(0, cycle.apply(EMPTY, PUT_SEED, corrupt, 1, 0).amount());
        assertEquals(0, cycle.apply(idle(null, old), PUT_SEED, original, 1, 0).amount());
        for (var invalid : List.of(
                idle(new Mother(sample("wheat_seedling"), key, data, false, product), null),
                idle(new Mother(sample("cat_tail_ear"), key, data, false, product), null),
                idle(new Mother(corrupt, key, data, false, product), null),
                idle(new Mother(original, key, "!", false, product), null),
                idle(new Mother(original, key, altered, false, product), null),
                idle(new Mother(original, key, altered, true, product), null),
                idle(new Mother(original, key, data, false, sample("fire_ear")), null),
                idle(new Mother(original, "teaneko:unknown", data, false, product), null),
                idle(valid, old), idle(valid, sample("gel_bead")), idle(null, original),
                idle(null, StackSample.of(ItemStack.of(Material.SUGAR))),
                idle(null, new StackSample(1, product.encoded(), 16)))) {
            var before = JSON.writeValueAsString(invalid);
            assertThrows(InvalidStateException.class, () -> cycle.validateLoad(invalid));
            assertEquals(before, JSON.writeValueAsString(invalid));
        }
        items.close();
        assertThrows(IllegalStateException.class, () -> cycle.validateLoad(idle(valid, null)));
    }

    @Test
    void unreadableCompressedSampleRejectsOnlyTheAffectedMotherOrHarvest() {
        var valid = seed(breeding.species(TWIN).initial()).mother();
        var bytes = new byte[]{0, 0, 0, 0, 1};
        var broken = new StackSample(1, Base64.getEncoder().encodeToString(bytes), 64);
        // 与 Folia 26.3 构建 31 的物品解码桥一致，压缩头读取失败时只包装一次。
        factory.when(() -> ItemStack.deserializeBytes(bytes)).thenAnswer(call -> {
            try (var stream = new GZIPInputStream(new ByteArrayInputStream(call.getArgument(0)))) {
                stream.readAllBytes();
            } catch (IOException failure) {
                throw new RuntimeException(failure);
            }
            return fail("损坏样品不应通过解压校验。");
        });
        var badSeed = new Mother(broken, valid.species(), valid.data(), false, valid.product());
        var badOutput = new Mother(valid.original(), valid.species(), valid.data(), false, broken);
        for (var invalid : List.of(idle(badSeed, null), idle(badOutput, null),
                idle(valid, broken), idle(null, broken))) {
            var failure = assertThrows(InvalidStateException.class, () -> restore(invalid));
            assertInstanceOf(IOException.class, failure.getCause().getCause().getCause());
        }
        var refused = cycle.apply(EMPTY, PUT_SEED, broken, 1, 0);
        assertEquals(0, refused.amount());
        assertEquals(EMPTY, refused.state());
        var healthy = idle(valid, valid.product());
        assertEquals(healthy, restore(healthy));
    }

    @Test
    void invalidItemContentFromTheServerCodecIsIsolatedLikeAnExpiredSample() {
        var valid = seed(breeding.species(TWIN).initial()).mother();
        var bytes = Base64.getDecoder().decode(valid.product().encoded());
        // 物品编解码器解析失败时，DataResult.getOrThrow() 使用 IllegalStateException。
        var malformed = new IllegalStateException("无法解析物品组件。");
        factory.when(() -> ItemStack.deserializeBytes(bytes)).thenThrow(malformed);
        var failure = assertThrows(InvalidStateException.class, () -> restore(idle(valid, null)));
        assertSame(malformed, failure.getCause().getCause());
    }

    @Test
    void unknownDecoderFailuresStillAbortRecovery() {
        var valid = seed(breeding.species(TWIN).initial());
        var bytes = Base64.getDecoder().decode(valid.mother().original().encoded());
        var unknown = new RuntimeException("物品服务出现其他故障。");
        var wrapped = new UncheckedIOException(new IOException("其他读写异常。"));
        var fatal = new LinkageError("物品解码器无法链接。");
        factory.when(() -> ItemStack.deserializeBytes(bytes)).thenThrow(unknown, wrapped, fatal);
        assertSame(unknown, assertThrows(RuntimeException.class, () -> cycle.validateLoad(valid)));
        assertSame(wrapped, assertThrows(UncheckedIOException.class, () -> cycle.validateLoad(valid)));
        assertSame(fatal, assertThrows(LinkageError.class, () -> cycle.validateLoad(valid)));
    }

    @Test
    void damagedRoundMustDecodeForTheSameSpeciesBeforeItCanDegradeTheSeed() {
        var ready = seed(new CropStrain(TWIN, 21, 171, 200, 200, 200, Map.of("clean", 1)));
        var running = act(ready, RESUME, 0);
        var locked = running.round().damage();
        assertNotNull(locked);
        var json = JSON.writeValueAsString(running);
        var other = ICropSeedItem.encode(breeding.species(new NamespacedKey("teaneko", "night_moss")).initial());
        for (var damage : List.of("!", other)) {
            var invalid = JSON.readValue(json.replace(locked, damage), State.class);
            assertThrows(InvalidStateException.class, () -> cycle.validateLoad(invalid));
        }
        assertEquals(running, restore(running));
    }

    @Test
    void offlineProgressMatchesEachDeadlineAndFullStorageResumesOnlyWhenGoodsLeave() {
        var ready = seed(breeding.species(TWIN).initial());
        assertEquals(0.0103846154, cycle.extraYield(ready), 1e-9);
        var start = act(ready, RESUME, 0);
        var hour = cycle.advanceTo(restore(start), 3_600_000);
        assertEquals(7, hour.rounds());
        assertEquals(6 * 556_475L, hour.round().start());
        var step = start;
        while (step.nextAt() <= 3_600_000) {
            step = cycle.advanceTo(step, step.nextAt());
        }
        assertEquals(step, hour);
        var full = cycle.advanceTo(restore(hour), 86_400_000);
        assertEquals(FULL, full.status());
        assertEquals(64, full.productCount());
        assertEquals(Long.MAX_VALUE, full.nextAt());
        assertEquals(full, cycle.advanceTo(full, 172_800_000));
        assertThrows(IllegalArgumentException.class, () -> cycle.takeProduct(full, 65, 172_800_000));
        var resumed = cycle.takeProduct(restore(full), 1, 172_800_000);
        assertEquals(63, resumed.productCount());
        assertEquals(172_800_000, resumed.round().start());
        assertEquals(0, resumed.percent(0));
        assertEquals(64, cycle.advanceTo(resumed, 172_800_000 + 556_475).productCount());
    }

    @Test
    void fertilizerPaysOnlyAtStartAndAbortDoesNotRefundIt() {
        var ready = seed(breeding.species(TWIN).initial());
        var fertilizer = sample("nitrophosphate");
        assertEquals(0, cycle.apply(ready, PUT_SUPPLY, fertilizer, 2, 0).amount());
        var installed = install(ready, "fertilizer");
        assertEquals(0, cycle.apply(installed, PUT_SUPPLY, sample("herbicide"), 2, 0).amount());
        assertEquals(556_475, cycle.duration(installed));
        var required = act(installed, TOGGLE_FERTILIZER, 0);
        var waitingForFirstDose = act(required, RESUME, 0);
        assertEquals(WAIT_FERTILIZER, waitingForFirstDose.status());
        assertEquals(445_180, cycle.duration(required));
        assertEquals(cycle.duration(required), cycle.duration(waitingForFirstDose));
        var supplied = cycle.apply(waitingForFirstDose, PUT_SUPPLY, fertilizer, 1, 60_000).state();
        assertEquals(cycle.duration(waitingForFirstDose), supplied.round().duration());
        assertEquals(60_000, supplied.round().start());
        assertEquals(445_180, cycle.duration(supplied));
        var stocked = cycle.apply(installed, PUT_SUPPLY, fertilizer, 1, 0).state();
        assertEquals(0, cycle.apply(stocked, TAKE_PLUGIN, null, 1, 0).amount());
        var fast = act(stocked, RESUME, 0);
        assertTrue(fast.round().fertilized());
        assertEquals(445_180, fast.round().duration());
        assertEquals(556_475, cycle.duration(fast));
        assertNull(fast.supply());
        var slow = cycle.advanceTo(fast, 445_180);
        assertEquals(556_475, slow.round().duration());
        var refill = cycle.apply(slow, PUT_SUPPLY, fertilizer, 90, 445_181);
        assertEquals(64, refill.amount());
        assertEquals(slow.round(), refill.state().round());
        assertEquals(445_180, cycle.duration(refill.state()));
        var next = cycle.advanceTo(refill.state(), 445_180 + 556_475);
        assertEquals(63, next.supplyCount());
        assertEquals(445_180, next.round().duration());

        var waiting = cycle.advanceTo(act(act(stocked, TOGGLE_FERTILIZER, 0), RESUME, 0), 3_600_000);
        assertEquals(WAIT_FERTILIZER, waiting.status());
        var resumed = cycle.apply(restore(waiting), PUT_SUPPLY, fertilizer, 1, 3_600_000).state();
        assertEquals(3_600_000, resumed.round().start());
        assertEquals(0, resumed.supplyCount());
        assertEquals(resumed, cycle.apply(resumed, ABORT_SEED, null, 0, 3_600_001).state());
        var aborted = act(resumed, ABORT_SEED, 3_600_001);
        assertNull(aborted.supply());
        assertEquals(waiting.productCount(), aborted.productCount());
        var bare = act(aborted, TAKE_PLUGIN, 3_600_002);
        assertFalse(bare.waitFertilizer());
        assertEquals(0, cycle.apply(bare, PUT_SUPPLY, fertilizer, 1, 3_600_003).amount());
    }

    @Test
    void gleanerAndCounterUseDifferentDrawsAndCountRoundsRatherThanItems() {
        var ready = seed(new CropStrain(TWIN, 21, 180, 100, 100, 200, Map.of()));
        assertEquals(180_000, cycle.duration(ready));
        assertEquals(0.375, cycle.extraYield(ready));
        assertEquals(0, cycle.strain(ready).weedChance());
        var gleaner = install(ready, "gleaner");
        assertEquals(0.4375, cycle.extraYield(gleaner));
        assertEquals(0.4375, act(gleaner, RESUME, 0).round().extraYield());
        var one = act(install(ready, "counter"), TOGGLE_BATCH, 0);
        var two = act(one, PLUS_ONE, 0);
        var start = act(two, RESUME, 0);
        assertEquals(2, start.remaining());
        var stopped = cycle.advanceTo(act(start, STOP, 1), 180_000);
        assertEquals(IDLE, stopped.status());
        assertEquals(1, stopped.remaining());
        assertEquals(2, stopped.productCount());
        var completed = cycle.advanceTo(act(restore(stopped), RESUME, 180_000), 360_000);
        assertEquals(completed, cycle.advanceTo(start, 360_000));
        assertEquals(3, completed.productCount());
        assertEquals(COMPLETED, completed.status());
        assertEquals(0, completed.remaining());
        var picked = cycle.takeProduct(completed, 3, 400_000);
        assertEquals(COMPLETED, picked.status());
        assertNull(picked.round());
        assertEquals(0, cycle.apply(picked, RESUME, null, 1, 500_000).amount());
        var returned = act(stopped, TAKE_SEED, 180_000);
        assertEquals(0, returned.remaining());
        var replanted = cycle.apply(returned, PUT_SEED_AUTO, cycle.seed(stopped), 1, 180_001).state();
        assertEquals(2, replanted.remaining());
        assertEquals(stopped.productCount(), replanted.productCount());
        var reset = act(stopped, PLUS_EIGHT, 180_000);
        assertEquals(0, reset.remaining());
        assertEquals(10, reset.target());
        assertEquals(1, act(one, TAKE_PLUGIN, 0).target());
    }

    @Test
    void rescueWaitFreezesAtHalfAndTheSameDoseCannotBeSpentTwice() {
        var ready = seed(new CropStrain(TWIN, 21, 189, 200, 200, 200, Map.of("clean", 1)));
        var herbicide = sample("herbicide");
        var withOne = cycle.apply(install(ready, "weeder"), PUT_SUPPLY, herbicide, 1, 0).state();
        var running = act(withOne, RESUME, 0);
        long half = running.nextAt();
        assertEquals(0, cycle.advanceTo(running, half - 1).weedLevel());
        var frozen = cycle.advanceTo(running, 3_600_000);
        assertEquals(WAIT_HERBICIDE, frozen.status());
        assertThrows(IllegalArgumentException.class, () -> cycle.compare(frozen, sample("cat_tail")));
        assertEquals(2, frozen.weedLevel());
        assertEquals(50, frozen.percent(3_600_000));
        assertEquals(1, frozen.supplyCount());
        assertEquals(frozen, cycle.advanceTo(restore(frozen), 4_000_000));
        for (var action : List.of(ABORT_SEED, TAKE_SEED, TAKE_PLUGIN, RESUME)) {
            assertEquals(0, cycle.apply(frozen, action, null, 1, 4_000_000).amount());
        }
        var resumed = cycle.apply(frozen, PUT_SUPPLY, herbicide, 1, 4_000_000).state();
        assertEquals(RUNNING, resumed.status());
        assertEquals(0, resumed.supplyCount());
        assertEquals(4_000_000 + running.round().duration() - half, resumed.nextAt());
        var completed = cycle.advanceTo(restore(resumed), resumed.nextAt());
        assertEquals(cycle.seed(ready), cycle.seed(completed));
        assertTrue(completed.productCount() >= 1);
        var enough = cycle.apply(withOne, PUT_SUPPLY, herbicide, 3, 0).state();
        var treated = cycle.advanceTo(act(enough, RESUME, 0), half);
        assertEquals(2, treated.supplyCount());
        assertEquals(running.round().duration(), treated.nextAt());
        assertEquals(2, cycle.advanceTo(restore(treated), treated.nextAt()).supplyCount());
    }

    @Test
    void untreatedAndAbandonedWeedsDegradeTheOneOriginalSeedWithoutErasingItsName() {
        var ready = seed(new CropStrain(TWIN, 21, 171, 200, 200, 200, Map.of("clean", 1)));
        var running = act(ready, RESUME, 0);
        var failed = cycle.apply(running, ABORT_SEED, null, 0, running.nextAt());
        assertEquals(0, failed.amount());
        var damaged = restore(failed.state());
        assertEquals(DEGRADED, damaged.status());
        assertNull(damaged.product());
        var strain = cycle.strain(damaged);
        assertEquals(7, strain.potential());
        assertEquals(171, strain.baseSeconds());
        assertEquals(60, strain.growth());
        var compared = cycle.compare(damaged, ready.mother().original());
        assertEquals(cycle.duration(damaged), compared.current().duration());
        assertNotEquals(compared.current().duration(), compared.candidate().duration());
        var original = cycle.seed(ready).item(1);
        var result = cycle.seed(damaged).item(1);
        assertEquals(TWIN, items.keyOf(result).orElseThrow());
        assertEquals(original.getItemMeta().displayName(), result.getItemMeta().displayName());
        assertEquals(strain, ICropSeedItem.read(result, TWIN, breeding));
        assertFalse(original.isSimilar(result));
        assertTrue(act(damaged, TAKE_SEED, 3_600_000).removable());
        var waiting = cycle.advanceTo(act(install(ready, "weeder"), RESUME, 0), 3_600_000);
        var abandoned = act(restore(waiting), ABANDON, 3_600_000);
        assertTrue(cycle.seed(damaged).similar(cycle.seed(abandoned)));
        var batch = act(install(ready, "counter"), TOGGLE_BATCH, 0);
        var halted = cycle.advanceTo(act(batch, RESUME, 0), 3_600_000);
        assertEquals(1, halted.remaining());
        assertEquals(DEGRADED, halted.status());
        assertEquals(0, cycle.apply(halted, RESUME, null, 1, 3_600_000).amount());
    }
}
