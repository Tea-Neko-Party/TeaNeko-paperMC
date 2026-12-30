package org.zexnocs.teaneko.mc.feature.workshop.planter;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.zexnocs.teaneko.mc.feature.breeding.api.CropStrain;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Module;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.State;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle.Status.*;

/**
 * 从真实种袋和插件驱动双槽、三槽生产，校验开轮锁份、共用耗材及冷读续作。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.13.0
 * @version MC-1.13.0
 */
class PlanterUpgradesTest extends PlanterTestFixture {
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private State equipped(String... plugins) {
        var empty = State.empty(plugins.length == 2 ? PlanterContent.POWERED : PlanterContent.AUTO);
        // 固定本机的随机序列以复现草害和精收，保留正常登记生成的槽表。
        var state = new State(2, 0, 0, 0, IDLE, null, null, false, Module.NONE,
                null, false, false, 1, 0, null, 0, null, 0, empty.rack());
        for (int i = 0; i < plugins.length; i++) {
            var module = sample("planter_" + plugins[i]);
            var edit = cycle.apply(state, PUT_PLUGIN, module, 8, 0, i);
            assertEquals(1, edit.amount());
            state = edit.state();
        }
        return state;
    }

    private State restored(State state) {
        var loaded = JSON.readValue(JSON.writeValueAsBytes(state), State.class);
        cycle.validateLoad(loaded);
        return loaded;
    }

    private StackSample packet(int growth, int yield) {
        return seed(new CropStrain(TWIN, 21, 180, growth, yield, 200, Map.of())).mother().original();
    }

    @ParameterizedTest
    @CsvSource({"fertilizer,gleaner", "fertilizer,weeder", "fertilizer,counter",
            "gleaner,weeder", "gleaner,counter", "weeder,counter"})
    void pairsOfSingleSlotPluginsKeepBothEffectsAcrossAnOfflineRound(String first, String second) {
        var setup = equipped(first, second);
        var rack = setup.rack();
        int fertilizer = rack.index(Module.FERTILIZER);
        int weeder = rack.index(Module.WEEDER);
        if (fertilizer >= 0) {
            setup = cycle.apply(setup, PUT_SUPPLY, sample("nitrophosphate"), 2, 0, fertilizer).state();
        }
        if (weeder >= 0) {
            setup = cycle.apply(setup, PUT_SUPPLY, sample("herbicide"), 3, 0, weeder).state();
        }
        boolean quota = rack.has(Module.COUNTER);
        if (quota) {
            setup = act(setup, TOGGLE_BATCH, 0);
        }
        var round = cycle.apply(restored(setup), PUT_SEED_AUTO, packet(100, 100), 1, 0).state();
        assertEquals(fertilizer >= 0 ? 144_000 : 180_000, round.round().duration());
        assertEquals(rack.has(Module.GLEANER) ? 0.4375 : 0.375, round.round().extraYield());
        assertEquals(0, cycle.apply(round, TAKE_PLUGIN, null, 1, 0, 1).amount());
        var one = quota ? round : act(round, STOP, 1);
        var end = cycle.advanceTo(restored(one), one.round().duration());
        assertEquals(quota ? COMPLETED : IDLE, end.status());
        assertEquals(1, end.rounds());
        assertEquals(0, end.remaining());
        assertEquals(one.round().harvest(), end.productCount());
        assertEquals(fertilizer >= 0 ? 1 : 0, end.rack().available(Module.FERTILIZER));
        assertEquals(weeder >= 0 ? 3 : 0, end.rack().available(Module.WEEDER));
        assertEquals(one.rack(), end.rack());
    }

    @ParameterizedTest
    @CsvSource({"14,100,1", "100,15,2", "29,100,2", "100,30,3", "44,100,3", "100,45,4", "100,100,4"})
    void oneFertilizedRoundPaysOnceAndCountsOnceRegardlessOfShares(int growth, int yield, int shares) {
        var setup = act(equipped("joint", "counter", "fertilizer"), TOGGLE_BATCH, 0);
        var fed = cycle.apply(setup, PUT_SUPPLY, sample("nitrophosphate"), 2, 0, 2).state();
        var start = cycle.apply(fed, PUT_SEED_AUTO, packet(growth, yield), 1, 0).state();
        assertEquals(shares, cycle.shares(start));
        assertEquals(1, start.rack().available(Module.FERTILIZER));
        var half = cycle.advanceTo(start, start.nextAt());
        assertEquals(start.round().harvest(), half.round().harvest());
        var done = cycle.advanceTo(restored(half), Long.MAX_VALUE);
        assertEquals(COMPLETED, done.status());
        assertEquals(1, done.rounds());
        assertEquals(0, done.remaining());
        assertEquals(start.round().harvest(), done.productCount());
        assertEquals(start.rack(), done.rack());
    }

    @Test
    void freeingRoomCannotIncreaseTheSharesOfAnAlreadyStartedRound() {
        var stock = cycle.apply(equipped("joint", "gleaner"), PUT_SEED_AUTO, packet(100, 100), 1, 0).state();
        var full = cycle.advanceTo(stock, Long.MAX_VALUE);
        assertEquals(FULL, full.status());
        assertEquals(64, full.productCount());
        var restarted = cycle.takeProduct(full, 1, full.at());
        assertEquals(1, cycle.shares(restarted));
        var empty = cycle.takeProduct(restarted, 63, restarted.at());
        var saved = restored(empty);
        assertEquals(1, cycle.shares(saved));
        assertEquals(restarted.round(), saved.round());
        var next = cycle.advanceTo(saved, saved.at() + saved.round().duration());
        assertEquals(saved.round().harvest(), next.productCount());
        assertEquals(4, cycle.shares(next));
        assertEquals(saved.rounds() + 1, next.rounds());
    }

    @Test
    void reserveOnlyServesItsChosenSupplyAndNeverPaysAnIncompleteDose() {
        var setup = equipped("weeder", "reserve", "fertilizer");
        var drug = sample("herbicide");
        var food = sample("nitrophosphate");
        var ready = cycle.apply(setup, PUT_SUPPLY, drug, 1, 0, 1).state();
        assertEquals(0, cycle.apply(ready, PUT_SUPPLY, food, 1, 0, 1).amount());
        assertEquals(0, cycle.apply(ready, TAKE_PLUGIN, null, 1, 0, 0).amount());
        assertEquals(0, cycle.apply(ready, UNBIND, null, 1, 0).amount());
        var vulnerable = seed(new CropStrain(TWIN, 21, 189, 200, 200, 200, Map.of("clean", 1)));
        var start = cycle.apply(ready, PUT_SEED_AUTO, vulnerable.mother().original(), 1, 0).state();
        var frozen = restored(cycle.advanceTo(start, start.nextAt()));
        assertEquals(2, frozen.weedLevel());
        assertEquals(1, frozen.rack().slots().get(1).count());
        var treated = cycle.apply(frozen, PUT_SUPPLY, drug, 3, 400_000, 0).state();
        assertEquals(RUNNING, treated.status());
        assertEquals(1, treated.rack().slots().getFirst().count());
        assertEquals(1, treated.rack().slots().get(1).count());
        assertEquals(0, cycle.apply(treated, PUT_SUPPLY, food, 1, treated.at(), 1).amount());
        var withdrawn = cycle.apply(treated, TAKE_SUPPLY, null, 1, treated.at(), 1).state();
        var unbound = act(withdrawn, UNBIND, withdrawn.at());
        var rebound = cycle.apply(unbound, PUT_SUPPLY, food, 1, unbound.at(), 1).state();
        assertEquals(Module.FERTILIZER, restored(rebound).rack().reserveFor());
        assertEquals(treated.round(), rebound.round());
        assertEquals(1, rebound.rack().available(Module.WEEDER));
    }

    @Test
    void invalidOrDuplicateModulesCannotReplaceTheOriginalAndAbortDoesNotRefundThePaidShare() {
        var joint = sample("planter_joint");
        assertEquals(0, cycle.apply(EMPTY, PUT_PLUGIN, joint, 1, 0).amount());
        var one = install(State.empty(PlanterContent.POWERED), "joint");
        assertEquals(0, cycle.apply(one, PUT_PLUGIN, joint, 1, 0, 1).amount());
        assertEquals(0, cycle.apply(one, PUT_PLUGIN, sample("planter_counter"), 1, 0, 2).amount());
        var setup = equipped("joint", "reserve", "fertilizer");
        var packet = packet(100, 100);
        var required = act(setup, TOGGLE_FERTILIZER, 0);
        var waiting = cycle.apply(required, PUT_SEED_AUTO, packet, 1, 0).state();
        assertEquals(WAIT_FERTILIZER, waiting.status());
        var resumed = cycle.apply(waiting, PUT_SUPPLY, sample("nitrophosphate"), 1, 20_000, 1).state();
        assertEquals(144_000, cycle.duration(waiting));
        assertEquals(cycle.duration(waiting), resumed.round().duration());
        assertEquals(0, resumed.rack().available(Module.FERTILIZER));
        var fed = cycle.apply(setup, PUT_SUPPLY, sample("nitrophosphate"), 2, 0, 1).state();
        var growing = cycle.apply(fed, PUT_SEED_AUTO, packet, 1, 0).state();
        assertEquals(144_000, cycle.duration(growing));
        var stopped = act(restored(growing), ABORT_SEED, 1);
        assertEquals(1, stopped.rack().slots().get(1).count());
        assertNull(stopped.product());
        assertNull(stopped.mother());
        assertFalse(stopped.removable());
        assertEquals(0, cycle.apply(stopped, TAKE_PLUGIN, null, 1, 1, 2).amount());
        var returned = cycle.apply(stopped, TAKE_SUPPLY, null, 1, 1, 1).state();
        var removed = cycle.apply(returned, TAKE_PLUGIN, null, 1, 1, 2).state();
        assertNull(removed.rack().reserveFor());
        assertFalse(removed.rack().has(Module.FERTILIZER));
        assertTrue(removed.rack().has(Module.RESERVE));
        assertTrue(removed.rack().has(Module.JOINT));
    }
}
