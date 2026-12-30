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
import org.zexnocs.teaneko.mc.feature.workshop.api.PlanterTier;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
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
 * 经关系预览和正式确认入口覆盖多网、分类名额与离线占位、加工机收货与补料冲突、拆除接替及旧页面失效。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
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
        var corner = at(PlanterTier.AUTO.key(), 28, 12, 4);
        var near = at(PlanterTier.POWERED.key(), 5, 4, 28);
        var basic = at(PlanterTier.BASIC.key(), 16, 10, 18);
        at(PlanterTier.POWERED.key(), 29, 8, 16);
        at(PlanterTier.AUTO.key(), 16, 13, 16);
        f.register(new MachineRef(corner.position(), PlanterTier.BASIC.key(), UUID.randomUUID(), UUID.randomUUID()));
        f.register(new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 16, 65, 16),
                COLLECTOR, UUID.randomUUID(), f.owner));
        var routes = routes();
        assertEquals(List.of(collector), routes.nearby(hub, COLLECTOR));
        assertEquals(List.of(silo), routes.nearby(hub, SILO));
        assertEquals(List.of(near, basic, corner), routes.nearbyPlanters(collector));
        assertEquals(List.of(collector), routes.nearby(near, COLLECTOR));
        var wrongTier = new MachineRef(corner.position(), PlanterTier.BASIC.key(), corner.instanceId(), f.owner);
        assertThrows(IllegalArgumentException.class, () -> routes.quote(f, f.items, wrongTier, null, null));
        assertEquals("out_of_range", f.settings.preview(routes, new Request(ATTACH, far, hub)).problem());
        assertEquals("out_of_range", f.settings.preview(routes, new Request(ATTACH, high, hub)).problem());
        assertFalse(touches(collector, corner.position()));
    }

    @Test
    void pausedCollectionStillBlocksRedirectAndKindChangeUntilSourceIsDismantled() throws Exception {
        var collector = f.place(COLLECTOR, 1, 0);
        var silo = f.place(SILO, 2, 0);
        var other = f.place(SILO, 1, 1);
        var source = at(new NamespacedKey("teaneko", "extractor"), 13, 4, -12);
        assertEquals(1, confirm(new Request(LOCAL, collector, silo)).amount());
        var redirect = new Request(LOCAL, collector, other);
        var old = f.settings.preview(routes(), redirect);
        var permit = new Permit(UUID.randomUUID(), new Route(source, collector, silo, f.wheat), false);
        var mapper = JsonMapper.builder().build();
        var type = new LogisticsRecords().fields(COLLECTOR).get(CollectionPermits.KEY).type();
        var saved = routes().permits(collector).with(permit);
        f.data.get(collector).put(CollectionPermits.KEY, mapper.readValue(mapper.writeValueAsBytes(saved), type));
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.wheat, 0, null));
        f.offline.add(source);
        var current = routes();
        assertEquals(List.of(permit), current.collections(silo));
        assertTrue(current.unique(permit));
        assertTrue(current.connected(permit.route()));
        assertTrue(current.sources(collector).isEmpty());
        assertEquals("collection_bound", f.settings.preview(current, new Request(ATTACH, collector, hub)).problem());
        assertEquals(0, await(f.settings.confirm(collector, f.actor, UUID.randomUUID(), old)).amount());
        assertEquals(silo.instanceId(), routes().collector(collector).silo());
        assertEquals(1, confirm(new Request(ATTACH, silo, hub)).amount());

        f.offline.add(collector);
        f.offline.remove(source);
        var access = new SiloAccess.Access(silo, silo, routes().membership(silo));
        var slot = new SiloAccess.Slot(0, f.ear, 1, 0, 0);
        f.carried = 1;
        var item = f.stack(1, 1);
        when(f.inventory.getItem(0)).thenReturn(item);
        long revision = f.revision(silo);
        var blocked = await(f.access.deposit(access, f.actor, UUID.randomUUID(), slot, true, true, revision));
        assertEquals(0, blocked.amount());
        assertEquals(1, f.carried);
        await(f.submit(source, WorkshopRequest.of(UUID.randomUUID(), "remove"), edit -> {
            f.settings.removing(source, edit);
            return completedFuture(1);
        }));
        f.data.remove(source);
        var replacement = at(source.type(), 13, 4, -12);
        assertFalse(routes().occupied(collector));
        assertTrue(routes().collections(replacement).isEmpty());
        var changed = await(f.access.deposit(access, f.actor, UUID.randomUUID(), slot, true, true, revision));
        assertEquals(1, changed.amount());
        assertEquals(f.ear, f.settings.stock(silo).sample());
    }

    @Test
    void legacyNetworkCannotCollectThroughAnOutletButItsOwnerCanRevokeAnUnreadableSample() throws Exception {
        var source = f.place(new NamespacedKey("teaneko", "grinder"), 1, 3);
        var collector = f.place(COLLECTOR, 1, 0);
        var silo = f.place(SILO, 2, 0);
        assertEquals(1, confirm(new Request(ATTACH, silo, hub)).amount());
        assertEquals(1, confirm(new Request(LOCAL, collector, silo)).amount());
        var route = new Route(source, collector, silo, new StackSample(1, "!", 64));
        var permit = new Permit(UUID.randomUUID(), route, true);
        f.data.get(collector).put(CollectionPermits.KEY, CollectionPermits.EMPTY.with(permit));
        assertTrue(await(f.round.collect(source, f.actor, UUID.randomUUID(), hub)).isEmpty());
        assertTrue(routes().members(hub, source.type()).isEmpty());

        f.offline.add(collector);
        var local = new LocalCollection(f, f.execution, f.round);
        try {
            var pause = local.preview(silo, route, LocalCollection.Action.PAUSE);
            assertEquals(1, await(local.confirm(pause, f.actor)).amount());
            assertFalse(routes().collections(source).getFirst().enabled());
            var revoke = local.preview(source, route, LocalCollection.Action.REVOKE);
            assertEquals(1, await(local.confirm(revoke, f.actor)).amount());
            assertFalse(routes().occupied(silo));
        } finally {
            local.close();
        }
    }

    @Test
    void competingCollectorsCannotClaimTheSameOutletAndSiloRemovalClearsBoth() throws Exception {
        var silo = f.place(SILO, 2, 0);
        var first = f.place(COLLECTOR, 1, 0);
        var second = f.place(COLLECTOR, 3, 0);
        var source = f.place(new NamespacedKey("teaneko", "extractor"), 1, 3);
        for (var collector : List.of(first, second)) {
            f.route(collector, new Collector(null, silo.instanceId(), null, false));
            var permit = new Permit(UUID.randomUUID(), new Route(source, collector, silo, f.wheat), true);
            f.data.get(collector).put(CollectionPermits.KEY, CollectionPermits.EMPTY.with(permit));
        }
        f.offline.add(second);
        var current = routes();
        assertEquals(2, current.collections(source).size());
        assertTrue(current.collections(source).stream().noneMatch(current::unique));
        assertTrue(f.settings.preview(current, new Request(DISMANTLE, silo, null)).affected().containsKey(source));
        await(f.submit(silo, WorkshopRequest.of(UUID.randomUUID(), "remove"), edit -> {
            f.settings.removing(silo, edit);
            return completedFuture(1);
        }));
        assertFalse(routes().occupied(source));
        assertTrue(routes().collections(silo).isEmpty());
    }

    @Test
    void inletAndOutletAreIndependentButTwoClaimantsOnOneOutletStopBoth() throws Exception {
        var grinder = new NamespacedKey("teaneko", "grinder");
        var silo = f.place(SILO, 1, 1);
        var first = f.place(TRANSPORTER, 2, 1);
        var middle = f.place(grinder, 3, 1);
        var second = f.place(TRANSPORTER, 4, 1);
        var target = f.place(grinder, 5, 1);
        var cobble = StackSample.of(f.stack(14, 1));
        var gravel = StackSample.of(f.stack(11, 1));
        var feed = new SupplyPermit(UUID.randomUUID(), new SupplyRoute(silo, first, middle, cobble,
                new NamespacedKey("teaneko", "grinder/cobblestone"), 8, 0), false);
        var direct = new SupplyPermit(UUID.randomUUID(), new SupplyRoute(middle, second, target, gravel,
                new NamespacedKey("teaneko", "grinder/gravel"), 6, 2), true);
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(cobble, 8, null));
        assertTrue(routes().free(feed.route()));
        var mapper = JsonMapper.builder().build();
        var field = new LogisticsRecords().fields(TRANSPORTER).get(SupplySetting.KEY);
        f.data.get(first).put(SupplySetting.KEY, mapper.readValue(
                mapper.writeValueAsBytes(SupplySetting.of(feed)), field.type()));
        f.offline.add(first);
        var one = routes();
        assertEquals(List.of(feed), one.supplies(middle));
        assertFalse(one.occupied(middle));
        assertTrue(one.free(direct.route()));
        f.data.get(second).put(SupplySetting.KEY, SupplySetting.of(direct));
        var both = routes();
        assertTrue(both.unique(feed));
        assertTrue(both.unique(direct));
        assertTrue(both.occupied(middle));
        assertFalse(f.settings.removable(second));
        assertEquals(1, confirm(new Request(DISMANTLE, second, null)).amount());
        assertTrue(f.settings.removable(second));

        var collector = f.place(COLLECTOR, 3, 2);
        var destination = f.place(SILO, 3, 3);
        f.route(collector, new Collector(null, destination.instanceId(), null, false));
        var collect = new Permit(UUID.randomUUID(), new Route(middle, collector, destination, gravel), true);
        f.data.get(collector).put(CollectionPermits.KEY, CollectionPermits.EMPTY.with(collect));
        var conflict = routes();
        assertFalse(conflict.unique(direct));
        assertFalse(conflict.unique(collect));
        assertTrue(conflict.unique(feed));
        await(f.submit(middle, WorkshopRequest.of(UUID.randomUUID(), "remove"), edit -> {
            f.settings.removing(middle, edit);
            return completedFuture(1);
        }));
        f.data.remove(middle);
        var replacement = f.place(grinder, 3, 1);
        var after = routes();
        assertFalse(after.occupied(first));
        assertFalse(after.occupied(second));
        assertFalse(after.occupied(collector));
        assertFalse(after.connected(feed.route()));
        assertTrue(after.supplies(replacement).isEmpty());
    }

    @Test
    void onlyTheOppositeFaceCanFeedAndAStaleClaimStillOccupiesTheInlet() {
        var grinder = new NamespacedKey("teaneko", "grinder");
        var silo = f.place(SILO, 0, 1);
        var one = f.place(TRANSPORTER, 1, 1);
        var target = f.place(grinder, 2, 1);
        var side = f.place(grinder, 1, 2);
        at(grinder, 1, 1, 1);
        var other = f.place(TRANSPORTER, 3, 1);
        var source = f.place(SILO, 4, 1);
        var gravel = StackSample.of(f.stack(11, 1));
        var recipe = new NamespacedKey("teaneko", "grinder/gravel");
        var current = routes();
        assertEquals(Set.of(target, side), Set.copyOf(current.adjacentProcessors(one)));
        assertEquals(silo, current.behind(one, target));
        assertNull(current.behind(one, side));
        assertFalse(current.connected(new SupplyRoute(silo, one, side, gravel, recipe, 6, 0)));
        var route = new SupplyRoute(silo, one, target, gravel, recipe, 6, 0);
        var stale = new SupplyPermit(UUID.randomUUID(), new SupplyRoute(source, other, target, gravel,
                recipe, 6, 0), false);
        f.data.get(other).put(SupplySetting.KEY, SupplySetting.of(stale));
        f.data.remove(source);
        f.place(SILO, 4, 1);
        assertFalse(routes().free(route));
        var duplicate = new SupplyPermit(UUID.randomUUID(), route, true);
        f.data.get(one).put(SupplySetting.KEY, SupplySetting.of(duplicate));
        assertFalse(routes().unique(duplicate));
    }

    @Test
    void sharedSiloCanFeedTwoMachinesButRetypingRequiresBothRevocationsAndZeroReserve() throws Exception {
        var grinder = new NamespacedKey("teaneko", "grinder");
        var silo = f.place(SILO, 0, 1);
        var gravel = StackSample.of(f.stack(11, 1));
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(gravel, 0, null));
        for (int direction : List.of(-1, 1)) {
            var transporter = f.place(TRANSPORTER, direction, 1);
            var target = f.place(grinder, 2 * direction, 1);
            var route = new SupplyRoute(silo, transporter, target, gravel,
                    new NamespacedKey("teaneko", "grinder/gravel"), 6, 0);
            assertTrue(routes().free(route));
            f.data.get(transporter).put(SupplySetting.KEY,
                    SupplySetting.of(new SupplyPermit(UUID.randomUUID(), route, false)));
            f.offline.add(transporter);
        }
        var current = routes();
        assertEquals(2, current.supplies(silo).size());
        assertTrue(current.supplies(silo).stream().allMatch(current::unique));
        var dismantle = f.settings.preview(current, new Request(DISMANTLE, silo, null));
        assertEquals(5, dismantle.affected().size());
        var access = new SiloAccess.Access(silo, silo, Membership.NONE);
        var slot = new SiloAccess.Slot(0, f.ear, 1, 0, 0);
        f.carried = 1;
        var item = f.stack(1, 1);
        when(f.inventory.getItem(0)).thenReturn(item);
        long revision = f.revision(silo);
        var bound = await(f.access.deposit(access, f.actor, UUID.randomUUID(), slot, true, true, revision));
        assertEquals(0, bound.amount());
        for (var permit : current.supplies(silo)) {
            f.data.get(permit.route().transporter()).put(SupplySetting.KEY, SupplySetting.EMPTY);
        }
        f.data.get(silo).put(Reserve.KEY, new Reserve(1, 2));
        var reserved = await(f.access.deposit(access, f.actor, UUID.randomUUID(), slot, true, true, revision));
        assertEquals(0, reserved.amount());
        assertEquals(1, f.carried);
        f.data.get(silo).put(Reserve.KEY, Reserve.EMPTY);
        var changed = await(f.access.deposit(access, f.actor, UUID.randomUUID(), slot, true, true, revision));
        assertEquals(1, changed.amount());
        assertEquals(f.ear, f.settings.stock(silo).sample());
    }

    /** 按各机器声明的字段类型回读物流记录，重新构造同主关系视图。 */
    private NetworkRoutes reloadNetwork() {
        f.settings.clear();
        var mapper = JsonMapper.builder().build();
        var records = new LogisticsRecords();
        f.data.forEach((machine, fields) -> fields.replaceAll((key, value) ->
                mapper.readValue(mapper.writeValueAsBytes(value), records.fields(machine.type()).get(key).type())));
        return routes();
    }

    @Test
    void reloadedNetworkAdmitsOnlyOneNinthSiloAndKeepsEightCollectorPlaces() throws Exception {
        for (int i = 1; i <= 8; i++) {
            var collector = f.place(COLLECTOR, i, 1);
            var silo = f.place(SILO, i, -1);
            assertEquals(1, confirm(new Request(ATTACH, collector, hub)).amount());
            assertEquals(1, confirm(new Request(ATTACH, silo, hub)).amount());
        }
        var ninth = f.place(SILO, 9, -1);
        var tenth = f.place(SILO, 10, -1);
        var extra = new Request(ATTACH, f.place(COLLECTOR, 9, 1), hub);
        var restored = reloadNetwork();
        assertEquals(8, restored.members(hub, SILO).size());
        assertEquals(8, restored.members(hub, COLLECTOR).size());
        assertEquals(Transfer.Status.REJECTED, confirm(extra).status());

        // 两仓同时看到最后一个名额。让第九仓在第十仓复核前先提交。
        var winner = f.settings.preview(restored, new Request(ATTACH, ninth, hub));
        var contender = f.settings.preview(restored, new Request(ATTACH, tenth, hub));
        assertNull(contender.problem());
        f.beforeSubmit = () -> assertDoesNotThrow(() -> {
            assertEquals(1, await(f.settings.confirm(ninth, f.actor, UUID.randomUUID(), winner)).amount());
        });
        assertEquals(Transfer.Status.REJECTED,
                await(f.settings.confirm(tenth, f.actor, UUID.randomUUID(), contender)).status());
        var ticket = routes().membership(ninth);
        var full = reloadNetwork();
        assertEquals(9, full.members(hub, SILO).size());
        assertEquals(ninth, full.members(hub, SILO).getLast());
        assertEquals(Membership.NONE, full.membership(tenth));
        assertEquals(1, confirm(winner.request()).amount());
        assertEquals(ticket, routes().membership(ninth));

        f.offline.add(ninth);
        f.offline.add(full.members(hub, COLLECTOR).getFirst());
        assertEquals("slots_full", f.settings.preview(routes(), contender.request()).problem());
        assertEquals("slots_full", f.settings.preview(routes(), extra).problem());
        var leaving = f.settings.preview(routes(), new Request(LEAVE, ninth, hub));
        assertEquals(1, await(f.settings.confirm(hub, f.actor, UUID.randomUUID(), leaving)).amount());
        assertEquals(1, confirm(contender.request()).amount());
        assertEquals(Membership.NONE, routes().membership(ninth));
        assertEquals(9, routes().members(hub, SILO).size());
        assertEquals(8, routes().members(hub, COLLECTOR).size());
    }

    @Test
    void neverStealsOrSilentlyReconnectsAndRejectsStalePreview() throws Exception {
        var second = f.place(HUB, 5, 0);
        var silo = f.place(SILO, 2, 0);
        var collector = f.place(COLLECTOR, 1, 0);
        var plot = f.place(PlanterTier.POWERED.key(), 1, 10);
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
        var plot = f.place(PlanterTier.BASIC.key(), -3, 0);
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
        var plot = f.place(PlanterTier.POWERED.key(), 0, 9);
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
        var plot = f.place(PlanterTier.BASIC.key(), 2, 4);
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
        var plot = f.place(PlanterTier.AUTO.key(), 2, 4);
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
        var plot = f.place(PlanterTier.AUTO.key(), -3, -3);
        var collector = f.place(COLLECTOR, -2, -3);
        var silo = f.place(SILO, 2, 4);
        var foreign = f.register(new MachineRef(new FoliaBlockPosition(f.world, -2, 65, 0),
                PlanterTier.POWERED.key(), UUID.randomUUID(), UUID.randomUUID()));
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
        var planter = f.place(PlanterTier.POWERED.key(), 1, 1);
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
                SILO, new Membership(hub.instanceId(), choice.ticket()), PlanterTier.BASIC.key(), Binding.MANUAL,
                PlanterTier.POWERED.key(), new Binding(UUID.randomUUID(), false, false),
                PlanterTier.AUTO.key(), Binding.AVAILABLE,
                COLLECTOR, new Collector(null, null, target, false));
        values.forEach((key, value) -> assertEquals(value, mapper.readValue(mapper.writeValueAsBytes(value),
                records.fields(key).get(KEY).type())));
        assertEquals(SiloStock.class, records.fields(SILO).get(SiloStock.KEY).type());
        assertNull(records.fields(PlanterTier.BASIC.key()).get("growth"));
        assertNull(records.fields(HUB).get(SiloStock.KEY));
        assertThrows(IllegalArgumentException.class, () -> new SiloStock(null, 1, null));
        assertThrows(IllegalArgumentException.class, () -> new SiloStock(f.small, 1025, null));
        assertThrows(IllegalArgumentException.class, () -> new Collector(hub.instanceId(), null, target, false));
    }
}
