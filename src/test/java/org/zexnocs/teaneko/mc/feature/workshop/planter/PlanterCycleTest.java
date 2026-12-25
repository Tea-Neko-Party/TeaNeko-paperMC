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
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.core.recipe.FoliaRecipeService;
import org.zexnocs.teaneko.mc.core.recipe.api.FoliaStationRecipe;
import org.zexnocs.teaneko.mc.core.recipe.api.IFoliaRecipeItem;
import org.zexnocs.teaneko.mc.feature.breeding.ICropSeedItem;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status.*;

/**
 * 用真实育种物品、身份服务和可恢复的物品副本核对基础盆的生命周期、结算与库存。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class PlanterCycleTest extends PlanterTestFixture {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private State restore(State state) {
        var decoded = JSON.readValue(JSON.writeValueAsBytes(state), State.class);
        assertEquals(state, decoded);
        return decoded;
    }

    @Test
    void sixWorkbenchRecipesPublishBothDirectionsAndProtectRegisteredIngredients() {
        var recipes = new FoliaRecipeService(() -> List.of(content::recipes), items);
        try {
            recipes.initialize(mock(JavaPlugin.class));
            assertEquals(6, content.items().size());
            assertEquals(6, recipes.entries().size());
            var categories = Map.of(PlanterContent.PLANTER, "machines", PlanterContent.HERBICIDE, "supplies",
                    PlanterContent.FERTILIZER, "modules", PlanterContent.GLEANER, "modules",
                    PlanterContent.WEEDER, "modules", PlanterContent.COUNTER, "modules");
            for (var item : content.items()) {
                var product = new IFoliaRecipeItem.Registered(item.key());
                var entries = recipes.producing(product);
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
            var chips = recipes.using(new IFoliaRecipeItem.Registered(REED));
            assertEquals(Set.of(PlanterContent.FERTILIZER, PlanterContent.GLEANER, PlanterContent.WEEDER,
                    PlanterContent.COUNTER), Set.copyOf(chips.stream().map(entry -> entry.recipe().id()).toList()));
            var weeder = recipes.using(new IFoliaRecipeItem.Registered(PlanterContent.HERBICIDE)).getFirst();
            assertEquals(PlanterContent.WEEDER, weeder.recipe().id());
            var shears = ItemStack.of(Material.SHEARS);
            assertTrue(weeder.matches(1, shears));
            shears.editMeta(meta -> meta.displayName(Component.text("私人物品")));
            assertFalse(weeder.matches(1, shears));
            assertFalse(recipes.entries().get(PlanterContent.COUNTER).matches(3, items.create(TWIN, 1)));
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
        when(inventory.getItem(0)).thenReturn(seed, ear);
        guide.onSlotChange(event);
        verify(player, never()).sendMessage(any(Component.class));
        guide.onSlotChange(event);
        new PlanterGuide(items, content).onSlotChange(event);
        verify(player).sendMessage(any(Component.class));
        verify(player).discoverRecipe(PlanterContent.PLANTER);
    }

    @Test
    void seedyStillCostsTimeAndPlumpContributesToTheReducedRate() {
        var ready = seed(new CropStrain(TWIN, 21, 180, 100, 100, 200, Map.of("seedy", 1, "plump", 3)));
        assertEquals(198_000, cycle.duration(ready));
        assertEquals(0.42, cycle.extraYield(ready), 1e-9);
    }

    @ParameterizedTest
    @CsvSource({"62,0,64", "63,0,64", "63,1,64"})
    void onlyRealSpaceAtMaturityCanHoldTheSecondItem(int count, int take, int expected) {
        var ready = seed(new CropStrain(TWIN, 11, 180, 100, 100, 100, Map.of()));
        var stock = new State(1, 0, 0, 0, IDLE, ready.mother(), null, false, Module.NONE,
                null, false, false, 1, 0, null, 0, ready.mother().product(), count);
        var running = act(stock, START, 0);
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
        var full = cycle.advanceTo(act(quota, START, 0), 86_400_000);
        assertEquals(FULL, full.status());
        assertEquals(64 - full.rounds(), full.remaining());
        var next = cycle.takeProduct(restore(full), 1, 86_400_000);
        assertEquals(full.remaining(), next.remaining());
        var again = cycle.advanceTo(next, 86_580_000);
        assertEquals(full.remaining() - 1, again.remaining());
    }

    @ParameterizedTest
    @CsvSource({"wheat_seedling,WHEAT,370984", "dandelion_seedling,DANDELION,303572", "cat_tail,PAPER,556475"})
    void acceptsOneRegisteredSeedAndKeepsOnlyItsProduct(String id, Material material, long duration) {
        var mother = breeding.species(new NamespacedKey("teaneko", id)).initial();
        var ready = seed(mother);
        assertEquals(duration, cycle.duration(ready));
        var running = act(ready, START, 0);
        assertEquals((duration + 1) / 2, running.nextAt());
        assertEquals(0, cycle.apply(running, START, null, 1, 1).amount());
        var harvest = cycle.advanceTo(restore(running), duration);
        var output = harvest.product().item(1);
        assertEquals(material, output.getType());
        if (material == Material.PAPER) {
            assertEquals(PlanterContent.EAR, items.keyOf(output).orElseThrow());
        } else {
            assertTrue(items.keyOf(output).isEmpty());
        }
        assertFalse(output.getPersistentDataContainer().has(ICropSeedItem.STRAIN));
        assertEquals(cycle.seed(ready), cycle.seed(harvest));
        var taken = act(harvest, ABORT_SEED, duration + 1);
        assertNull(cycle.seed(taken));
        assertEquals(harvest.productCount(), taken.productCount());
        assertFalse(taken.removable());
        assertTrue(cycle.takeProduct(taken, taken.productCount(), duration + 2).removable());
    }

    @Test
    void plainInputsDamagedSeedsAndMismatchedProductsCannotBeInserted() {
        assertTrue(restore(State.empty()).removable());
        var invalid = items.create(TWIN, 1);
        invalid.editPersistentDataContainer(pdc ->
                pdc.set(ICropSeedItem.STRAIN, PersistentDataType.BYTE_ARRAY, new byte[]{3}));
        for (var input : List.of(StackSample.of(ItemStack.of(Material.WHEAT_SEEDS)),
                StackSample.of(ItemStack.of(Material.DANDELION)), sample("cat_tail_ear"), StackSample.of(invalid))) {
            assertEquals(0, cycle.apply(EMPTY, PUT_SEED, input, 1, 0).amount());
        }
        var ready = seed(breeding.species(TWIN).initial());
        assertEquals(0, cycle.apply(ready, PUT_SEED, sample("cat_tail"), 1, 0).amount());
        var stopped = act(act(ready, START, 0), STOP, 1);
        var taken = act(stopped, TAKE_SEED, 556_475);
        assertEquals(0, cycle.apply(taken, PUT_SEED, sample("wheat_seedling"), 1, taken.at()).amount());
        assertEquals(1, cycle.apply(taken, PUT_SEED, sample("cat_tail"), 1, taken.at()).amount());
    }

    @Test
    void offlineProgressMatchesEachDeadlineAndFullStorageResumesOnlyWhenGoodsLeave() {
        var ready = seed(breeding.species(TWIN).initial());
        assertEquals(0.0103846154, cycle.extraYield(ready), 1e-9);
        var start = act(ready, START, 0);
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
        var stocked = cycle.apply(installed, PUT_SUPPLY, fertilizer, 1, 0).state();
        assertEquals(0, cycle.apply(stocked, TAKE_PLUGIN, null, 1, 0).amount());
        var fast = act(stocked, START, 0);
        assertTrue(fast.round().fertilized());
        assertEquals(445_180, fast.round().duration());
        assertNull(fast.supply());
        var slow = cycle.advanceTo(fast, 445_180);
        assertEquals(556_475, slow.round().duration());
        var refill = cycle.apply(slow, PUT_SUPPLY, fertilizer, 90, 445_181);
        assertEquals(64, refill.amount());
        assertEquals(slow.round(), refill.state().round());
        var next = cycle.advanceTo(refill.state(), 445_180 + 556_475);
        assertEquals(63, next.supplyCount());
        assertEquals(445_180, next.round().duration());

        var waiting = cycle.advanceTo(act(act(stocked, TOGGLE_FERTILIZER, 0), START, 0), 3_600_000);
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
        assertEquals(0.4375, act(gleaner, START, 0).round().extraYield());
        var one = act(install(ready, "counter"), TOGGLE_BATCH, 0);
        var two = act(one, PLUS_ONE, 0);
        var start = act(two, START, 0);
        assertEquals(2, start.remaining());
        var stopped = cycle.advanceTo(act(start, STOP, 1), 180_000);
        assertEquals(IDLE, stopped.status());
        assertEquals(1, stopped.remaining());
        assertEquals(2, stopped.productCount());
        var completed = cycle.advanceTo(act(restore(stopped), START, 180_000), 360_000);
        assertEquals(completed, cycle.advanceTo(start, 360_000));
        assertEquals(3, completed.productCount());
        assertEquals(COMPLETED, completed.status());
        assertEquals(0, completed.remaining());
        var picked = cycle.takeProduct(completed, 3, 400_000);
        assertEquals(COMPLETED, picked.status());
        assertNull(picked.round());
        assertEquals(2, act(picked, START, 500_000).remaining());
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
        var running = act(withOne, START, 0);
        long half = running.nextAt();
        assertEquals(0, cycle.advanceTo(running, half - 1).weedLevel());
        var frozen = cycle.advanceTo(running, 3_600_000);
        assertEquals(WAIT_HERBICIDE, frozen.status());
        assertEquals(2, frozen.weedLevel());
        assertEquals(50, frozen.percent(3_600_000));
        assertEquals(1, frozen.supplyCount());
        assertEquals(frozen, cycle.advanceTo(restore(frozen), 4_000_000));
        for (var action : List.of(ABORT_SEED, TAKE_SEED, TAKE_PLUGIN, START)) {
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
        var treated = cycle.advanceTo(act(enough, START, 0), half);
        assertEquals(2, treated.supplyCount());
        assertEquals(running.round().duration(), treated.nextAt());
        assertEquals(2, cycle.advanceTo(restore(treated), treated.nextAt()).supplyCount());
    }

    @Test
    void untreatedAndAbandonedWeedsDegradeTheOneOriginalSeedWithoutErasingItsName() {
        var ready = seed(new CropStrain(TWIN, 21, 171, 200, 200, 200, Map.of("clean", 1)));
        var running = act(ready, START, 0);
        var failed = cycle.apply(running, ABORT_SEED, null, 0, running.nextAt());
        assertEquals(0, failed.amount());
        var damaged = restore(failed.state());
        assertEquals(DEGRADED, damaged.status());
        assertNull(damaged.product());
        var strain = cycle.strain(damaged);
        assertEquals(7, strain.potential());
        assertEquals(171, strain.baseSeconds());
        assertEquals(60, strain.growth());
        var original = cycle.seed(ready).item(1);
        var result = cycle.seed(damaged).item(1);
        assertEquals(TWIN, items.keyOf(result).orElseThrow());
        assertEquals(original.getItemMeta().displayName(), result.getItemMeta().displayName());
        assertEquals(strain, ICropSeedItem.read(result, TWIN, breeding));
        assertFalse(original.isSimilar(result));
        assertTrue(act(damaged, TAKE_SEED, 3_600_000).removable());
        var waiting = cycle.advanceTo(act(install(ready, "weeder"), START, 0), 3_600_000);
        var abandoned = act(restore(waiting), ABANDON, 3_600_000);
        assertTrue(cycle.seed(damaged).similar(cycle.seed(abandoned)));
        var batch = act(install(ready, "counter"), TOGGLE_BATCH, 0);
        var halted = cycle.advanceTo(act(batch, START, 0), 3_600_000);
        assertEquals(1, halted.remaining());
        assertEquals(DEGRADED, halted.status());
        assertEquals(1, act(halted, START, 3_600_000).remaining());
    }
}
