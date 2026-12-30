package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingInput;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.WorkshopFixture.await;

/**
 * 两片田按策划坐标走手动、自动、玩家实收和异常路径，不通过界面数字推断已交货。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
class DeliveryRoundTest {
    private WorkshopFixture f;
    private MachineRef hub;
    private MachineRef silo;
    private MachineRef west;
    private MachineRef east;
    private List<MachineRef> plots;
    private Membership enrollment;
    private Selection selected;
    private SiloAccess.Access remote;

    @BeforeEach
    void farm() {
        f = new WorkshopFixture();
        hub = f.place(HUB, 0, 0);
        silo = f.place(SILO, 0, 2);
        east = f.place(COLLECTOR, 16, 0);
        west = f.place(COLLECTOR, -16, 0);
        var second = f.place(PlanterTier.POWERED.key(), -28, 2);
        var fourth = f.place(PlanterTier.AUTO.key(), 28, 2);
        plots = List.of(f.place(PlanterTier.BASIC.key(), -28, -2), second,
                f.place(PlanterTier.BASIC.key(), 28, -2), fourth);
        enrollment = new Membership(hub.instanceId(), UUID.randomUUID());
        selected = new Selection(silo.instanceId(), enrollment.ticket());
        f.route(hub, new Hub(false, selected, Map.of()));
        f.route(silo, enrollment);
        f.route(west, new Collector(hub.instanceId(), null, null, false));
        f.route(east, new Collector(hub.instanceId(), null, null, false));
        for (var planter : plots) {
            f.route(planter, new Binding(planter.position().x() < 0 ? west : east));
        }
        remote = new SiloAccess.Access(hub, silo, enrollment);
    }

    @AfterEach
    void release() {
        f.close();
    }

    /** 老箭头与全网手收均不是授权，试送后还必须单独开线，重复原号只回旧结果。 */
    @Test
    void aGrinderNeedsItsOwnGrantEvenWhenTheDestinationIsNetworked() throws Exception {
        var collector = f.place(COLLECTOR, 1, 2);
        var grinder = f.place(new NamespacedKey("teaneko", "grinder"), 13, 14);
        f.route(collector, new Collector(null, silo.instanceId(), null, false));
        var gravel = StackSample.of(f.stack(11, 1));
        f.product(grinder, gravel, 8);
        var service = automatic();
        try {
            var local = service.collection();
            var route = local.choices(collector).getFirst();
            assertEquals(grinder, route.source());
            assertTrue(local.choices(west).isEmpty());
            service.changed(grinder, IWorkshopObserver.Change.LOADED);
            await(service.collect(hub, f.actor, UUID.randomUUID(), hub));
            assertEquals(8, f.count(grinder));
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            assertEquals("denied", local.preview(grinder, route, TRY_ONE).problem());

            var trial = local.preview(collector, route, TRY_ONE);
            assertNull(trial.problem());
            assertEquals(8, trial.sourceCount());
            assertEquals(0, trial.targetCount());
            var receipt = await(local.confirm(trial, f.actor));
            assertEquals(new Transfer(trial.opId(), 1, Transfer.Status.COMMITTED), receipt);
            assertEquals(receipt, await(local.confirm(trial, f.actor)));
            assertTrue(new NetworkRoutes(f, grinder).collections(grinder).isEmpty());
            service.changed(silo, IWorkshopObserver.Change.UPDATED);
            assertEquals(7, f.count(grinder));
            assertEquals(1, f.settings.stock(silo).amount());

            var open = local.preview(collector, route, ENABLE);
            var saved = await(local.confirm(open, f.actor));
            assertEquals(Transfer.Status.COMMITTED, saved.status());
            assertEquals(saved, await(local.confirm(open, f.actor)));
            var permit = new NetworkRoutes(f, grinder).collections(grinder).getFirst();
            assertEquals(0, local.status(permit).sent());
            assertEquals(7, f.count(grinder));
            f.permitted = false;
            service.changed(collector, IWorkshopObserver.Change.UPDATED);
            assertEquals(8, f.settings.stock(silo).amount());
            assertEquals(0, f.count(grinder));
            assertEquals(7, local.status(permit).sent());
            assertEquals("empty", local.status(permit).problem());
            assertEquals(List.of(grinder, grinder), f.successes);
            f.permitted = true;
            assertEquals(receipt, await(local.confirm(trial, f.actor)));
            assertEquals(8, f.settings.stock(silo).amount());
        } finally {
            service.close();
        }
    }

    /** 本地线与联网盆要合看全仓的首件。混品不抢定，卸载冲突端后立即唤醒剩下的候选。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void firstKindIncludesOtherCollectorsAndOnlyTheRequestedManualSource(boolean unloadMachine) throws Exception {
        var collector = f.place(COLLECTOR, 1, 2);
        var machine = f.place(new NamespacedKey("teaneko", "extractor"), 3, 2);
        f.route(collector, new Collector(null, silo.instanceId(), null, false));
        f.product(machine, f.wheat, 3);
        var planter = plots.getFirst();
        f.product(planter, f.ear, 2);
        var service = automatic();
        try {
            var local = service.collection();
            var route = local.choices(collector).getFirst();
            assertEquals("untyped", local.preview(collector, route, TRY_ONE).problem());
            assertEquals(1, await(local.confirm(local.preview(collector, route, ENABLE), f.actor)).amount());
            service.changed(collector, IWorkshopObserver.Change.UPDATED);
            var line = new NetworkRoutes(f, silo).collections(silo).getFirst();
            assertEquals("untyped", local.status(line).problem());
            assertEquals("untyped", service.problem(quote(planter)));
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            var result = await(service.collect(hub, f.actor, UUID.randomUUID(), hub));
            assertEquals(0, result.stream().mapToInt(DeliveryRound.Line::sent).sum());
            var conflict = unloadMachine ? machine : planter;
            f.offline.add(conflict);
            service.changed(conflict, IWorkshopObserver.Change.UNLOADED);
            assertEquals(List.of(unloadMachine ? planter : machine), f.successes);
            var stock = f.settings.stock(silo);
            assertEquals(unloadMachine ? f.ear : f.wheat, stock.sample());
            assertEquals(unloadMachine ? 2 : 3, stock.amount());
            assertEquals(unloadMachine ? 3 : 2, f.count(conflict));
        } finally {
            service.close();
        }
    }

    /** 一旦同品已定，仓只剩一格时应按上笔成功者轮转，手收不捎走加工货。 */
    @Test
    void sameWheatFromMachineAndPlanterSharesCursorButNotManualAuthority() throws Exception {
        var collector = f.place(COLLECTOR, 1, 2);
        var machine = f.place(new NamespacedKey("teaneko", "extractor"), 3, 2);
        f.route(collector, new Collector(null, silo.instanceId(), null, false));
        f.product(machine, f.wheat, 3);
        var planter = plots.getFirst();
        f.product(planter, f.wheat, 2);
        var local = new LocalCollection(f, f.execution, f.round);
        var route = local.choices(collector).getFirst();
        assertEquals(1, await(local.confirm(local.preview(collector, route, ENABLE), f.actor)).amount());
        await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals(3, f.count(machine));
        assertEquals(2, f.settings.stock(silo).amount());
        f.route(hub, new Hub(true, selected, Map.of()));
        f.product(planter, f.wheat, 2);
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.wheat, 4095, f.settings.stock(silo).last()));
        await(f.round.deliver(silo));
        assertEquals(4096, f.settings.stock(silo).amount());
        assertEquals(2, f.count(machine));
        assertEquals(1, await(f.access.withdraw(remote, f.actor, UUID.randomUUID(), f.wheat, true)).amount());
        await(f.round.deliver(silo));
        assertEquals(List.of(planter, machine, planter), f.successes);
        assertEquals(4096, f.settings.stock(silo).amount());
    }

    /** 已看到试送报价不代表锁仓；别的收集器在确认前来货，或另一台取得原出口时都须重判。 */
    @Test
    void aTrialCannotRaceANewProductIntoAnUntypedSiloOrBypassAnOccupiedOutlet() throws Exception {
        var first = f.place(COLLECTOR, 1, 2);
        var next = f.place(COLLECTOR, -1, 2);
        for (var collector : List.of(first, next)) {
            f.route(collector, new Collector(null, silo.instanceId(), null, false));
        }
        var grinder = f.place(new NamespacedKey("teaneko", "grinder"), 3, 2);
        var local = new LocalCollection(f, f.execution, f.round);
        f.product(grinder, StackSample.of(f.stack(11, 1)), 2);
        var route = local.choices(first).getFirst();
        var trial = local.preview(first, route, TRY_ONE);
        var competing = local.preview(next, local.choices(next).getFirst(), ENABLE);
        var planter = plots.getFirst();
        f.route(hub, new Hub(true, selected, Map.of()));
        f.beforeSubmit = () -> f.product(planter, f.wheat, 1);
        assertEquals(Transfer.Status.REJECTED, await(local.confirm(trial, f.actor)).status());
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        f.offline.add(planter);
        assertEquals(0, await(local.confirm(trial, f.actor)).amount());
        var later = local.preview(first, route, TRY_ONE);
        var enable = local.preview(first, route, ENABLE);
        assertEquals(1, await(local.confirm(competing, f.actor)).amount());
        assertEquals(0, await(local.confirm(later, f.actor)).amount());
        assertEquals(0, await(local.confirm(enable, f.actor)).amount());
        assertEquals(2, f.count(grinder));
        assertTrue(local.choices(first).isEmpty());
        assertEquals(1, new NetworkRoutes(f, grinder).collections(grinder).size());
    }

    /** 已许可的空口到期时不能允许另一来源抢定，结算后的空口通知必须唤醒原仓。 */
    @Test
    void aDueEmptyProcessingOutletHoldsFirstKindUntilItsSettlement() throws Exception {
        var collector = f.place(COLLECTOR, 1, 2);
        var machine = f.place(new NamespacedKey("teaneko", "extractor"), 3, 2);
        f.route(collector, new Collector(null, silo.instanceId(), null, false));
        f.product(machine, f.wheat, 1);
        var service = automatic();
        try {
            var local = service.collection();
            var grant = local.preview(collector, local.choices(collector).getFirst(), ENABLE);
            assertEquals(1, await(local.confirm(grant, f.actor)).amount());
            f.product(machine, f.wheat, 0);
            f.due.add(machine);
            var planter = plots.getFirst();
            f.product(planter, f.ear, 2);
            service.changed(planter, IWorkshopObserver.Change.UPDATED);
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            assertEquals(2, f.count(planter));
            f.due.remove(machine);
            service.changed(machine, IWorkshopObserver.Change.UPDATED);
            assertEquals(f.ear, f.settings.stock(silo).sample());
            assertEquals(2, f.settings.stock(silo).amount());
            assertEquals(List.of(planter), f.successes);
        } finally {
            service.close();
        }
    }

    private LogisticsService automatic() {
        var service = new LogisticsService(f, f.execution, f.items, f.containers, f.settings,
                f.persistence, mock(ILogger.class), new ProcessingInput(f, f.items));
        when(f.execution.supplyAsync(any())).thenAnswer(call ->
                completedFuture(call.<Supplier<?>>getArgument(0).get()));
        f.route(hub, new Hub(true, selected, Map.of()));
        service.initialize(mock(JavaPlugin.class, RETURNS_DEEP_STUBS));
        return service;
    }

    private Quote quote(MachineRef planter) {
        return new NetworkRoutes(f, planter).quote(f, f.items, planter, f.offer(planter), null);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void initialScanDoesNotLetEitherSideClaimTheKindBeforeBothAreKnown(boolean eastFirst) throws Exception {
        var first = plots.get(eastFirst ? 3 : 0);
        var second = plots.get(eastFirst ? 0 : 3);
        f.ready = false;
        f.offline.add(second);
        f.product(plots.getFirst(), f.ear, 7);
        f.product(plots.getLast(), f.wheat, 3);
        var service = automatic();
        try {
            service.changed(first, IWorkshopObserver.Change.LOADED);
            assertEquals("recovering", service.problem(quote(first)));
            var result = await(service.collect(west, f.actor, UUID.randomUUID(), hub));
            assertEquals(0, result.stream().mapToInt(DeliveryRound.Line::sent).sum());
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            f.offline.remove(second);
            service.changed(second, IWorkshopObserver.Change.LOADED);
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            f.ready = true;
            service.ready();
            assertEquals("untyped", service.problem(quote(first)));
            assertEquals("untyped", service.problem(quote(second)));
            assertEquals(7, f.count(plots.getFirst()));
            assertEquals(3, f.count(plots.getLast()));
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        } finally {
            service.close();
        }
    }

    @Test
    void scanFinishingWithOneSourceRetriesThatSiloWithoutWaitingForAnOfflineOne() {
        f.ready = false;
        f.offline.add(plots.getLast());
        f.product(plots.getFirst(), f.ear, 7);
        f.product(plots.getLast(), f.wheat, 3);
        var service = automatic();
        try {
            service.changed(silo, IWorkshopObserver.Change.LOADED);
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            f.ready = true;
            service.ready();
            assertEquals(7, f.settings.stock(silo).amount());
            assertEquals(3, f.count(plots.getLast()));
            assertEquals(List.of(plots.getFirst()), f.successes);
        } finally {
            service.close();
        }
    }

    @Test
    void playersMayTypeByDepositingWhileACandidateAwaitsSettlement() throws Exception {
        f.route(hub, new Hub(true, selected, Map.of()));
        f.product(plots.getFirst(), f.ear, 7);
        f.due.add(plots.getLast());
        await(f.round.deliver(silo));
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        var held = f.stack(1, 2);
        when(f.inventory.getItem(0)).thenReturn(held);
        f.carried = 2;
        var slot = new SiloAccess.Slot(0, f.ear, 2, 0, 0);
        assertEquals(1, await(f.access.deposit(remote, f.actor, UUID.randomUUID(), slot, true, false, f.revision(silo))).amount());
        assertEquals(f.ear, f.settings.stock(silo).sample());
        assertEquals(1, f.settings.stock(silo).amount());
        assertEquals(1, f.carried);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void emptyCandidateSettlesOrUnloadsAndWakesTheWaitingWarehouse(boolean unload) {
        var empty = plots.getLast();
        f.due.add(empty);
        f.product(plots.getFirst(), f.ear, 7);
        var service = automatic();
        try {
            service.changed(silo, IWorkshopObserver.Change.LOADED);
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            if (unload) {
                f.offline.add(empty);
                service.changed(empty, IWorkshopObserver.Change.UNLOADED);
            } else {
                // 半程结算或停等药只改变了生长状态，产品格仍为空。
                f.due.remove(empty);
                service.changed(empty, IWorkshopObserver.Change.UPDATED);
            }
            assertEquals(7, f.settings.stock(silo).amount());
            assertEquals(List.of(plots.getFirst()), f.successes);
        } finally {
            service.close();
        }
    }

    @Test
    void sourceLoadingBetweenQuoteAndCommitPreventsFirstKindAndRechecksTheOffer() {
        var late = plots.getLast();
        f.offline.add(late);
        f.product(plots.getFirst(), f.ear, 7);
        f.product(late, f.wheat, 3);
        var service = automatic();
        try {
            f.beforeCommit = () -> {
                f.offline.remove(late);
                service.changed(late, IWorkshopObserver.Change.LOADED);
            };
            service.changed(silo, IWorkshopObserver.Change.LOADED);
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            assertTrue(f.successes.isEmpty());
            assertEquals("untyped", service.problem(quote(plots.getFirst())));
            assertEquals("untyped", service.problem(quote(late)));
        } finally {
            service.close();
        }
    }

    @Test
    void firstKindWaitsForReloadedEmptyQuoteBeforeEitherManualOrAutomaticCollection() throws Exception {
        var wheat = plots.getFirst();
        var ripening = plots.getLast();
        f.product(wheat, f.wheat, 2);
        f.due.add(ripening);
        var manual = await(f.round.collect(west, f.actor, UUID.randomUUID(), hub));
        assertEquals(0, manual.stream().mapToInt(DeliveryRound.Line::sent).sum());
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));

        f.route(hub, new Hub(true, selected, Map.of()));
        await(f.round.deliver(silo));
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        f.due.remove(ripening);
        f.product(ripening, f.ear, 1);
        await(f.round.deliver(silo));
        assertEquals(2, f.offer(wheat).available());
        assertEquals(1, f.offer(ripening).available());
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        assertEquals("untyped", f.feedback.getLast().reason());
    }

    @Test
    void firstKindAndTwoFieldsFromOneCollector() throws Exception {
        f.product(plots.getFirst(), f.ear, 1);
        f.product(plots.getLast(), f.ear, 1);
        await(f.round.deliver(silo));
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        var initial = await(f.round.collect(west, f.actor, UUID.randomUUID(), hub));
        assertEquals(2, initial.stream().mapToInt(DeliveryRound.Line::sent).sum());
        assertEquals(2, f.settings.stock(silo).amount());
        assertEquals(f.ear, f.settings.stock(silo).sample());
        assertEquals(1, await(f.access.withdraw(remote, f.actor, UUID.randomUUID(), f.ear, true)).amount());
        assertEquals(1, f.settings.stock(silo).amount());
        var held = f.stack(1, 1);
        when(f.inventory.getItem(0)).thenReturn(held);
        assertEquals(1, await(f.access.deposit(remote, f.actor, UUID.randomUUID(), new SiloAccess.Slot(0, f.ear, 1, 0, 0),
                true, false, f.revision(silo))).amount());
        assertEquals(2, f.settings.stock(silo).amount());
        f.route(hub, new Hub(true, selected, Map.of()));
        f.product(plots.getLast(), f.ear, 1);
        await(f.round.deliver(silo));
        assertEquals(3, f.settings.stock(silo).amount());
        assertEquals(0, f.carried);
    }

    @Test
    void keeps4101AndResumesAfterLastPartialSuccessAcrossReload() throws Exception {
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 4082, null));
        int[] quantities = {6, 6, 3, 4};
        for (int i = 0; i < plots.size(); i++) {
            f.product(plots.get(i), f.ear, quantities[i]);
        }
        var first = await(f.round.collect(west, f.actor, UUID.randomUUID(), hub));
        assertEquals(List.of(6, 6, 2, 0), first.stream().map(DeliveryRound.Line::sent).toList());
        assertEquals(List.of(0, 0, 1, 4), first.stream().map(DeliveryRound.Line::remaining).toList());
        assertEquals("sink_full", first.getLast().reason());
        assertEquals(plots.get(2).instanceId(), f.settings.stock(silo).last().instanceId());
        assertEquals(4096, f.settings.stock(silo).amount());
        var json = JsonMapper.builder().build();
        var restored = json.readValue(json.writeValueAsBytes(f.settings.stock(silo)), SiloStock.class);
        f.data.get(silo).put(SiloStock.KEY, restored);
        f.route(hub, new Hub(true, selected, Map.of()));
        await(f.round.deliver(silo));
        assertEquals(3, f.successes.size());
        f.room = 5;
        assertEquals(5, await(f.access.withdraw(remote, f.actor, UUID.randomUUID(), f.ear, false)).amount());
        assertEquals(4091, f.settings.stock(silo).amount());
        await(f.round.deliver(silo));
        await(f.round.deliver(silo));
        await(f.round.collect(east, f.actor, UUID.randomUUID(), hub));
        assertEquals(List.of(plots.get(0), plots.get(1), plots.get(2), plots.get(3), plots.get(2)), f.successes);
        assertEquals(0, plots.stream().mapToInt(f::count).sum());
        assertEquals(4101, f.settings.stock(silo).amount() + f.carried);
    }

    @Test
    void gathersAllEligibleKindsBeforeTypingButNeverSendsSingleMachineForManualRequest() throws Exception {
        var local = f.place(COLLECTOR, 0, 3);
        var nearby = f.place(PlanterTier.POWERED.key(), 1, 3);
        f.route(local, new Collector(null, silo.instanceId(), null, false));
        f.route(nearby, new Binding(local));
        f.product(nearby, f.wheat, 3);
        f.product(plots.getFirst(), f.ear, 7);
        var report = await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals("untyped", report.getFirst().reason());
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        f.carried = 1;
        var stack = f.stack(1, 1);
        when(f.inventory.getItem(1)).thenReturn(stack);
        await(f.access.deposit(remote, f.actor, UUID.randomUUID(),
                new SiloAccess.Slot(1, f.ear, 1, 0, 0), false, false, f.revision(silo)));
        await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals(8, f.settings.stock(silo).amount());
        assertEquals(3, f.count(nearby));
        f.product(nearby, f.ear, 2);
        await(f.round.collect(east, f.actor, UUID.randomUUID(), hub));
        assertEquals(2, f.count(nearby));
        await(f.round.deliver(silo));
        assertEquals(10, f.settings.stock(silo).amount());
    }

    @Test
    void dueWheatAtItsOwnSiloDoesNotBlockEarTypingAtTheDefaultSilo() throws Exception {
        var alternate = f.place(SILO, 1, 2);
        var member = new Membership(hub.instanceId(), UUID.randomUUID());
        f.route(alternate, member);
        var wheat = new Selection(alternate.instanceId(), member.ticket());
        f.route(hub, new Hub(false, selected, Map.of(PlanterProduct.WHEAT, wheat)));
        f.product(plots.getFirst(), f.ear, 7);
        f.product(plots.getLast(), f.wheat, 3);
        f.due.add(plots.getLast());
        var result = await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals(7, result.getFirst().sent());
        assertEquals(7, f.settings.stock(silo).amount());
        assertEquals(f.ear, f.settings.stock(silo).sample());
        assertEquals(3, f.count(plots.getLast()));
        assertEquals(SiloStock.EMPTY, f.settings.stock(alternate));
        f.due.clear();
        await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals(3, f.settings.stock(alternate).amount());
    }

    @Test
    void perProductSelectionSurvivesLostWarehouseWithoutFallingBack() throws Exception {
        var alternate = f.place(SILO, 1, 2);
        var member = new Membership(hub.instanceId(), UUID.randomUUID());
        f.route(alternate, member);
        var wheat = new Selection(alternate.instanceId(), member.ticket());
        f.route(hub, new Hub(true, selected, Map.of(PlanterProduct.WHEAT, wheat)));
        f.product(plots.getFirst(), f.ear, 7);
        f.product(plots.getLast(), f.wheat, 3);
        await(f.round.deliver(silo));
        await(f.round.deliver(alternate));
        assertEquals(7, f.settings.stock(silo).amount());
        assertEquals(3, f.settings.stock(alternate).amount());
        f.product(plots.getLast(), f.wheat, 5);
        f.route(alternate, Membership.NONE);
        f.route(alternate, new Membership(hub.instanceId(), UUID.randomUUID()));
        var result = await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals("no_silo", result.getLast().reason());
        assertEquals(5, f.count(plots.getLast()));
        assertEquals(3, f.settings.stock(alternate).amount());
        assertEquals(7, f.settings.stock(silo).amount());
    }

    @Test
    void reQuotesAfterHandTakeAndSkipsDetachedOrUnloadedSources() throws Exception {
        f.product(plots.getFirst(), f.ear, 7);
        f.product(plots.getLast(), f.ear, 1);
        f.offline.add(east);
        f.beforeSubmit = () -> f.product(plots.getFirst(), f.ear, 4);
        await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals(4, f.settings.stock(silo).amount());
        assertEquals(1, f.count(plots.getLast()));
        f.offline.clear();
        f.route(east, Collector.DETACHED);
        await(f.round.collect(west, f.actor, UUID.randomUUID(), hub));
        assertEquals(4, f.settings.stock(silo).amount());
        f.route(east, new Collector(hub.instanceId(), null, null, false));
        f.offline.add(hub);
        await(f.round.deliver(silo));
        assertEquals(1, f.count(plots.getLast()));
        f.offline.clear();
        f.rejectNext = true;
        await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals(1, f.count(plots.getLast()));
        assertEquals(4, f.settings.stock(silo).amount());
        await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals(5, f.settings.stock(silo).amount());
    }

    @Test
    void sameItemCountChangeBetweenSelectionAndPackingCannotCommitEvenOneItem() throws Exception {
        var original = f.stack(1, 5);
        var fewer = f.stack(1, 4);
        var more = f.stack(1, 6);
        when(f.inventory.getItem(3)).thenReturn(original, fewer, original, more);
        var slot = new SiloAccess.Slot(3, f.ear, 5, 0, 0);
        f.carried = 4;
        assertEquals(0, await(f.access.deposit(remote, f.actor, UUID.randomUUID(),
                slot, true, false, f.revision(silo))).amount());
        assertEquals(4, f.carried);
        f.carried = 6;
        assertEquals(0, await(f.access.deposit(remote, f.actor, UUID.randomUUID(),
                slot, false, false, f.revision(silo))).amount());
        assertEquals(6, f.carried);
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
    }

    /** 同一张仓票、同一修订，排队时卸载重载仍要撤销原槽扣料。重新选料后才可实际存入。 */
    @Test
    void aReloadBetweenSelectionAndQueueBindingRejectsTheOldSlot() throws Exception {
        var stack = f.stack(1, 2);
        when(f.inventory.getItem(3)).thenReturn(stack);
        f.carried = 2;
        long revision = f.revision(silo);
        for (var endpoint : List.of(silo, hub)) {
            var slot = new SiloAccess.Slot(3, f.ear, 2, f.loadEpoch(hub), f.loadEpoch(silo));
            f.beforeSubmit = () -> f.epochs.merge(endpoint, 1L, Long::sum);
            assertEquals(0, await(f.access.deposit(remote, f.actor, UUID.randomUUID(), slot, false, false,
                    revision)).amount());
            assertEquals(2, f.carried);
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        }
        var fresh = new SiloAccess.Slot(3, f.ear, 2, f.loadEpoch(hub), f.loadEpoch(silo));
        assertEquals(2, await(f.access.deposit(remote, f.actor, UUID.randomUUID(), fresh, false, false,
                revision)).amount());
        assertEquals(0, f.carried);
        assertEquals(2, f.settings.stock(silo).amount());
    }

    @Test
    void aWithdrawalCannotExpandAnAlreadyQuotedDeposit() throws Exception {
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 4095, null));
        var slot = new SiloAccess.Slot(3, f.ear, 64, 0, 0);
        var original = f.stack(1, 64);
        when(f.inventory.getItem(3)).thenReturn(original);
        f.carried = 64;
        long quoted = f.revision(silo);
        f.room = 32;
        assertEquals(32, await(f.access.withdraw(remote, f.actor, UUID.randomUUID(), f.ear, false)).amount());

        var stale = await(f.access.deposit(remote, f.actor, UUID.randomUUID(), slot, false, false, quoted));
        assertEquals(0, stale.amount(), "原报价只剩一个空位，取货后不得按新余位多扣");
        assertEquals(96, f.carried);
        assertEquals(4063, f.settings.stock(silo).amount());
        var fresh = await(f.access.deposit(remote, f.actor, UUID.randomUUID(), slot, false, false, f.revision(silo)));
        assertEquals(33, fresh.amount());
        assertEquals(63, f.carried);
        assertEquals(4096, f.settings.stock(silo).amount());
    }

    @Test
    void partialPlayerDeliveryAndRetypingRequireTheOriginalEmptyWarehouse() throws Exception {
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 4094, null));
        f.carried = 5;
        var slot = new SiloAccess.Slot(3, f.ear, 5, 0, 0);
        var actual = f.stack(1, 5);
        when(f.inventory.getItem(3)).thenReturn(actual);
        assertEquals(2, await(f.access.deposit(remote, f.actor, UUID.randomUUID(),
                slot, false, false, f.revision(silo))).amount());
        assertEquals(3, f.carried);
        assertEquals(4096, f.settings.stock(silo).amount());
        f.room = 0;
        assertEquals(0, await(f.access.withdraw(remote, f.actor, UUID.randomUUID(), f.ear, false)).amount());
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 1, null));
        f.room = 64;
        await(f.access.withdraw(remote, f.actor, UUID.randomUUID(), f.ear, false));
        var empty = f.settings.stock(silo);
        assertEquals(f.ear, empty.sample());
        assertEquals(0, empty.room(f.renamed, false));
        assertEquals(0, empty.room(new StackSample(1, "Ag==", 1), true));
        var small = f.stack(4, 4);
        when(f.inventory.getItem(3)).thenReturn(small);
        var change = new SiloAccess.Slot(3, f.small, 4, 0, 0);
        var direct = new SiloAccess.Access(silo, silo, enrollment);
        long revision = f.revision(silo);
        assertEquals(0, await(f.access.deposit(remote, f.actor, UUID.randomUUID(), change, true, true, revision)).amount());
        assertEquals(0, await(f.access.deposit(direct, f.actor, UUID.randomUUID(), change, true, true, revision - 1)).amount());
        f.permitted = false;
        assertEquals(0, await(f.access.deposit(direct, f.actor, UUID.randomUUID(), change, true, true, revision)).amount());
        f.permitted = true;
        assertEquals(1, await(f.access.deposit(direct, f.actor, UUID.randomUUID(), change, true, true, revision)).amount());
        assertEquals(1024, f.settings.stock(silo).limit());
        assertEquals(1, f.settings.stock(silo).amount());
        assertEquals(3, f.carried);
    }

    @Test
    void fullSpecificSiloDoesNotRegisterOrSubmitAnUnrelatedUntypedDefault() throws Exception {
        var other = f.place(SILO, -1, 2);
        var member = new Membership(hub.instanceId(), UUID.randomUUID());
        var service = automatic();
        try {
            f.route(other, member);
            var wheat = new Selection(other.instanceId(), member.ticket());
            f.route(hub, new Hub(true, selected, Map.of(PlanterProduct.WHEAT, wheat)));
            f.data.get(other).put(SiloStock.KEY, new SiloStock(f.wheat, 4096, null));
            f.product(plots.getFirst(), f.wheat, 3);
            f.beforeSubmit = () -> fail("分仓时不应为无实际来货的默认仓提交操作");
            await(f.round.deliver(silo));
            f.beforeSubmit = () -> fail("已满的指定仓不应反复提交拒绝回执");
            service.changed(plots.getFirst(), IWorkshopObserver.Change.UPDATED);
            assertEquals("sink_full", service.problem(quote(plots.getFirst())));
            f.beforeSubmit = () -> {};
            clearInvocations(f.execution);
            var unrelated = f.place(PlanterTier.BASIC.key(), 70, 70);
            f.route(unrelated, Binding.MANUAL);
            service.changed(unrelated, IWorkshopObserver.Change.UPDATED);
            verify(f.execution, never()).runAtBlock(eq(silo.position()), any());
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            assertEquals(3, f.count(plots.getFirst()));
        } finally {
            service.close();
        }
    }

    @Test
    void removingAConflictingSourceWakesTheOriginalWarehouseWithoutProductionOrPolling() {
        var service = automatic();
        f.product(plots.getFirst(), f.ear, 7);
        f.product(plots.getLast(), f.wheat, 3);
        try {
            service.changed(silo, IWorkshopObserver.Change.UPDATED);
            assertEquals("untyped", service.problem(quote(plots.getFirst())));
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
            f.route(plots.getLast(), Binding.MANUAL);
            service.changed(plots.getLast(), IWorkshopObserver.Change.UPDATED);
            assertEquals(7, f.settings.stock(silo).amount());
            assertEquals(3, f.count(plots.getLast()));
        } finally {
            service.close();
        }
        service.close();
        f.product(plots.getFirst(), f.ear, 2);
        service.changed(silo, IWorkshopObserver.Change.LOADED);
        assertEquals(7, f.settings.stock(silo).amount());
    }

    @Test
    void aCancelledRegionQuoteDoesNotAbortAnIndependentDestination() throws Exception {
        var alternate = f.place(SILO, -1, 2);
        var member = new Membership(hub.instanceId(), UUID.randomUUID());
        f.route(alternate, member);
        var wheat = new Selection(alternate.instanceId(), member.ticket());
        f.route(hub, new Hub(false, selected, Map.of(PlanterProduct.WHEAT, wheat)));
        f.product(plots.getFirst(), f.ear, 7);
        f.product(plots.getLast(), f.wheat, 3);
        doReturn(CompletableFuture.failedFuture(new CancellationException("已卸载")))
                .when(f.execution).runAtBlock(eq(silo.position()), any());
        var result = await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub));
        assertEquals("unloaded", result.getFirst().reason());
        assertEquals(7, f.count(plots.getFirst()));
        assertEquals(3, f.settings.stock(alternate).amount());
    }

    @Test
    void replayedManualClickCannotCountNewProduceAsAlreadyDelivered() throws Exception {
        var source = plots.getFirst();
        var click = UUID.randomUUID();
        f.product(source, f.ear, 7);
        await(f.round.collect(west, f.actor, click, hub));
        assertEquals(7, f.settings.stock(silo).amount());
        f.product(source, f.ear, 1);
        var replay = await(f.round.collect(west, f.actor, click, hub)).stream()
                .filter(line -> line.planter().equals(source)).findFirst().orElseThrow();
        assertEquals(0, replay.sent());
        assertEquals(1, replay.remaining());
        assertEquals(List.of(source), f.successes);
        assertEquals(1, f.count(source));
        assertEquals(7, f.settings.stock(silo).amount());
        await(f.round.collect(west, f.actor, UUID.randomUUID(), hub));
        assertEquals(List.of(source, source), f.successes);
        assertEquals(0, f.count(source));
        assertEquals(8, f.settings.stock(silo).amount());
    }

    /** 第一票后像尚在写，第二位主人只有一个产品，不能指望下一轮产出唤醒。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void separateOwnersQueueOnlyForTheSamePhysicalChunk(boolean sameChunk) throws Exception {
        var first = new ContainerSeal.Ref(new FoliaBlockPosition(f.world, -16, 65, 1),
                Material.BARREL, UUID.randomUUID());
        var other = UUID.randomUUID();
        int x = sameChunk ? -1 : 0;
        var collector = f.register(new MachineRef(new FoliaBlockPosition(f.world, x, 65, 4), COLLECTOR,
                UUID.randomUUID(), other));
        var second = new ContainerSeal.Ref(new FoliaBlockPosition(f.world, x, 65, 5),
                Material.CHEST, UUID.randomUUID());
        var source = f.register(new MachineRef(new FoliaBlockPosition(f.world, x, 65, 6), PlanterTier.AUTO.key(),
                UUID.randomUUID(), other));
        f.route(source, new Binding(collector));
        f.route(west, new Collector(null, null, first, false));
        f.route(collector, new Collector(null, null, second, false));
        f.product(plots.getFirst(), f.wheat, 1);
        f.product(source, f.wheat, 1);
        var saved = new CompletableFuture<Void>();
        var tickets = new ArrayList<Delivery.Ticket>();
        for (var target : List.of(first, second)) {
            var plan = new Transfer.Plan("container:" + target.instanceId(),
                    List.of(new Transfer.Slot(0, null, 0, f.wheat, 1)), 1);
            var endpoint = mock(IWorkshopEndpoint.class);
            var chunk = target.position().chunkX() + "/" + target.position().chunkZ();
            when(endpoint.target()).thenReturn(new Delivery.Target(chunk, plan.endpoint(), target.type().name(),
                    "", "receipt"));
            when(f.containers.cursor(target)).thenReturn(completedFuture(
                    new ContainerTarget.Result<>(Optional.empty(), null)));
            when(f.containers.plan(any(), eq(target), any(), any())).thenReturn(completedFuture(
                    new ContainerTarget.Result<>(new ContainerTarget.Quote(plan, endpoint), null)));
            when(endpoint.capture(any(), any())).thenAnswer(call -> {
                var ticket = call.getArgument(0, Delivery.Ticket.class);
                tickets.add(ticket);
                return completedFuture(Optional.of(new Delivery.Proof(ticket, Delivery.Phase.BEFORE,
                        2 * ticket.sequence(), "empty", "full")));
            });
            when(endpoint.apply(any())).thenAnswer(call -> {
                var permit = call.getArgument(0, Delivery.Permit.class);
                assertTrue(permit.claim());
                var ticket = permit.ticket();
                return (first.equals(target) ? saved : completedFuture(null)).thenApply(ignored ->
                        Optional.of(new Delivery.Proof(ticket, Delivery.Phase.AFTER,
                                2 * ticket.sequence() + 1, "empty", "full")));
            });
            when(endpoint.release(any(), any())).thenReturn(completedFuture(null));
        }
        var primary = f.round.deliver(first, List.of(west));
        var secondary = f.round.deliver(second, List.of(collector));
        try {
            assertFalse(primary.toCompletableFuture().isDone());
            assertEquals(!sameChunk, secondary.toCompletableFuture().isDone());
            assertEquals(sameChunk ? 1 : 0, f.count(source));
            assertEquals(sameChunk ? 1 : 2, tickets.size());
        } finally {
            saved.complete(null);
        }
        await(primary);
        await(secondary);
        assertEquals(2, tickets.size());
        assertEquals(sameChunk ? 1L : 0L, tickets.getLast().previous());
        assertEquals(0, f.count(source) + f.count(plots.getFirst()));
        assertEquals(2, f.feedback.stream().mapToInt(DeliveryRound.Line::sent).sum());
    }

    @Test
    void manualCollectionQueuedBehindAutomaticDeliveryRechecksTheSameOwnersRemainingStock() throws Exception {
        var source = plots.getFirst();
        f.route(hub, new Hub(true, selected, Map.of()));
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 4092, null));
        f.product(source, f.ear, 7);
        var release = new CompletableFuture<Void>();
        doAnswer(call -> {
            call.<Consumer<Block>>getArgument(1).accept(mock(Block.class));
            return release;
        }).when(f.execution).runAtBlock(eq(silo.position()), any());
        var automatic = f.round.deliver(silo);
        var manual = f.round.collect(hub, f.actor, UUID.randomUUID(), hub);
        try {
            assertFalse(automatic.toCompletableFuture().isDone());
            assertFalse(manual.toCompletableFuture().isDone());
            assertEquals(7, f.count(source));
        } finally {
            release.complete(null);
        }
        await(automatic);
        var line = await(manual).getFirst();
        assertEquals(0, line.sent());
        assertEquals(3, line.remaining());
        assertEquals("sink_full", line.reason());
        assertEquals(4096, f.settings.stock(silo).amount());
        assertEquals(3, f.count(source));
        assertEquals(List.of(source), f.successes);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void aSourceUnavailableWhileTheManualRequestWaitsIsNotReportedAsEmpty(boolean pending) throws Exception {
        var source = plots.getFirst();
        f.product(source, f.ear, 7);
        f.beforeSubmit = () -> (pending ? f.held : f.offline).add(source);
        var line = await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub)).getFirst();
        assertEquals(pending ? "unsettled" : "unloaded", line.reason());
        assertEquals(0, line.sent());
        assertEquals(7, f.count(source));
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
    }

    @Test
    void aLateBoxFailureCannotEraseTheNewMixedSiloResult() {
        var source = plots.getFirst();
        var target = new ContainerSeal.Ref(new FoliaBlockPosition(f.world, -16, 65, 1),
                Material.BARREL, UUID.randomUUID());
        f.route(west, new Collector(null, null, target, false));
        f.product(source, f.ear, 7);
        f.product(plots.getLast(), f.wheat, 3);
        var late = new CompletableFuture<ContainerTarget.Result<Optional<Cursor>>>();
        var replaced = new ContainerTarget.Result<Optional<Cursor>>(null, "replaced");
        when(f.containers.cursor(target)).thenReturn(late).thenReturn(completedFuture(replaced));
        var service = automatic();
        try {
            service.changed(west, IWorkshopObserver.Change.LOADED);
            verify(f.containers).cursor(target);
            var original = f.offer(source);
            f.route(west, new Collector(hub.instanceId(), null, null, false));
            service.changed(west, IWorkshopObserver.Change.UPDATED);
            assertEquals("untyped", service.problem(quote(source)));
            late.complete(replaced);
            assertEquals(original, f.offer(source));
            assertEquals("untyped", service.problem(quote(source)));
            assertEquals(SiloStock.EMPTY, f.settings.stock(silo));

            // 同一个原箱在当前仍获授权时，确实失效的原因必须可见。
            f.route(west, new Collector(null, null, target, false));
            service.changed(west, IWorkshopObserver.Change.UPDATED);
            assertEquals("replaced", service.problem(quote(source)));
            verify(f.containers, never()).plan(any(), any(), any(), any());
            assertEquals(7, f.count(source));
        } finally {
            service.close();
        }
    }

    @Test
    void aDueOfferAtATypedSiloRequiresRecheckingWhileLostPermissionRemainsRevoked() throws Exception {
        var source = plots.getFirst();
        var last = plots.getLast();
        var previous = new SiloStock(f.ear, 4, new Cursor(last.position(), last.instanceId()));
        f.data.get(silo).put(SiloStock.KEY, previous);
        f.product(source, f.ear, 7);
        // 在目标区域已完成验仓、主人事务尚未扣货时跨过截止点。
        doAnswer(call -> {
            call.<Consumer<Block>>getArgument(1).accept(mock(Block.class));
            f.due.add(source);
            return completedFuture(null);
        }).doAnswer(call -> {
            call.<Consumer<Block>>getArgument(1).accept(mock(Block.class));
            return completedFuture(null);
        }).when(f.execution).runAtBlock(eq(silo.position()), any());
        var expired = await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub)).getFirst();
        assertEquals("recheck", expired.reason());
        assertEquals(0, expired.sent());
        assertEquals(7, expired.remaining());
        assertEquals(previous, f.settings.stock(silo));
        f.due.remove(source);
        f.permitted = false;
        var denied = await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub)).getFirst();
        assertEquals("revoked", denied.reason());
        assertEquals(7, f.count(source));
        assertEquals(previous, f.settings.stock(silo));
        f.permitted = true;
        assertEquals(7, await(f.round.collect(hub, f.actor, UUID.randomUUID(), hub)).getFirst().sent());
        assertEquals(11, f.settings.stock(silo).amount());
        assertEquals(List.of(source), f.successes);
    }

    @Test
    void aChangedDestinationDoesNotInheritTheOtherSilosFeedback() {
        var first = plots.getFirst();
        f.product(first, f.ear, 2);
        f.product(plots.getLast(), f.wheat, 3);
        var service = automatic();
        try {
            service.changed(first, IWorkshopObserver.Change.UPDATED);
            assertEquals("untyped", service.problem(quote(first)));
            var other = f.place(SILO, 1, 2);
            var member = new Membership(hub.instanceId(), UUID.randomUUID());
            f.route(other, member);
            var ear = new Selection(other.instanceId(), member.ticket());
            f.route(hub, new Hub(true, selected, Map.of(PlanterProduct.EAR, ear)));
            assertNull(service.problem(quote(first)));
            service.changed(hub, IWorkshopObserver.Change.UPDATED);
            assertEquals(2, f.settings.stock(other).amount());
            assertEquals(3, f.settings.stock(silo).amount());
            assertEquals(0, f.count(first) + f.count(plots.getLast()));
        } finally {
            service.close();
        }
    }

    @Test
    void anUnknownProductCannotBeRoutedAsDefaultOrBypassIdentificationIntoAContainer() {
        var source = plots.getFirst();
        f.product(source, f.ear, 7);
        // 去掉定制身份后，纸质载体本身不是栽培盆产品。
        doReturn(Optional.empty()).when(f.items).keyOf(any());
        assertThrows(IllegalArgumentException.class, () -> f.round.collect(west, f.actor, UUID.randomUUID(), hub));
        f.route(hub, new Hub(true, selected, Map.of()));
        var warehouseError = assertThrows(ExecutionException.class, () -> await(f.round.deliver(silo)));
        assertInstanceOf(IllegalArgumentException.class, warehouseError.getCause());
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));

        var target = new ContainerSeal.Ref(new FoliaBlockPosition(f.world, -16, 65, 1),
                Material.BARREL, UUID.randomUUID());
        f.route(west, new Collector(null, null, target, false));
        when(f.containers.cursor(target)).thenReturn(completedFuture(
                new ContainerTarget.Result<>(Optional.empty(), null)));
        var boxError = assertThrows(ExecutionException.class, () -> await(f.round.deliver(target, List.of(west))));
        assertInstanceOf(IllegalArgumentException.class, boxError.getCause());
        verify(f.containers, never()).plan(any(), any(), any(), any());
        assertEquals(7, f.count(source));
        assertTrue(f.successes.isEmpty());
    }

    @Test
    void indeterminateContainerWriteDoesNotConsumeOrResendTheOffer() throws Exception {
        var target = new ContainerSeal.Ref(new FoliaBlockPosition(f.world, -16, 65, 1),
                Material.BARREL, UUID.randomUUID());
        f.route(west, new Collector(null, null, target, false));
        var source = plots.getFirst();
        f.product(source, f.ear, 7);
        var plan = new Transfer.Plan("container:" + target.instanceId(),
                List.of(new Transfer.Slot(0, null, 0, f.ear, 7)), 7);
        when(f.containers.cursor(target)).thenReturn(completedFuture(
                new ContainerTarget.Result<>(Optional.empty(), null)));
        var endpoint = mock(IWorkshopEndpoint.class);
        when(endpoint.target()).thenReturn(new Delivery.Target("chunk", plan.endpoint(), "barrel", "", "receipt"));
        when(endpoint.capture(any(), any())).thenAnswer(call -> completedFuture(Optional.of(
                new Delivery.Proof(call.getArgument(0), Delivery.Phase.BEFORE, 1, "empty", "full"))));
        when(endpoint.apply(any())).thenAnswer(call -> {
            assertTrue(call.getArgument(0, Delivery.Permit.class).claim());
            return CompletableFuture.failedFuture(new IllegalStateException("后像写者未能确认正式文件。"));
        });
        when(f.containers.plan(eq(west), eq(target), any(), any())).thenReturn(completedFuture(
                new ContainerTarget.Result<>(new ContainerTarget.Quote(plan, endpoint), null)));
        await(f.round.deliver(target, List.of(west)));
        await(f.round.deliver(target, List.of(west)));
        assertTrue(f.pending(source));
        assertNull(f.offer(source));
        assertEquals(7, f.count(source));
        assertEquals("unsettled", f.feedback.getFirst().reason());
        verify(endpoint).capture(any(), any());
        verify(endpoint).apply(any());
        verify(endpoint, never()).release(any(), any());
    }
}
