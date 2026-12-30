package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Membership;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyPermit;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplyRoute;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.SupplySetting;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingInput;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingProduct;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change.UPDATED;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.WorkshopFixture.await;

/**
 * 从转运器现场预览、本人确认到实际两端记账。用排队前的另一笔真实提交控制同主先后次序。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.11.0
 * @version MC-1.14.0
 */
class LocalSupplyTest {
    private static final NamespacedKey GRINDER = new NamespacedKey("teaneko", "grinder");
    private static final NamespacedKey EXTRACTOR = new NamespacedKey("teaneko", "extractor");
    private final WorkshopFixture f = new WorkshopFixture();
    private final ProcessingInput input = new ProcessingInput(f, f.items);
    private final LocalSupply lines = new LocalSupply(f, f.execution, input, ref -> {});
    private final MachineRef belt = f.place(TRANSPORTER, 1, 0);
    private final StackSample gravel = StackSample.of(f.stack(11, 1));

    @AfterEach
    void close() {
        lines.close();
        f.close();
    }

    /** 旧入线未停时禁止切换。改湿剥后保留原许可的撤权入口，但旧预览和恢复均不能启动送料。 */
    @Test
    void wetExtractorExcludesFeedUntilReturnToDryAndKeepsRevocation() throws Exception {
        var silo = f.place(SILO, 0, 0);
        var target = f.place(EXTRACTOR, 2, 0);
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 8, null));
        var route = lines.choices(belt).getFirst();
        var enable = lines.preview(belt, route, ENABLE);
        assertEquals(1, await(lines.confirm(enable, f.actor)).amount());
        f.offline.add(belt);
        assertFalse(stopped(target));
        f.offline.remove(belt);
        assertEquals(1, await(lines.confirm(lines.preview(belt, route, PAUSE), f.actor)).amount());
        assertTrue(stopped(target));
        var resume = lines.preview(belt, route, RESUME);
        try (var product = mockStatic(ProcessingProduct.class, CALLS_REAL_METHODS)) {
            product.when(() -> ProcessingProduct.wet(f, target)).thenReturn(true);
            assertEquals(0, await(lines.confirm(resume, f.actor)).amount());
            assertNotNull(lines.preview(belt, route, RESUME).problem());
            assertEquals(1, await(lines.confirm(lines.preview(belt, route, REVOKE), f.actor)).amount());
            assertTrue(lines.choices(belt).isEmpty());
            assertNotNull(lines.preview(belt, route, ENABLE).problem());
            f.data.get(belt).put(SupplySetting.KEY, SupplySetting.of(new SupplyPermit(UUID.randomUUID(), route, true)));
            await(lines.deliver(belt));
            assertEquals(8, f.settings.stock(silo).amount());
        }
    }

    /** 湿剥的双口不得复用普通收货或直送，已报价也须在同主提交内重看当前工艺。 */
    @Test
    void wetExtractorCannotAuthorizeOldCollectionOrDirectOutput() throws Exception {
        var source = f.place(EXTRACTOR, 0, 0);
        var collector = f.place(COLLECTOR, 0, 1);
        var silo = f.place(SILO, 0, 2);
        f.route(collector, new NetworkRoutes.Collector(null, silo.instanceId(), null, false));
        f.product(source, f.wheat, 8);
        var collection = new LocalCollection(f, f.execution, f.round);
        var route = collection.choices(collector).getFirst();
        var offer = collection.preview(collector, route, ENABLE);
        assertNull(offer.problem());
        var target = f.place(GRINDER, 2, 0);
        var direct = new SupplyRoute(source, belt, target, f.wheat, new NamespacedKey("teaneko", "grinder/wheat"), 8, 0);
        assertTrue(new NetworkRoutes(f, source).connected(direct));
        try (var product = mockStatic(ProcessingProduct.class, CALLS_REAL_METHODS)) {
            product.when(() -> ProcessingProduct.wet(f, source)).thenReturn(true);
            assertFalse(new NetworkRoutes(f, source).connected(direct));
            assertTrue(collection.choices(collector).isEmpty());
            assertEquals(0, await(collection.confirm(offer, f.actor)).amount());
        }
        assertEquals(1, await(collection.confirm(collection.preview(collector, route, ENABLE), f.actor)).amount());
        assertFalse(stopped(source));
        assertEquals(1, await(collection.confirm(collection.preview(collector, route, PAUSE), f.actor)).amount());
        assertTrue(stopped(source));
    }

    private boolean stopped(MachineRef machine) throws Exception {
        var ports = new BowPorts(f, f.containers);
        var request = WorkshopRequest.of(UUID.randomUUID(), "industry.mode");
        return await(f.submit(machine, request, edit ->
                CompletableFuture.completedFuture(ports.stopped(edit, machine) ? 1 : 0))).amount() == 1;
    }

    /** 旧档的启用位只授权备料。冷读仍占口，不能派送，解除和重新授权均从原号出发。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void legacyLinesStayDormantUntilExplicitlyReauthorized(boolean enabled) throws Exception {
        var silo = f.place(SILO, 0, 0);
        var target = f.place(GRINDER, 2, 0);
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(gravel, 8, null));
        assertEquals(1, await(lines.confirmReserve(lines.previewReserve(silo, 2), f.actor)).amount());
        var route = lines.choices(belt).getFirst();
        var permit = new SupplyPermit(UUID.randomUUID(), route, enabled);
        var saved = new SupplySetting(1, SupplySetting.of(permit).line());
        var mapper = JsonMapper.builder().build();
        var field = new LogisticsRecords().fields(TRANSPORTER).get(SupplySetting.KEY);
        f.data.get(belt).put(SupplySetting.KEY, mapper.readValue(mapper.writeValueAsBytes(saved), field.type()));
        var restored = new NetworkRoutes(f, target);
        assertEquals(new SupplyPermit(permit.id(), route, false), restored.supplies(target).getFirst());
        assertFalse(restored.free(route));
        await(lines.deliver(belt));
        assertEquals(8, f.settings.stock(silo).amount());
        assertEquals(0, input.inspect(target, gravel).stored());
        assertEquals(saved, f.data.get(belt).get(SupplySetting.KEY));
        var revoke = lines.preview(belt, route, REVOKE);
        if (!enabled) {
            assertEquals(1, await(lines.confirm(revoke, f.actor)).amount());
            assertTrue(new NetworkRoutes(f, belt).free(route));
            return;
        }
        var resume = lines.preview(belt, route, RESUME);
        assertEquals(1, await(lines.confirm(resume, f.actor)).amount());
        var current = f.read(belt, SupplySetting.KEY, SupplySetting.class, SupplySetting.EMPTY);
        assertEquals(2, current.version());
        assertEquals(resume.opId(), current.line().id());
        assertNotEquals(permit.id(), current.line().id());
        assertEquals(0, await(lines.confirm(revoke, f.actor)).amount());
        await(lines.deliver(belt));
        assertEquals(2, f.settings.stock(silo).amount());
        assertEquals(6, input.inspect(target, gravel).stored());
        assertEquals("busy", input.inspect(target, gravel).problem());
    }

    /** 旧库存即使尚有空位也不能混投。保留旧授权的解除入口，清空后仍须重新选线。 */
    @Test
    void idleLegacyInputsRejectTrialsAndReauthorizationButPermitRelease() throws Exception {
        var silo = f.place(SILO, 0, 0);
        var target = f.place(GRINDER, 2, 0);
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(gravel, 9, null));
        var route = lines.choices(belt).getFirst();
        var permit = new SupplyPermit(UUID.randomUUID(), route, true);
        var saved = SupplySetting.of(permit);
        f.data.get(belt).put(SupplySetting.KEY, saved);
        assertEquals(1, await(lines.confirmReserve(lines.previewReserve(silo, 3), f.actor)).amount());
        await(lines.deliver(belt));
        var mapper = JsonMapper.builder().build();
        var state = f.data.get(target).get("processing");
        var idle = assertInstanceOf(ObjectNode.class, mapper.valueToTree(state));
        idle.put("version", 1).put("batch", 0).put("remaining", 0).put("nextAt", Long.MAX_VALUE);
        f.data.get(target).put("processing", mapper.treeToValue(idle, state.getClass()));
        f.data.get(belt).put(SupplySetting.KEY, new SupplySetting(1, saved.line()));
        assertEquals(1, await(lines.confirmReserve(lines.previewReserve(silo, 2), f.actor)).amount());
        assertEquals("legacy_input", lines.preview(belt, route, RESUME).problem());
        assertEquals(1, await(lines.confirm(lines.preview(belt, route, REVOKE), f.actor)).amount());
        var trial = lines.preview(belt, route, TRY_ONE);
        assertEquals("legacy_input", trial.problem());
        assertEquals(0, await(lines.confirm(trial, f.actor)).amount());
        assertEquals(3, f.settings.stock(silo).amount());
        assertEquals(6, input.inspect(target, gravel).stored());
    }

    /** 健康线路必须给减权页真实读数；远端不可核时仍能停，恢复后旧号不能解除新许可。 */
    @Test
    void reductionShowsOnlyVerifiedReadingsAndNeverNeedsTheRemoteMachine() throws Exception {
        var silo = f.place(SILO, 0, 0);
        var target = f.place(GRINDER, 2, 0);
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(gravel, 8, null));
        assertEquals(1, await(lines.confirmReserve(lines.previewReserve(silo, 2), f.actor)).amount());
        var route = lines.choices(belt).getFirst();
        var trial = lines.preview(belt, route, TRY_ONE);
        var first = await(lines.confirm(trial, f.actor));
        assertEquals(1, first.amount());
        assertEquals(first, await(lines.confirm(trial, f.actor)));
        assertTrue(new NetworkRoutes(f, target).supplies(target).isEmpty());
        assertEquals(1, await(lines.confirm(lines.preview(belt, route, ENABLE), f.actor)).amount());

        var revoke = lines.preview(target, route, REVOKE);
        assertEquals(2, revoke.reserve());
        assertEquals(7, revoke.sourceCount());
        assertEquals(1, revoke.targetCount());
        assertEquals(StackSample.of(f.stack(13, 1)), revoke.result());
        f.offline.add(silo);
        var pause = lines.preview(target, route, PAUSE);
        assertNull(pause.problem());
        assertNull(pause.result());
        assertEquals(1, await(lines.confirm(pause, f.actor)).amount());
        assertEquals("unloaded", lines.preview(target, route, RESUME).problem());
        f.offline.clear();
        assertEquals(1, await(lines.confirm(lines.preview(silo, route, RESUME), f.actor)).amount());
        assertEquals(0, await(lines.confirm(revoke, f.actor)).amount());
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(new StackSample(1, "!", 64), 7, null));
        var invalid = lines.preview(target, route, REVOKE);
        assertNull(invalid.problem());
        assertNull(invalid.result());
        assertEquals(1, await(lines.confirm(invalid, f.actor)).amount());
        assertTrue(new NetworkRoutes(f, target).supplies(target).isEmpty());
        assertEquals(7, f.settings.stock(silo).amount());
    }

    /** 两条线同时看到仓有余货，后一笔按新余量补。忙时补回仓内的余货不能再次扣走。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void bothOrdersRespectOneReserveAndWaitWhileBusyAfterRestock(boolean firstAtTwo) throws Exception {
        var silo = f.place(SILO, 0, 0);
        var other = f.place(TRANSPORTER, -1, 0);
        var a = f.place(EXTRACTOR, 2, 0);
        var b = f.place(EXTRACTOR, -2, 0);
        var sugar = StackSample.of(f.stack(15, 1));
        doReturn(Optional.of(new NamespacedKey("teaneko", "brine_sugar"))).when(f.items).keyOf(any());
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(sugar, 25, null));
        var reserve = lines.previewReserve(silo, 12);
        assertEquals(1, await(lines.confirmReserve(reserve, f.actor)).amount());
        var left = lines.choices(belt).getFirst();
        var right = lines.choices(other).getFirst();
        assertEquals(1, await(lines.confirm(lines.preview(belt, left, ENABLE), f.actor)).amount());
        assertEquals(1, await(lines.confirm(lines.preview(other, right, ENABLE), f.actor)).amount());
        f.permitted = false;
        f.beforeSubmit = () -> assertDoesNotThrow(() -> await(lines.deliver(firstAtTwo ? belt : other)));
        await(lines.deliver(firstAtTwo ? other : belt));
        assertEquals(firstAtTwo ? 8 : 5, input.inspect(a, sugar).stored());
        assertEquals(firstAtTwo ? 5 : 8, input.inspect(b, sugar).stored());
        assertEquals(12, f.settings.stock(silo).amount());
        var shortLine = firstAtTwo ? other : belt;
        var permit = new NetworkRoutes(f, silo).supplies(shortLine).getFirst();
        assertEquals("busy", lines.status(permit).problem());
        f.permitted = true;
        f.carried = 3;
        var three = f.stack(15, 3);
        when(f.inventory.getItem(1)).thenReturn(three);
        var access = new SiloAccess.Access(silo, silo, Membership.NONE);
        var slot = new SiloAccess.Slot(1, sugar, 3, 0, 0);
        assertEquals(3, await(f.access.deposit(access, f.actor, UUID.randomUUID(), slot,
                false, false, f.revision(silo))).amount());
        await(lines.deliver(shortLine));
        assertEquals(5, input.inspect(permit.route().target(), sugar).stored());
        assertEquals(15, f.settings.stock(silo).amount());
        assertEquals(5, lines.status(permit).sent());
        assertEquals(1, await(lines.confirmReserve(reserve, f.actor)).amount());
        assertEquals("busy", input.inspect(a, sugar).problem());
    }

    /** 试送锁原前像，手取可动留量。余量下降和旧页面不能还原原仓库存。 */
    @Test
    void manualWithdrawBeatsTrialAndAnUnloadedOrReplacedMachineCannotInheritTheGrant() throws Exception {
        var silo = f.place(SILO, 0, 0);
        var target = f.place(EXTRACTOR, 2, 0);
        assertNotNull(lines.previewReserve(silo, 1).problem());
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 8, null));
        assertNotNull(lines.previewReserve(silo, 4097).problem());
        var reserve = lines.previewReserve(silo, 2);
        assertEquals(1, await(lines.confirmReserve(reserve, f.actor)).amount());
        var route = lines.choices(belt).getFirst();
        assertEquals("teaneko:extractor/cat_tail_ear", route.recipe().asString());
        assertEquals(f.wheat, lines.preview(belt, route, ENABLE).result());
        var wrong = new SupplyRoute(silo, belt, target, f.ear, new NamespacedKey("teaneko", "extractor/brine_sugar"),
                8, 0);
        assertEquals("mismatch", lines.preview(belt, wrong, ENABLE).problem());
        assertEquals("denied", lines.preview(silo, route, ENABLE).problem());
        var trial = lines.preview(belt, route, TRY_ONE);
        var stale = lines.previewReserve(silo, 0);
        var access = new SiloAccess.Access(silo, silo, Membership.NONE);
        f.beforeSubmit = () -> assertDoesNotThrow(() ->
                await(f.access.withdraw(access, f.actor, UUID.randomUUID(), f.ear, true)));
        assertEquals(0, await(lines.confirm(trial, f.actor)).amount());
        assertEquals(0, await(lines.confirmReserve(stale, f.actor)).amount());
        assertEquals(1, f.carried);
        var unloaded = lines.preview(belt, route, ENABLE);
        f.epochs.put(target, 2L);
        assertEquals(0, await(lines.confirm(unloaded, f.actor)).amount());
        var lost = lines.preview(belt, route, TRY_ONE);
        f.beforeCommit = () -> f.permitted = false;
        assertEquals(0, await(lines.confirm(lost, f.actor)).amount());
        f.permitted = true;
        assertEquals(1, await(lines.confirm(lines.preview(belt, route, ENABLE), f.actor)).amount());
        f.beforeCommit = () -> f.epochs.put(silo, 3L);
        await(lines.deliver(belt));
        assertEquals(7, f.settings.stock(silo).amount());
        assertEquals(0, input.inspect(target, f.ear).stored());
        await(lines.deliver(belt));
        assertEquals(5, input.inspect(target, f.ear).stored());
        assertEquals(2, await(f.access.withdraw(access, f.actor, UUID.randomUUID(), f.ear, false)).amount());
        assertEquals(3, f.carried);
        assertEquals(0, f.settings.stock(silo).amount());
        var restock = f.stack(1, 3);
        when(f.inventory.getItem(2)).thenReturn(restock);
        var slot = new SiloAccess.Slot(2, f.ear, 3, f.loadEpoch(silo), f.loadEpoch(silo));
        assertEquals(3, await(f.access.deposit(access, f.actor, UUID.randomUUID(), slot,
                false, false, f.revision(silo))).amount());
        f.data.remove(target);
        var replacement = f.place(EXTRACTOR, 2, 0);
        await(lines.deliver(belt));
        assertEquals(0, input.inspect(replacement, f.ear).stored());
        assertEquals(3, f.settings.stock(silo).amount());
        assertEquals("revoked", lines.preview(belt, route, RESUME).problem());
    }

    /** 直送和收集不能抢占同一出口，堵住或变成别的成品时不得投向旁仓。 */
    @Test
    void directOutputStaysOnOneAuthorizedLineAndRechecksTakenOffers() throws Exception {
        var source = f.place(GRINDER, 0, 0);
        var target = f.place(GRINDER, 2, 0);
        var collector = f.place(COLLECTOR, 0, 1);
        var silo = f.place(SILO, 0, 2);
        f.route(collector, new NetworkRoutes.Collector(null, silo.instanceId(), null, false));
        f.product(source, gravel, 8);
        var collection = new LocalCollection(f, f.execution, f.round);
        var competing = collection.preview(collector, collection.choices(collector).getFirst(), ENABLE);
        var recipe = lines.choices(belt).getFirst().recipe();
        var route = new SupplyRoute(source, belt, target, gravel, recipe, 8, 2);
        var trial = lines.preview(belt, route, TRY_ONE);
        f.due.add(source);
        assertEquals(0, await(lines.confirm(trial, f.actor)).amount());
        assertEquals(0, input.inspect(target, gravel).stored());
        assertEquals(0, await(lines.confirm(lines.preview(belt, route, ENABLE), f.actor)).amount());
        f.due.clear();
        assertEquals(1, await(lines.confirm(lines.preview(belt, route, ENABLE), f.actor)).amount());
        assertEquals(0, await(collection.confirm(competing, f.actor)).amount());
        assertTrue(collection.choices(collector).isEmpty());
        f.held.add(belt);
        await(lines.deliver(belt));
        assertEquals(8, f.count(source));
        f.held.clear();
        f.beforeSubmit = () -> f.epochs.put(belt, 2L);
        await(lines.deliver(belt));
        assertEquals(8, f.count(source));
        var prior = new NetworkRoutes(f, source).supplies(source).getFirst();
        f.beforeSubmit = () -> assertDoesNotThrow(() -> {
            assertEquals(1, await(lines.confirm(lines.preview(source, route, PAUSE), f.actor)).amount());
            assertEquals(1, await(lines.confirm(lines.preview(target, route, RESUME), f.actor)).amount());
        });
        await(lines.deliver(belt));
        assertEquals("revoked", lines.status(prior).problem());
        assertEquals(8, f.count(source), "相同方向重新授权后，原任务不能改用新许可");
        await(lines.deliver(belt));
        assertEquals(2, f.count(source));
        assertEquals(6, input.inspect(target, gravel).stored());
        var permit = new NetworkRoutes(f, target).supplies(target).getFirst();
        assertEquals(6, lines.status(permit).sent());
        f.product(source, StackSample.of(f.stack(13, 1)), 8);
        await(lines.deliver(belt));
        assertEquals("mismatch", lines.status(permit).problem());
        assertEquals(8, f.count(source));
        assertEquals(6, input.inspect(target, gravel).stored());
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
    }

    /** 仅启动补扫、实存变化和启停通知触发补料。旧轮回调不能借重启后的许可。 */
    @Test
    void restartRechecksLoadedStockOnceAndCoalescesChangesWhileProcessing() throws Exception {
        var source = f.place(GRINDER, 0, 0);
        var target = f.place(GRINDER, 2, 0);
        f.product(source, gravel, 8);
        var tasks = new ArrayDeque<Runnable>();
        when(f.execution.supplyAsync(any())).thenAnswer(call ->
                CompletableFuture.supplyAsync(call.<Supplier<?>>getArgument(0), tasks::add));
        var service = new LogisticsService(f, f.execution, f.items, f.containers, f.settings, f.persistence,
                mock(), input);
        var plugin = mock(JavaPlugin.class, RETURNS_DEEP_STUBS);
        service.initialize(plugin);
        try {
            var route = service.supply().choices(belt).getFirst();
            var grant = service.supply().preview(belt, route, ENABLE);
            assertEquals(1, await(service.supply().confirm(grant, f.actor)).amount());
            service.changed(belt, UPDATED);
            service.close();
            f.ready = false;
            service.initialize(plugin);
            assertThrows(ExecutionException.class, () -> await(service.supply().confirm(grant, f.actor)));
            service.changed(target, UPDATED);
            service.changed(source, UPDATED);
            tasks.remove().run();
            assertEquals(8, f.count(source));
            assertTrue(tasks.isEmpty());
            f.ready = true;
            f.permitted = false;
            service.ready();
            f.beforeCommit = () -> {
                service.changed(source, UPDATED);
                service.changed(target, UPDATED);
                service.changed(belt, UPDATED);
            };
            tasks.remove().run();
            assertEquals(8, input.inspect(target, gravel).stored());
            assertEquals(0, f.count(source));
            tasks.remove().run();
            assertTrue(tasks.isEmpty());
            assertEquals("busy", input.inspect(target, gravel).problem());
            f.permitted = true;
            var stop = service.supply().preview(target, route, PAUSE);
            assertEquals(1, await(service.supply().confirm(stop, f.actor)).amount());
            service.changed(belt, UPDATED);
            var paused = new NetworkRoutes(f, target).supplies(target).getFirst();
            assertEquals(8, service.supply().status(paused).sent());
            var resume = service.supply().preview(target, route, RESUME);
            assertEquals(1, await(service.supply().confirm(resume, f.actor)).amount());
            service.changed(belt, UPDATED);
            var fresh = new NetworkRoutes(f, target).supplies(target).getFirst();
            assertEquals(0, service.supply().status(fresh).sent());
            tasks.remove().run();
            assertTrue(tasks.isEmpty());
        } finally {
            service.close();
        }
    }
}
