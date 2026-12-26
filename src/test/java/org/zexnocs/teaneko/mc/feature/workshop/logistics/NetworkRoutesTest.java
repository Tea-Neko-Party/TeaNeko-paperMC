package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Request;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterProduct;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsSettings.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.WorkshopFixture.await;

/**
 * 经关系预览和正式确认入口覆盖多网、离线占位、指定过期、拆除接替及旧页面失效。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
class NetworkRoutesTest {
    private WorkshopFixture f;
    private MachineRef hub;

    @BeforeEach
    void owner() {
        f = new WorkshopFixture();
        hub = f.place(HUB, 0, 0);
    }

    @AfterEach
    void release() {
        f.close();
    }

    private NetworkRoutes routes() {
        return new NetworkRoutes(f, hub);
    }

    private Transfer confirm(Request request) throws Exception {
        var preview = f.settings.preview(routes(), request);
        return await(f.settings.confirm(request.machine(), f.actor, UUID.randomUUID(), preview));
    }

    private MachineRef at(NamespacedKey type, int x, int y, int z) {
        return f.register(new MachineRef(new FoliaBlockPosition(f.world, x, 65 + y, z),
                type, UUID.randomUUID(), f.owner));
    }

    @Test
    void includesAllCornersButExcludesOtherWorldOtherOwnerAndSingleAxisOverflow() {
        var collector = at(COLLECTOR, 16, 8, 16);
        var silo = at(SILO, -16, -8, -16);
        var far = at(COLLECTOR, 17, 0, 0);
        var high = at(SILO, 0, 9, 0);
        var corner = at(PLANTER, 28, 12, 4);
        at(PLANTER, 29, 8, 16);
        at(PLANTER, 16, 13, 16);
        f.register(new MachineRef(corner.position(), PLANTER, UUID.randomUUID(), UUID.randomUUID()));
        f.register(new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 16, 65, 16),
                COLLECTOR, UUID.randomUUID(), f.owner));
        var routes = routes();
        assertEquals(List.of(collector), routes.nearby(hub, COLLECTOR));
        assertEquals(List.of(silo), routes.nearby(hub, SILO));
        assertEquals(List.of(corner), routes.nearby(collector, PLANTER));
        assertEquals("out_of_range", f.settings.preview(routes, new Request(ATTACH, far, hub)).problem());
        assertEquals("out_of_range", f.settings.preview(routes, new Request(ATTACH, high, hub)).problem());
        assertFalse(touches(collector, corner.position()));
    }

    @Test
    void eightPlusEightAndOfflineMembersDoNotReleaseTheirPlaces() throws Exception {
        for (int i = 1; i <= LIMIT; i++) {
            var collector = f.place(COLLECTOR, i, 1);
            var silo = f.place(SILO, i, -1);
            assertEquals(1, confirm(new Request(ATTACH, collector, hub)).amount());
            assertEquals(1, confirm(new Request(ATTACH, silo, hub)).amount());
        }
        var member = routes().members(hub, SILO).getFirst();
        var old = routes().membership(member);
        confirm(new Request(ATTACH, member, hub));
        assertEquals(old, routes().membership(member));
        assertEquals(8, routes().members(hub, COLLECTOR).size());
        assertEquals(8, routes().members(hub, SILO).size());
        f.offline.add(member);
        var ninth = f.place(SILO, 9, -1);
        assertEquals("slots_full", f.settings.preview(routes(), new Request(ATTACH, ninth, hub)).problem());
        var leaving = f.settings.preview(routes(), new Request(LEAVE, member, hub));
        assertEquals(1, await(f.settings.confirm(hub, f.actor, UUID.randomUUID(), leaving)).amount());
        assertEquals(1, confirm(new Request(ATTACH, ninth, hub)).amount());
        assertEquals(8, routes().members(hub, SILO).size());
    }

    @Test
    void neverStealsOrSilentlyReconnectsAndRejectsStalePreview() throws Exception {
        var second = f.place(HUB, 5, 0);
        var silo = f.place(SILO, 2, 0);
        var collector = f.place(COLLECTOR, 1, 0);
        var plot = f.place(PLANTER, 1, 10);
        var proposed = new Request(LOCAL, collector, silo).choose(Set.of(plot));
        var preview = f.settings.preview(routes(), proposed);
        f.product(plot, f.ear, 7);
        assertEquals(0, await(f.settings.confirm(collector, f.actor, UUID.randomUUID(), preview)).amount());
        assertEquals(Collector.EMPTY, routes().collector(collector));
        assertEquals(1, confirm(proposed).amount());
        var other = f.place(COLLECTOR, 3, 0);
        assertEquals("assigned", f.settings.preview(routes(),
                new Request(LOCAL, other, silo).choose(Set.of(plot))).problem());
        assertEquals(1, confirm(new Request(ATTACH, silo, hub)).amount());
        var membership = routes().membership(silo);
        assertEquals("other", f.settings.preview(routes(), new Request(ATTACH, silo, second)).problem());
        var access = new SiloAccess.Access(second, silo, membership);
        assertFalse(f.access.allowed(access));
        assertEquals(1, confirm(new Request(ROUTE, hub, silo)).amount());
        var assignment = routes().hub(hub).fallback();
        assertEquals(silo, routes().selected(hub, assignment));
        assertEquals(1, confirm(new Request(LEAVE, silo, hub)).amount());
        assertEquals(1, confirm(new Request(ATTACH, silo, hub)).amount());
        assertNull(routes().selected(hub, assignment));
        assertFalse(f.access.allowed(new SiloAccess.Access(hub, silo, membership)));
        assertEquals(silo, routes().path(f, plot, PlanterProduct.EAR, null).silo());
        assertEquals(1, confirm(new Request(BIND, plot, null)).amount());
        assertEquals(Binding.MANUAL, routes().binding(plot));
    }

    @Test
    void leavingOnlyAffectsCurrentRoutesAndNeverStopsAdjacentSingleCollectors() throws Exception {
        var linked = f.place(SILO, 4, 1);
        var spare = f.place(SILO, 5, 1);
        var local = f.place(COLLECTOR, 4, 2);
        var network = f.place(COLLECTOR, -2, 0);
        var plot = f.place(PLANTER, -3, 0);
        assertEquals(1, confirm(new Request(ATTACH, linked, hub)).amount());
        assertEquals(1, confirm(new Request(ATTACH, spare, hub)).amount());
        assertEquals(1, confirm(new Request(LOCAL, local, linked)).amount());
        assertEquals(1, confirm(new Request(ATTACH, network, hub).choose(Set.of(plot))).amount());
        var leaving = new Request(LEAVE, linked, hub);
        assertEquals(Set.of(hub, linked), f.settings.preview(routes(), leaving).affected().keySet());
        assertEquals(1, confirm(new Request(ROUTE, hub, linked)).amount());
        assertEquals(Set.of(hub, linked, network, plot), f.settings.preview(routes(), leaving).affected().keySet());
        for (var kind : PlanterProduct.values()) {
            assertEquals(1, confirm(new Request(ROUTE, hub, spare, null, Set.of(), kind, false)).amount());
        }
        assertEquals(Set.of(hub, linked), f.settings.preview(routes(), leaving).affected().keySet());
        assertEquals(Set.of(hub, linked, local), f.settings.preview(routes(),
                new Request(DISMANTLE, linked, null)).affected().keySet());
        assertEquals(List.of(local), routes().feeding(linked));
        assertEquals(1, confirm(leaving).amount());
        assertEquals(List.of(local), routes().feeding(linked));
        assertEquals(spare, routes().path(f, plot, PlanterProduct.EAR, null).silo());
    }

    @Test
    void overlappingCollectorsUseDistanceAndOnlyActualRemovalAllowsSameDestinationHandover() throws Exception {
        var left = f.place(COLLECTOR, -1, 1);
        var right = f.place(COLLECTOR, 1, 1);
        var plot = f.place(PLANTER, 0, 9);
        var bucket = new ContainerSeal.Ref(new FoliaBlockPosition(f.world, 0, 65, 1),
                Material.BARREL, UUID.randomUUID());
        f.route(left, new Collector(null, null, bucket, false));
        f.route(right, new Collector(null, null, bucket, false));
        assertEquals(left, routes().successor(plot, null, null, f.containers::problem));
        f.route(plot, new Binding(left));
        var near = f.place(COLLECTOR, 0, 8);
        f.route(near, new Collector(hub.instanceId(), null, null, false));
        assertNull(routes().successor(plot, null, null, f.containers::problem));
        f.offline.add(left);
        assertEquals("unloaded", routes().path(f, plot, PlanterProduct.EAR, null).reason());
        assertEquals(left.instanceId(), routes().binding(plot).collector());
        f.offline.clear();
        assertFalse(f.settings.removable(left));
        assertEquals(1, confirm(new Request(DISMANTLE, left, null)).amount());
        assertTrue(f.settings.removable(left));
        await(f.submit(left, WorkshopRequest.of(UUID.randomUUID(), "remove"), edit -> {
            f.settings.removing(left, edit);
            return completedFuture(1);
        }));
        assertEquals(right.instanceId(), routes().binding(plot).collector());
    }

    @Test
    void handoverRequiresThePreviewedSuccessorThroughActualDismantling() throws Exception {
        var first = f.place(COLLECTOR, 1, 1);
        var other = f.place(COLLECTOR, 3, 1);
        var plot = f.place(PLANTER, 2, 4);
        assertEquals(1, confirm(new Request(ATTACH, first, hub).choose(Set.of(plot))).amount());
        var dismantle = new Request(DISMANTLE, first, null);
        var beforeJoining = f.settings.preview(routes(), dismantle);
        assertEquals(1, confirm(new Request(ATTACH, other, hub)).amount());
        assertEquals(0, await(f.settings.confirm(first, f.actor, UUID.randomUUID(), beforeJoining)).amount());
        assertFalse(f.settings.removable(first));

        assertEquals(1, confirm(dismantle).amount());
        assertTrue(f.settings.removable(first));
        assertEquals(1, confirm(new Request(LEAVE, other, hub)).amount());
        assertFalse(f.settings.removable(first));
        assertEquals(first.instanceId(), routes().binding(plot).collector());
    }

    @Test
    void replayingADismantleReceiptDoesNotRestoreThePreviousRunsPermission() throws Exception {
        var collector = f.place(COLLECTOR, 1, 1);
        assertEquals(1, confirm(new Request(ATTACH, collector, hub)).amount());
        var workshop = mock(IWorkshop.class, delegatesTo(f));
        var settings = new LogisticsSettings(workshop, f.containers, f.execution, f.items);
        var preview = settings.preview(routes(), new Request(DISMANTLE, collector, null));
        var opId = UUID.randomUUID();
        var receipt = await(settings.confirm(collector, f.actor, opId, preview));
        assertEquals(Transfer.Status.COMMITTED, receipt.status());
        assertTrue(settings.removable(collector));
        settings.clear();
        doReturn(completedFuture(receipt)).when(workshop).submit(eq(collector), eq(f.actor), any(), any());
        assertEquals(receipt, await(settings.confirm(collector, f.actor, opId, preview)));
        assertFalse(settings.removable(collector));
        var captured = ArgumentCaptor.forClass(WorkshopRequest.class);
        verify(workshop, times(2)).submit(eq(collector), eq(f.actor), captured.capture(), any());
        assertEquals(opId, captured.getValue().opId());
        assertEquals(captured.getAllValues().getFirst(), captured.getValue());
    }

    @Test
    void queuedRetirementAfterRestartUsesOnlyTheApprovedSuccessor() throws Exception {
        var first = f.place(COLLECTOR, 1, 1);
        var approved = f.place(COLLECTOR, 3, 1);
        var joining = f.place(COLLECTOR, 2, 3);
        var plot = f.place(PLANTER, 2, 4);
        assertEquals(1, confirm(new Request(ATTACH, first, hub).choose(Set.of(plot))).amount());
        assertEquals(1, confirm(new Request(ATTACH, approved, hub)).amount());
        var later = new Request(ATTACH, joining, hub);
        var joiningView = f.settings.preview(routes(), later);
        assertFalse(joiningView.affected().containsKey(first));
        assertEquals(1, confirm(new Request(DISMANTLE, first, null)).amount());
        assertTrue(f.settings.removable(first));

        // 已准入的另一笔接入先发布，回收排在它后面，中间停服使内存中的确认失效。
        assertEquals(1, await(f.settings.confirm(joining, f.actor, UUID.randomUUID(), joiningView)).amount());
        f.settings.clear();
        var mapper = JsonMapper.builder().build();
        var records = new LogisticsRecords();
        f.data.get(first).replaceAll((key, value) -> mapper.readValue(mapper.writeValueAsBytes(value),
                records.fields(first.type()).get(key).type()));
        await(f.submit(first, WorkshopRequest.of(UUID.randomUUID(), "remove"), edit -> {
            f.settings.removing(first, edit);
            return completedFuture(1);
        }));
        assertEquals(approved.instanceId(), routes().binding(plot).collector());
    }

    @Test
    void noUnauthorizedBindingAndDismantlingHubPreservesLinkedStocksAndPlanters() throws Exception {
        var plot = f.place(PLANTER, -3, -3);
        var collector = f.place(COLLECTOR, -2, -3);
        var silo = f.place(SILO, 2, 4);
        var foreign = f.register(new MachineRef(new FoliaBlockPosition(f.world, -2, 65, 0),
                PLANTER, UUID.randomUUID(), UUID.randomUUID()));
        var denied = new Request(ATTACH, collector, hub).choose(Set.of(foreign));
        assertEquals("denied", f.settings.preview(routes(), denied).problem());
        assertTrue(f.settings.preview(routes(), denied).affected().isEmpty());
        assertEquals(1, confirm(new Request(ATTACH, collector, hub).choose(Set.of(plot))).amount());
        assertEquals(1, confirm(new Request(ATTACH, silo, hub)).amount());
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 20, null));
        assertFalse(f.settings.removable(silo));
        assertEquals(0, confirm(new Request(ROUTE, hub, silo, null, Set.of(), PlanterProduct.WHEAT, false)).amount());
        f.offline.add(collector);
        await(f.submit(hub, WorkshopRequest.of(UUID.randomUUID(), "remove"), edit -> {
            f.settings.removing(hub, edit);
            return completedFuture(1);
        }));
        assertEquals(20, f.settings.stock(silo).amount());
        assertEquals(Membership.NONE, routes().membership(silo));
        assertEquals(Collector.DETACHED, routes().collector(collector));
        assertEquals(collector.instanceId(), routes().binding(plot).collector());
    }

    @Test
    void confirmsOnlyThePreviewedHubRouteAndSkipsRemovedLocalTargets() throws Exception {
        var collector = f.place(COLLECTOR, 1, 0);
        var planter = f.place(PLANTER, 1, 1);
        var local = f.place(COLLECTOR, 2, 2);
        var first = f.place(SILO, 0, 2);
        var replacement = f.place(SILO, 4, 2);
        f.route(local, new Collector(null, UUID.randomUUID(), null, false));
        confirm(new Request(ATTACH, collector, hub));
        confirm(new Request(ATTACH, first, hub));
        confirm(new Request(ATTACH, replacement, hub));
        confirm(new Request(ROUTE, hub, first));
        assertEquals(collector, routes().successor(planter, null, null, f.containers::problem));
        var old = f.settings.preview(routes(), new Request(BIND, planter, collector));
        confirm(new Request(ROUTE, hub, replacement));
        assertEquals(0, await(f.settings.confirm(planter, f.actor, UUID.randomUUID(), old)).amount());
        assertEquals(Binding.NEW, routes().binding(planter));
    }

    @Test
    void stockMustBalanceTheOriginalPlayerPlanWithoutMovingTheCollectorCursor() {
        var records = new LogisticsRecords();
        var player = "player:" + f.owner;
        var debit = new Transfer.Plan(player, List.of(new Transfer.Slot(5, f.ear, 3, null, 0)), 3);
        var credit = new Transfer.Plan(player, List.of(new Transfer.Slot(1, f.ear, 62, f.ear, 64),
                new Transfer.Slot(7, null, 0, f.ear, 1)), 3);
        var stock = new SiloStock(f.ear, 3, null);
        var empty = stock.withdrawn(3);
        var silo = UUID.randomUUID();
        var deposit = WorkshopRequest.of(UUID.randomUUID(), "silo.deposit", silo.toString(), "", "",
                "false", "5", "3", "0", "1", f.ear.encoded(), "64");
        var withdraw = WorkshopRequest.of(UUID.randomUUID(), "silo.withdraw", silo.toString(),
                hub.instanceId().toString(), UUID.randomUUID().toString(), "false", "", "", "0",
                "1", f.ear.encoded(), "64");
        assertTrue(records.matchesSource(hub.instanceId(), silo, 9, withdraw));
        assertFalse(records.matchesSource(hub.instanceId(), UUID.randomUUID(), 9, withdraw));
        assertFalse(records.matchesSource(UUID.randomUUID(), silo, 9, withdraw));
        assertTrue(records.matchesTransfer(SiloStock.KEY, null, stock, debit, deposit));
        assertTrue(records.matchesTransfer(SiloStock.KEY, empty, stock, debit, deposit));
        assertTrue(records.matchesTransfer(SiloStock.KEY, stock, empty, credit, withdraw));
        assertFalse(records.matchesTransfer(SiloStock.KEY, stock, empty, debit, deposit));
        assertFalse(records.matchesTransfer(SiloStock.KEY, stock, stock.withdrawn(2), credit, withdraw));
        assertFalse(records.matchesTransfer(SiloStock.KEY, stock, SiloStock.EMPTY, credit, withdraw));
        assertFalse(records.matchesTransfer(SiloStock.KEY, null, new SiloStock(f.renamed, 3, null), debit, deposit));
        assertFalse(records.matchesTransfer(SiloStock.KEY, empty, empty.received(f.ear, 3, hub), debit, deposit));
        assertFalse(records.matchesTransfer(KEY, empty, stock, debit, deposit));
        var previous = new SiloStock(f.renamed, 0, null);
        var confirm = WorkshopRequest.of(UUID.randomUUID(), "silo.change_kind", silo.toString(), "", "",
                "true", "5", "3", "7", "1", f.ear.encoded(), "64");
        assertTrue(records.matchesSource(silo, silo, 7, confirm));
        assertFalse(records.matchesSource(silo, silo, 8, confirm));
        assertFalse(records.matchesSource(hub.instanceId(), silo, 7, confirm));
        assertFalse(records.matchesTransfer(SiloStock.KEY, previous, stock, debit, confirm));
        var change = new Transfer.Plan(player, List.of(new Transfer.Slot(5, f.ear, 3, f.ear, 2)), 1);
        assertFalse(records.matchesTransfer(SiloStock.KEY, previous, stock.withdrawn(2), change, deposit));
        assertTrue(records.matchesTransfer(SiloStock.KEY, previous, stock.withdrawn(2), change, confirm));

        var anotherSlot = new Transfer.Plan(player, List.of(new Transfer.Slot(4, f.ear, 3, null, 0)), 3);
        var anotherCount = new Transfer.Plan(player, List.of(new Transfer.Slot(5, f.ear, 4, f.ear, 1)), 3);
        assertFalse(records.matchesTransfer(SiloStock.KEY, empty, stock, anotherSlot, deposit));
        assertFalse(records.matchesTransfer(SiloStock.KEY, empty, stock, anotherCount, deposit));
        var one = WorkshopRequest.of(UUID.randomUUID(), "silo.withdraw", silo.toString(), "", "",
                "true", "", "", "0", "1", f.ear.encoded(), "64");
        assertFalse(records.matchesTransfer(SiloStock.KEY, stock, empty, credit, one));
        var wrongAction = new WorkshopRequest(withdraw.opId(), "silo.deposit", withdraw.arguments());
        assertFalse(records.matchesTransfer(SiloStock.KEY, stock, empty, credit, wrongAction));
        var ample = new SiloStock(f.ear, 128, null);
        for (int amount : List.of(64, 65)) {
            var split = new Transfer.Plan(player, List.of(new Transfer.Slot(0, null, 0, f.ear, 63),
                    new Transfer.Slot(1, null, 0, f.ear, amount - 63)), amount);
            assertEquals(amount == 64, records.matchesTransfer(SiloStock.KEY, ample, ample.withdrawn(amount),
                    split, withdraw));
        }
    }

    @Test
    void restoresOnlyDeclaredRecordsAndRetainsTargetIdentityAcrossReload() {
        var records = new LogisticsRecords();
        var mapper = JsonMapper.builder().build();
        var choice = new Selection(UUID.randomUUID(), UUID.randomUUID());
        var target = new ContainerSeal.Ref(new FoliaBlockPosition(f.world, -1, 65, 0),
                Material.CHEST, UUID.randomUUID());
        var old = mapper.writeValueAsString(Map.of("automatic", true, "fallback", choice,
                "products", Map.of("EAR", choice, "WHEAT", choice, "DANDELION", choice)));
        var restored = mapper.readValue(old, Hub.class);
        assertEquals(Map.of(PlanterProduct.EAR, choice, PlanterProduct.WHEAT, choice, PlanterProduct.DANDELION, choice),
                restored.products());
        assertEquals(choice, restored.route(PlanterProduct.GEL_BEAD));
        var values = Map.of(HUB, restored.assign(PlanterProduct.GEL_BEAD, choice)
                        .assign(PlanterProduct.SPIDER_ORCHID, new Selection(UUID.randomUUID(), UUID.randomUUID())),
                SILO, new Membership(hub.instanceId(), choice.ticket()), PLANTER, Binding.MANUAL,
                COLLECTOR, new Collector(null, null, target, false));
        values.forEach((key, value) -> assertEquals(value, mapper.readValue(mapper.writeValueAsBytes(value),
                records.fields(key).get(KEY).type())));
        assertEquals(SiloStock.class, records.fields(SILO).get(SiloStock.KEY).type());
        assertNull(records.fields(PLANTER).get("growth"));
        assertNull(records.fields(HUB).get(SiloStock.KEY));
        assertThrows(IllegalArgumentException.class, () -> new SiloStock(null, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new SiloStock(f.small, 1025, null));
        assertThrows(IllegalArgumentException.class, () -> new Collector(hub.instanceId(), null, target, false));
    }
}
