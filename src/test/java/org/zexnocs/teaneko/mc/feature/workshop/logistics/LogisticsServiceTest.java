package org.zexnocs.teaneko.mc.feature.workshop.logistics;

import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Binding;
import org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.Collector;
import org.zexnocs.teaneko.mc.feature.workshop.processing.ProcessingInput;

import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver.Change.UPDATED;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LocalCollection.Action.*;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.COLLECTOR;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.LogisticsContent.SILO;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.NetworkRoutes.PLANTER;
import static org.zexnocs.teaneko.mc.feature.workshop.logistics.WorkshopFixture.await;

/**
 * 逐轮放行通知触发的异步工作，核对贴仓实收、撤权和停用后迟到的通知。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
class LogisticsServiceTest {
    private final ArrayDeque<Runnable> tasks = new ArrayDeque<>();
    private final WorkshopFixture f = new WorkshopFixture();
    private final LogisticsService service = new LogisticsService(f, f.execution, f.items, f.containers,
            f.settings, f.persistence, mock(), new ProcessingInput(f, f.items));
    private final MachineRef silo = f.place(SILO, 0, 0);
    private final MachineRef collector = f.place(COLLECTOR, 1, 0);
    private final MachineRef planter = f.place(PLANTER, 2, 0);

    @BeforeEach
    void start() {
        f.route(collector, new Collector(null, silo.instanceId(), null, false));
        f.route(planter, new Binding(collector));
        f.product(planter, f.ear, 3);
        when(f.execution.supplyAsync(any())).thenAnswer(call ->
                CompletableFuture.supplyAsync(call.<Supplier<?>>getArgument(0), tasks::add));
        service.initialize(mock(JavaPlugin.class, RETURNS_DEEP_STUBS));
    }

    @AfterEach
    void close() {
        try (f) {
            service.close();
        }
    }

    /** 实物许可不能由离线、重载、换箭头或另一仓复用。只减权时不要求远端重新加载。 */
    @Test
    void theOriginalPermitControlsBothQueuedPickupAndOfflineRevocation() throws Exception {
        f.route(planter, Binding.MANUAL);
        var source = f.place(new NamespacedKey("teaneko", "grinder"), 3, 0);
        var gravel = StackSample.of(f.stack(11, 1));
        f.product(source, gravel, 8);
        var local = service.collection();
        var route = local.choices(collector).getFirst();
        var grant = local.preview(collector, route, ENABLE);
        assertEquals(1, await(local.confirm(grant, f.actor)).amount());
        var stop = local.preview(silo, route, PAUSE);
        var revoke = local.preview(source, route, REVOKE);
        f.offline.add(collector);
        f.product(source, gravel, 7);
        assertEquals(1, await(local.confirm(stop, f.actor)).amount());
        assertEquals("unloaded", local.preview(silo, route, RESUME).problem());
        f.offline.remove(collector);
        var restart = local.preview(source, route, RESUME);
        assertEquals(1, await(local.confirm(restart, f.actor)).amount());
        assertEquals(0, await(local.confirm(revoke, f.actor)).amount());
        var restarted = new NetworkRoutes(f, source).collections(source).getFirst();
        assertNotEquals(grant.opId(), restarted.id());
        assertTrue(restarted.enabled());

        service.changed(source, UPDATED);
        f.beforeSubmit = () -> f.epochs.put(collector, 1L);
        tasks.remove().run();
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        assertTrue(tasks.isEmpty());
        service.changed(source, UPDATED);
        var withdrawPermission = local.preview(silo, route, REVOKE);
        f.offline.add(collector);
        assertEquals(1, await(local.confirm(withdrawPermission, f.actor)).amount());
        f.offline.clear();
        tasks.remove().run();
        assertTrue(f.successes.isEmpty());
        assertEquals(7, f.count(source));
        assertTrue(new NetworkRoutes(f, silo).collections(silo).isEmpty());
    }

    /** 同一份实物先让手取，旧试送与旧启用均不能改扣，清空后允许本人另行确认原品样。 */
    @Test
    void takingOrReloadingAnOutletExpiresTheTrialAndEnablingStillNeedsAnotherClick() throws Exception {
        f.route(planter, Binding.MANUAL);
        var source = f.place(new NamespacedKey("teaneko", "extractor"), 2, 1);
        f.product(source, f.wheat, 2);
        var local = service.collection();
        var route = local.choices(collector).getFirst();
        var earlier = local.preview(collector, route, ENABLE);
        var outdated = local.preview(collector, route, TRY_ONE);
        f.beforeSubmit = () -> f.product(source, f.wheat, 1);
        assertEquals(Transfer.Status.REJECTED, await(local.confirm(outdated, f.actor)).status());
        assertEquals(Transfer.Status.REJECTED, await(local.confirm(earlier, f.actor)).status());
        var reloaded = local.preview(collector, route, TRY_ONE);
        f.epochs.put(silo, 1L);
        assertEquals(0, await(local.confirm(reloaded, f.actor)).amount());
        var denied = local.preview(collector, route, TRY_ONE);
        f.beforeCommit = () -> f.permitted = false;
        assertEquals(0, await(local.confirm(denied, f.actor)).amount());
        f.permitted = true;
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        var trial = local.preview(collector, route, TRY_ONE);
        assertEquals(1, await(local.confirm(trial, f.actor)).amount());
        assertTrue(local.choices(collector).isEmpty());
        assertTrue(new NetworkRoutes(f, source).collections(source).isEmpty());
        var enable = local.preview(collector, route, ENABLE);
        assertNull(enable.problem());
        assertEquals(1, await(local.confirm(enable, f.actor)).amount());
        service.changed(collector, UPDATED);
        tasks.remove().run();
        assertTrue(tasks.isEmpty());

        var sugar = StackSample.of(f.stack(12, 1));
        f.product(source, sugar, 3);
        service.changed(source, UPDATED);
        tasks.remove().run();
        var permit = new NetworkRoutes(f, silo).collections(silo).getFirst();
        assertEquals("mismatch", local.status(permit).problem());
        assertEquals(3, f.count(source));
        assertEquals(1, f.settings.stock(silo).amount());
        assertTrue(tasks.isEmpty());
        f.product(source, f.wheat, 4);
        service.changed(source, UPDATED);
        service.close();
        var old = assertThrows(ExecutionException.class, () -> await(local.confirm(trial, f.actor)));
        assertInstanceOf(RejectedExecutionException.class, old.getCause());
        service.initialize(mock(JavaPlugin.class, RETURNS_DEEP_STUBS));
        var stale = assertThrows(ExecutionException.class, () -> await(service.collection().confirm(trial, f.actor)));
        assertInstanceOf(RejectedExecutionException.class, stale.getCause());
        service.changed(source, UPDATED);
        tasks.remove().run();
        assertEquals(4, f.count(source));
        tasks.remove().run();
        assertEquals(5, f.settings.stock(silo).amount());
        assertEquals(4, service.collection().status(permit).sent());
        assertTrue(tasks.isEmpty());
    }

    @Test
    void oneChangeWakesTheSameWaitingAndDirectlyLinkedSiloOnlyOnce() {
        f.ready = false;
        service.changed(planter, UPDATED);
        tasks.remove().run();
        assertEquals(SiloStock.EMPTY, f.settings.stock(silo));
        assertTrue(tasks.isEmpty(), "补扫期间不应自行重试");

        f.ready = true;
        service.changed(planter, UPDATED);
        tasks.remove().run();
        assertEquals(3, f.settings.stock(silo).amount());
        assertTrue(tasks.isEmpty(), "首仓等待和盆的当前去向命中同一仓，只需重算一次");
    }

    @Test
    void changesDuringDeliveryRecheckOnceAndReadTheLatestAuthorization() throws Exception {
        f.data.get(silo).put(SiloStock.KEY, new SiloStock(f.ear, 4095, null));
        f.beforeCommit = () -> {
            service.changed(planter, UPDATED);
            service.changed(collector, UPDATED);
            service.changed(silo, UPDATED);
        };
        service.changed(planter, UPDATED);
        tasks.remove().run();
        assertEquals(2, f.count(planter));
        var routes = new NetworkRoutes(f, planter);
        assertEquals("sink_full", service.problem(routes.quote(f, f.items, planter, f.offer(planter), null)));
        assertEquals(1, tasks.size());

        var local = new SiloAccess.Access(silo, silo, NetworkRoutes.Membership.NONE);
        f.room = 2;
        assertEquals(2, await(f.access.withdraw(local, f.actor, UUID.randomUUID(), f.ear, false)).amount());
        f.route(planter, Binding.MANUAL);
        tasks.remove().run();
        assertEquals(4094, f.settings.stock(silo).amount());
        assertEquals(2, f.count(planter));
        assertTrue(tasks.isEmpty(), "撤权后不得继续重试");

        f.route(planter, new Binding(collector));
        service.changed(planter, UPDATED);
        tasks.remove().run();
        assertEquals(4096, f.settings.stock(silo).amount());
        assertEquals(0, f.count(planter));
    }

    @Test
    void queuedWorkCannotDeliverAfterRestart() {
        service.changed(planter, UPDATED);
        service.close();
        service.initialize(mock(JavaPlugin.class, RETURNS_DEEP_STUBS));
        service.changed(planter, UPDATED);
        tasks.remove().run();
        assertTrue(f.successes.isEmpty());
        tasks.remove().run();
        assertEquals(List.of(planter), f.successes);
        assertTrue(tasks.isEmpty());
    }
}
