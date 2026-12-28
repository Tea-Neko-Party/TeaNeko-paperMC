package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status.*;

/**
 * 使用实际生产规则生成回执两端的快照，验证离线核对不会把即时用料列成另一笔交付。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.8.0
 * @version MC-1.11.0
 */
class PlanterRecordsTest extends PlanterTestFixture {
    private static final String PLAYER = "player:" + UUID.randomUUID();
    private static final String CONTAINER = "container:" + UUID.randomUUID();
    private final PlanterRecords records = new PlanterRecords();

    private static Transfer.Plan deposit(StackSample sample, int amount) {
        return new Transfer.Plan(PLAYER, List.of(new Transfer.Slot(0, sample, amount, null, 0)), amount);
    }

    private static Transfer.Plan take(String endpoint, StackSample sample, int amount) {
        return new Transfer.Plan(endpoint, List.of(new Transfer.Slot(0, null, 0, sample, amount)), amount);
    }

    private static WorkshopRequest request(State before, Action action, StackSample sample, int count) {
        return PlanterRecords.request(UUID.randomUUID(), action, 1, before.rounds(), "LEFT", count == 0 ? -1 : 0,
                count, sample);
    }

    @Test
    void seedAndModuleCanOnlyMoveOneAtATimeToOrFromThePlayer() {
        var ready = seed(breeding.species(TWIN).initial());
        var seed = ready.mother().original();
        var put = request(EMPTY, PUT_SEED, seed, 2);
        var single = new Transfer.Plan(PLAYER, List.of(new Transfer.Slot(0, seed, 2, seed, 1)), 1);
        assertTrue(records.matchesTransfer("growth", EMPTY, ready, single, put));
        assertFalse(records.matchesTransfer("growth", EMPTY, ready, deposit(seed, 1), put));
        var other = new Transfer.Plan(PLAYER, List.of(new Transfer.Slot(1, seed, 2, seed, 1)), 1);
        assertFalse(records.matchesTransfer("growth", EMPTY, ready, other, put));
        assertFalse(records.matchesTransfer("growth", EMPTY, ready, deposit(seed, 2), put));
        assertFalse(records.matchesTransfer("growth", EMPTY, ready, deposit(sample("herbicide"), 1),
                request(EMPTY, PUT_SEED, seed, 1)));
        assertFalse(records.matchesTransfer("growth", EMPTY, ready, single,
                request(EMPTY, PUT_SEED, sample("herbicide"), 2)));
        var installed = install(ready, "weeder");
        var plugin = request(ready, PUT_PLUGIN, installed.plugin(), 1);
        assertTrue(records.matchesTransfer("growth", ready, installed, deposit(installed.plugin(), 1), plugin));
        assertFalse(records.matchesTransfer("growth", EMPTY, installed, deposit(installed.plugin(), 1), plugin));
        var removed = act(installed, TAKE_PLUGIN, 1);
        assertTrue(records.matchesTransfer("growth", installed, removed, take(PLAYER, installed.plugin(), 1),
                request(installed, TAKE_PLUGIN, installed.plugin(), 0)));
        var running = act(removed, RESUME, 2);
        var aborted = act(running, ABORT_SEED, 3);
        var abort = request(running, ABORT_SEED, seed, 0);
        assertTrue(records.matchesTransfer("growth", running, aborted, take(PLAYER, seed, 1), abort));
        assertFalse(records.matchesTransfer("growth", running, aborted, take(CONTAINER, seed, 1), abort));
    }

    @Test
    void automaticPlantingUsesItsOwnReceiptAndChargesOnlyAStartedRound() {
        var mother = sample("cat_tail");
        var counter = act(install(EMPTY, "counter"), TOGGLE_BATCH, 0);
        var three = act(act(counter, PLUS_ONE, 0), PLUS_ONE, 0);
        var old = cycle.apply(three, PUT_SEED, mother, 1, 10).state();
        var planted = cycle.apply(three, PUT_SEED_AUTO, mother, 1, 10).state();
        var mapper = JsonMapper.builder().build();
        var restored = mapper.readValue(mapper.writeValueAsBytes(planted), State.class);
        var plan = deposit(mother, 1);
        var legacy = request(three, PUT_SEED, mother, 1);
        var automatic = request(three, PUT_SEED_AUTO, mother, 1);
        assertEquals(old, cycle.advanceTo(old, 86_400_000));
        assertEquals(3, restored.remaining());
        assertEquals(10, restored.round().start());
        assertTrue(records.matchesTransfer("growth", three, restored, plan, automatic));
        assertTrue(records.matchesTransfer("growth", three, old, plan, legacy));
        assertFalse(records.matchesTransfer("growth", three, old, plan, automatic));
        assertFalse(records.matchesTransfer("growth", three, restored, plan, legacy));
        assertFalse(records.matchesTransfer("growth", three, act(restored, STOP, 11), plan, automatic));

        var feeder = act(install(EMPTY, "fertilizer"), TOGGLE_FERTILIZER, 0);
        var waiting = cycle.apply(feeder, PUT_SEED_AUTO, mother, 1, 10).state();
        assertEquals(WAIT_FERTILIZER, waiting.status());
        assertTrue(records.matchesTransfer("growth", feeder, waiting, plan, automatic));
        var stocked = cycle.apply(feeder, PUT_SUPPLY, sample("nitrophosphate"), 2, 1).state();
        var paid = cycle.apply(stocked, PUT_SEED_AUTO, mother, 1, 10).state();
        assertEquals(1, paid.supplyCount());
        assertTrue(records.matchesTransfer("growth", stocked, paid, plan, automatic));
        assertFalse(records.matchesTransfer("growth", stocked, waiting, plan, automatic));
        assertFalse(records.matchesTransfer("growth", stocked, act(paid, TAKE_SUPPLY, 10), plan, automatic));
        var full = cycle.advanceTo(cycle.apply(EMPTY, PUT_SEED_AUTO, mother, 1, 0).state(), 86_400_000);
        var unseeded = act(full, TAKE_SEED, full.at());
        var ready = cycle.apply(install(unseeded, "fertilizer"), PUT_SUPPLY, sample("nitrophosphate"),
                1, full.at()).state();
        var blocked = cycle.apply(ready, PUT_SEED_AUTO, mother, 1, full.at()).state();
        assertEquals(FULL, blocked.status());
        assertEquals(1, blocked.supplyCount());
        assertTrue(records.matchesTransfer("growth", ready, blocked, plan, request(ready, PUT_SEED_AUTO, mother, 1)));
    }

    @Test
    void waitingForFertilizerConsumesOneOnTheFirstNewRound() {
        var ready = install(seed(breeding.species(TWIN).initial()), "fertilizer");
        var waiting = act(act(ready, TOGGLE_FERTILIZER, 0), RESUME, 1);
        assertEquals(WAIT_FERTILIZER, waiting.status());
        var meal = sample("nitrophosphate");
        var started = cycle.apply(waiting, PUT_SUPPLY, meal, 1, 2).state();
        assertNull(started.supply());
        var one = request(waiting, PUT_SUPPLY, meal, 1);
        assertTrue(records.matchesTransfer("growth", waiting, started, deposit(meal, 1), one));
        assertFalse(records.matchesTransfer("growth", waiting, started, deposit(meal, 2), one));
        assertFalse(records.matchesTransfer("growth", waiting, started, deposit(sample("herbicide"), 1), one));
        var stocked = cycle.apply(waiting, PUT_SUPPLY, meal, 4, 2).state();
        assertEquals(3, stocked.supplyCount());
        var four = request(waiting, PUT_SUPPLY, meal, 4);
        assertTrue(records.matchesTransfer("growth", waiting, stocked, deposit(meal, 4), four));
        var right = PlanterRecords.request(four.opId(), PUT_SUPPLY, 1, waiting.rounds(), "RIGHT", 0, 4, meal);
        assertFalse(records.matchesTransfer("growth", waiting, stocked, deposit(meal, 4), right));
        var partial = new Transfer.Plan(PLAYER, List.of(new Transfer.Slot(0, meal, 4, meal, 3)), 1);
        assertTrue(records.matchesTransfer("growth", waiting, started, partial, right));
        assertFalse(records.matchesTransfer("growth", waiting, started, partial, four));
        var nearlyFull = cycle.apply(ready, PUT_SUPPLY, meal, meal.maxStackSize() - 1, 0).state();
        var filled = cycle.apply(nearlyFull, PUT_SUPPLY, meal, 4, 1).state();
        assertTrue(records.matchesTransfer("growth", nearlyFull, filled, partial,
                request(nearlyFull, PUT_SUPPLY, meal, 4)));
        assertFalse(records.matchesTransfer("growth", waiting, stocked, deposit(meal, 3), four));
        var withdrawn = cycle.apply(stocked, TAKE_SUPPLY, null, 3, 3).state();
        var withdraw = request(stocked, TAKE_SUPPLY, meal, 0);
        assertTrue(records.matchesTransfer("growth", stocked, withdrawn, take(PLAYER, meal, 3), withdraw));
        assertFalse(records.matchesTransfer("growth", stocked, withdrawn, take(CONTAINER, meal, 3), withdraw));
    }

    @Test
    void oneIncomingDoseMayReduceTheSupplyWhenTreatmentResumes() {
        var ready = seed(new CropStrain(TWIN, 21, 189, 200, 200, 200, Map.of("clean", 1)));
        var medicine = sample("herbicide");
        var stocked = cycle.apply(install(ready, "weeder"), PUT_SUPPLY, medicine, 1, 0).state();
        var frozen = cycle.advanceTo(act(stocked, RESUME, 0), 3_600_000);
        assertEquals(2, frozen.weedLevel());
        var resumed = cycle.apply(frozen, PUT_SUPPLY, medicine, 1, 4_000_000).state();
        assertNull(resumed.supply());
        var cure = request(frozen, PUT_SUPPLY, medicine, 1);
        assertTrue(records.matchesTransfer("growth", frozen, resumed, deposit(medicine, 1), cure));
        assertFalse(records.matchesTransfer("growth", frozen, resumed, take(PLAYER, medicine, 1), cure));
        assertFalse(records.matchesTransfer("growth", frozen, resumed, deposit(sample("nitrophosphate"), 1), cure));
        var degraded = act(frozen, ABANDON, 4_000_000);
        var removed = act(degraded, TAKE_SEED, 4_000_001);
        var seed = cycle.seed(degraded);
        var withdraw = request(degraded, TAKE_SEED, seed, 0);
        assertTrue(records.matchesTransfer("growth", degraded, removed, take(PLAYER, seed, 1), withdraw));
        assertFalse(records.matchesTransfer("growth", degraded, removed, take(PLAYER, cycle.seed(ready), 1), withdraw));
    }

    @Test
    void completedBatchCanHandOutOneProductWithoutRestarting() {
        var ready = install(seed(breeding.species(TWIN).initial()), "counter");
        var configured = act(act(ready, TOGGLE_BATCH, 0), PLUS_ONE, 0);
        var completed = cycle.advanceTo(act(configured, RESUME, 0), 86_400_000);
        assertEquals(COMPLETED, completed.status());
        var next = cycle.takeProduct(completed, 1, 86_400_001);
        var plan = take(PLAYER, completed.product(), 1);
        var right = PlanterRecords.request(UUID.randomUUID(), TAKE_PRODUCT, 1, completed.rounds(), "RIGHT",
                -1, 0, completed.product());
        assertTrue(records.matchesTransfer("growth", completed, next, plan, right));
        var altered = act(act(next, TAKE_SEED, 86_400_002), PLUS_ONE, 86_400_002);
        assertNotEquals(next.target(), altered.target());
        assertFalse(records.matchesTransfer("growth", completed, altered, plan, right));
        var stale = request(configured, TAKE_PRODUCT, completed.product(), 0);
        assertFalse(records.matchesTransfer("growth", completed, next, plan, stale));
    }

    @Test
    void emptyingAFullPlanterMaySpendFertilizerAndStartANewRound() {
        var ready = install(seed(breeding.species(TWIN).initial()), "fertilizer");
        var full = cycle.advanceTo(act(ready, RESUME, 0), 86_400_000);
        assertEquals(FULL, full.status());
        var meal = sample("nitrophosphate");
        var stocked = cycle.apply(full, PUT_SUPPLY, meal, 2, 86_400_001).state();
        var next = cycle.takeProduct(stocked, stocked.productCount(), 86_400_002);
        assertNull(next.product());
        assertEquals(1, next.supplyCount());
        var mapper = JsonMapper.builder().build();
        var restored = mapper.readValue(mapper.writeValueAsBytes(next), State.class);
        var plan = take(CONTAINER, stocked.product(), stocked.productCount());
        var source = UUID.randomUUID();
        var auto = WorkshopRequest.of(UUID.randomUUID(), "logistics.container", source.toString(),
                UUID.randomUUID().toString(), CONTAINER.substring("container:".length()), "BARREL",
                UUID.randomUUID().toString(), "1", "65", "4");
        assertTrue(records.matchesSource(source, source, 7, auto));
        assertFalse(records.matchesSource(source, UUID.randomUUID(), 7, auto));
        assertTrue(records.matchesTransfer("growth", stocked, restored, plan, auto));
        assertFalse(records.matchesTransfer("growth", stocked, restored,
                take("container:" + UUID.randomUUID(), stocked.product(), plan.amount()), auto));
        var manual = request(stocked, TAKE_PRODUCT, stocked.product(), 0);
        var player = take(PLAYER, stocked.product(), plan.amount());
        assertTrue(records.matchesSource(source, source, 1, manual));
        assertFalse(records.matchesSource(source, source, 2, manual));
        assertTrue(records.matchesTransfer("growth", stocked, restored, player, manual));
        assertFalse(records.matchesTransfer("growth", stocked, restored, plan, manual));
        assertFalse(records.matchesTransfer("growth", stocked, restored, player, auto));
        var wrongAction = request(stocked, TAKE_SUPPLY, stocked.product(), 0);
        assertFalse(records.matchesTransfer("growth", stocked, restored, player, wrongAction));
        var right = PlanterRecords.request(manual.opId(), TAKE_PRODUCT, 1, stocked.rounds(), "RIGHT", -1, 0,
                stocked.product());
        assertFalse(records.matchesTransfer("growth", stocked, restored, player, right));
        assertFalse(records.matchesTransfer("growth", full, restored, plan, auto));
        assertFalse(records.matchesTransfer("growth", stocked, restored, take(CONTAINER, stocked.product(), 1), auto));
        assertFalse(records.matchesTransfer("growth", stocked, restored, take(CONTAINER, meal, plan.amount()), auto));
    }
}
