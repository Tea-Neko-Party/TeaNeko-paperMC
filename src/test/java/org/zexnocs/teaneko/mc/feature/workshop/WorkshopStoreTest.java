package org.zexnocs.teaneko.mc.feature.workshop;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.mockito.stubbing.Answer;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;
import org.zexnocs.teaneko.core.cache.interfaces.ICacheService;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import java.util.function.Function;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.*;

/**
 * 使用实际数据库任务、同主队列与执行域服务。模拟 Folia 调度时机和现场方块，
 * 按持久行、已发布库存、清空缓存后的恢复结果三方核对一次交付。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkshopStoreTest {
    private static final NamespacedKey TYPE = new NamespacedKey("teaneko", "test_store");
    private static final IWorkshopRecords FORMAT = (type, key) ->
            TYPE.equals(type) && "stock".equals(key) ? Integer.class : null;

    private final UUID owner = UUID.randomUUID();
    private final UUID worldId = UUID.randomUUID();
    private final World world = mock();
    private final FoliaBlockService blocks = mock();
    private final FoliaExecutionService execution = new FoliaExecutionService(mock());
    private ConfigurableApplicationContext context;
    private JdbcTemplate jdbc;
    private WorkshopStore store;
    private WorkshopPresence presence;
    private IWorkshop access;
    private UUID sourceTicket;
    private MachineRef source;
    private MachineRef target;

    /** 测试库与本地开发库隔离，三个调度器均在收到任务后立即发出回调。 */
    @BeforeAll
    void start(@TempDir Path directory) {
        context = new SpringApplicationBuilder(TeaNekoAppApplication.class)
                .web(WebApplicationType.NONE)
                .registerShutdownHook(false)
                .initializers(application -> application.getBeanFactory()
                        .registerSingleton("testOutputFilter", new TestOutputFilter()))
                .run("--spring.profiles.active=prod", "--spring.main.banner-mode=off",
                        "--spring.main.lazy-initialization=true",
                        "--spring.config.location=classpath:/application.properties",
                        "--spring.datasource.driver-class-name=org.h2.Driver",
                        "--spring.datasource.url=jdbc:h2:mem:" + UUID.randomUUID(),
                        "--spring.jpa.hibernate.ddl-auto=create-drop",
                        "--teaneko.mc.data-directory=" + directory, "--teaneko.paper.data-directory=" + directory,
                        "--teaneko.plugin.version=MC-1.8.0");
        jdbc = context.getBean(JdbcTemplate.class);
        JavaPlugin plugin = mock();
        Server server = mock();
        AsyncScheduler async = mock();
        GlobalRegionScheduler global = mock();
        RegionScheduler region = mock();
        when(plugin.getServer()).thenReturn(server);
        when(server.getWorld(worldId)).thenReturn(world);
        when(server.getAsyncScheduler()).thenReturn(async);
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        when(server.getRegionScheduler()).thenReturn(region);
        when(server.isOwnedByCurrentRegion(eq(world), anyInt(), anyInt())).thenReturn(true);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getMaxHeight()).thenReturn(320);
        when(async.runNow(eq(plugin), any())).thenAnswer(dispatch(1));
        when(global.run(eq(plugin), any())).thenAnswer(dispatch(1));
        when(region.runDelayed(eq(plugin), eq(world), anyInt(), anyInt(), any(), eq(1L)))
                .thenAnswer(dispatch(4));
        execution.initialize(plugin);
    }

    private static Answer<ScheduledTask> dispatch(int index) {
        return call -> {
            Consumer<ScheduledTask> callback = call.getArgument(index);
            ScheduledTask task = mock();
            callback.accept(task);
            return task;
        };
    }

    @BeforeEach
    void prepare() throws Exception {
        jdbc.update("delete from general_data where namespace = ?", "teaneko.workshop");
        open();
        sourceTicket = UUID.randomUUID();
        source = register(-17, 10, sourceTicket);
        target = register(17, 2, UUID.randomUUID());
    }

    /** 保留 H2 库，丢弃目录、缓存、在线代次和未决端点表，按冷启动顺序恢复。 */
    private WorkshopStore.Recovery open() {
        var recovery = restore();
        assertTrue(presence.scanned());
        presence.activate();
        for (var ref : recovery.machines()) {
            assertTrue(presence.register(ref));
            assertTrue(presence.load(ref));
        }
        return recovery;
    }

    private WorkshopStore.Recovery restore() {
        context.getBean(ICacheService.class).manualCleanAll();
        store = new WorkshopStore(context.getBean(IEasyDataService.class), List.of(FORMAT), execution);
        presence = new WorkshopPresence(execution, blocks, store);
        ILogger logger = mock();
        var transactions = new WorkshopTransactions(store, presence, mock(), execution, mock(),
                new PlayerSlots(logger), logger);
        access = new WorkshopAccess(presence, store, transactions, mock(), execution, logger);
        return store.restore();
    }

    @AfterEach
    void stop() {
        if (presence != null) {
            presence.close();
        }
        if (store != null) {
            store.close();
        }
    }

    @AfterAll
    void close() {
        try {
            execution.close();
        } finally {
            if (context != null) {
                context.close();
            }
        }
    }

    /** 登记前只能占位，完整持久化后才允许通过对应区域的实物复核。 */
    private MachineRef register(int x, int stock, UUID ticket) throws Exception {
        var ref = new MachineRef(new FoliaBlockPosition(worldId, x, 64, 0), TYPE, UUID.randomUUID(), owner);
        Block block = mock();
        when(block.getType()).thenReturn(Material.GLASS);
        when(world.getBlockAt(x, 64, 0)).thenReturn(block);
        var instance = new FoliaBlockInstance(TYPE, ref.instanceId(), Material.GLASS);
        when(blocks.find(block)).thenReturn(Optional.of(instance));
        assertTrue(presence.register(ref));
        assertFalse(presence.load(ref));
        var row = store.encode(ref, 1, Map.of("stock", stock));
        var batch = new WorkshopStore.Batch(owner, ticket, Map.of(), Map.of(ref.instanceId(), row), null);
        var result = await(commit(batch, 1));
        assertEquals(result, store.previous(owner, batch.operation()));
        assertEquals(row.raw(), persisted("registry", "site/" + ref.instanceId()));
        assertTrue(presence.load(ref));
        return ref;
    }

    private CompletionStage<Transfer> commit(WorkshopStore.Batch batch, int amount) {
        var receipt = new Transfer(batch.operation(), amount, Status.COMMITTED);
        return store.serial(owner, () -> store.finish(batch, null, receipt));
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    private @Nullable String persisted(String target, String key) {
        return jdbc.query("select o_value from general_data where namespace=? and target=? and o_key=?",
                rows -> rows.next() ? rows.getString(1) : null, "teaneko.workshop", target, key);
    }

    private void assertStock(int left, int right) {
        assertEquals(left, access.read(source, "stock", Integer.class, -1));
        assertEquals(right, access.read(target, "stock", Integer.class, -1));
        for (var ref : List.of(source, target)) {
            assertEquals(store.current(ref).raw(), persisted("registry", "site/" + ref.instanceId()));
        }
    }

    @Test
    void twoRegionsCommitOnceAndReplayAfterRestart() throws Exception {
        var operation = UUID.randomUUID();
        var registration = new WorkshopStore.Batch(owner, sourceTicket, Map.of(),
                Map.of(source.instanceId(), store.current(source)), null);
        var gate = new CompletableFuture<Integer>();
        var first = access.submit(source, operation, edit -> {
            assertTrue(edit.require(target, 1, true));
            edit.write(source, "stock", edit.read(source, "stock", Integer.class, 0) - 7);
            edit.write(target, "stock", edit.read(target, "stock", Integer.class, 0) + 7);
            return gate;
        });
        var duplicate = access.submit(source, operation, ignored -> fail("同号操作重复执行。"));
        try {
            assertFalse(duplicate.toCompletableFuture().isDone());
            assertStock(10, 2);
        } finally {
            gate.complete(7);
        }
        var receipt = new Transfer(operation, 7, Status.COMMITTED);
        assertEquals(receipt, await(first));
        assertEquals(receipt, await(duplicate));
        assertEquals(new Transfer(sourceTicket, 1, Status.COMMITTED), await(commit(registration, 1)));
        assertStock(3, 9);
        assertEquals(2, access.revision(source));
        assertEquals(2, access.revision(target));
        stop();
        open();
        assertStock(3, 9);
        assertEquals(receipt, await(access.submit(source, operation, ignored -> fail("重启后重放了交付。"))));
        assertThrows(IllegalArgumentException.class, () -> store.previous(UUID.randomUUID(), operation));
    }

    @Test
    void staleSecondMachineRollsBackFirstAndReceipt() throws Exception {
        var rows = store.snapshot(owner);
        var ids = rows.keySet().stream().sorted().toList();
        var first = rows.get(ids.getFirst());
        var last = rows.get(ids.getLast());
        var stale = store.encode(last.ref(), 1, Map.of("stock", 99));
        var changed = store.encode(first.ref(), 2, Map.of("stock", 0));
        var batch = new WorkshopStore.Batch(owner, UUID.randomUUID(),
                Map.of(ids.getFirst(), first, ids.getLast(), stale), Map.of(ids.getFirst(), changed), null);
        assertThrows(ExecutionException.class, () -> await(commit(batch, 1)));
        assertStock(10, 2);
        assertEquals(rows, store.snapshot(owner));
        assertNull(persisted("operation/" + batch.operation(), "outcome"));
        assertNull(store.previous(owner, batch.operation()));
    }

    @Test
    void retiredInstanceCannotBeRevivedWithOldOrNewTicket() throws Exception {
        var id = source.instanceId();
        var row = store.current(source);
        var removal = new WorkshopStore.Batch(owner, UUID.randomUUID(), Map.of(id, row), Map.of(), id);
        await(commit(removal, 1));
        presence.forget(source);
        assertTrue(store.retired(id));
        assertEquals(removal.operation().toString(), persisted("registry", "removed/" + id));
        var replay = new WorkshopStore.Batch(owner, sourceTicket, Map.of(), Map.of(id, row), null);
        assertEquals(new Transfer(sourceTicket, 1, Status.COMMITTED), await(commit(replay, 1)));
        assertNull(store.current(source));
        assertNull(persisted("registry", "site/" + id));
        stop();
        open();
        assertTrue(store.retired(id));
        assertNull(access.find(id));
        var create = new WorkshopStore.Batch(owner, UUID.randomUUID(), Map.of(), Map.of(id, row), null);
        assertThrows(ExecutionException.class, () -> await(commit(create, 1)));
        assertNull(store.current(source));
        assertNull(persisted("registry", "site/" + id));
        assertNull(persisted("operation/" + create.operation(), "outcome"));
    }

    /** 新世界只由区块夹具加载，执行域服务稍后找不到它时须把标记保留到下次补扫。 */
    private WorkshopSites restoreSites(Path path, IWorkshopObserver observer) {
        stop();
        var records = restore();
        var events = new WorkshopEvents(execution, blocks, presence, mock());
        events.start(List.of(observer));
        var transactions = new WorkshopTransactions(store, presence, events, execution, mock(), mock(), mock());
        var sites = new WorkshopSites(store, events, transactions, presence, blocks, execution, mock(), path.toString());
        sites.restore(records);
        events.scanned();
        return sites;
    }

    /** 同主队首被占用时拆另一台空机，关服取消队尾。两次冷启动分别续办关系和清理旧标记。 */
    @Test
    void cancelledRetirementResumesOnceWithoutRecreatingPhysicalDrops(@TempDir Path directory) throws Exception {
        var cleaned = new CompletableFuture<MachineRef>();
        var removals = new AtomicInteger();
        IWorkshopObserver observer = new IWorkshopObserver() {
            @Override
            public void changed(MachineRef ref, Change change) {
                if (change == Change.REMOVED) {
                    cleaned.complete(ref);
                }
            }

            @Override
            public void removing(MachineRef ref, IWorkshopEdit edit) {
                removals.incrementAndGet();
                edit.write(source, "stock", edit.read(source, "stock", Integer.class, 0) - 1);
            }
        };
        try (var fixture = new FoliaChunkDataFixture(2, 1)) {
            var block = fixture.block(34, 64, 19, Material.GLASS);
            var actor = mock(Player.class);
            when(actor.isOnline()).thenReturn(true);
            when(actor.getGameMode()).thenReturn(GameMode.SURVIVAL);
            when(actor.getUniqueId()).thenReturn(owner);
            var eye = new Location(block.getWorld(), 34.5, 65.5, 19.5);
            when(actor.getEyeLocation()).thenReturn(eye);
            var instance = new FoliaBlockInstance(TYPE, UUID.randomUUID(), Material.GLASS);
            var ref = new MachineRef(FoliaBlockPosition.capture(block), TYPE, instance.instanceId(), owner);
            var gate = new CompletableFuture<Void>();
            try (var sites = restoreSites(directory, observer)) {
                assertTrue(sites.reserve(block, actor, TYPE, UUID.randomUUID()));
                when(blocks.find(block)).thenReturn(Optional.of(instance));
                sites.placed(block, instance);
                await(store.serial(owner, () -> completedFuture(null)));
                sites.scan(fixture.chunk);
                assertTrue(access.online(ref));
                var entered = new CompletableFuture<Void>();
                store.serial(owner, () -> {
                    entered.complete(null);
                    return gate;
                });
                await(entered);
                assertTrue(sites.beginBreak(block, instance, actor,
                        machine -> store.current(machine).fields().isEmpty()));
                when(blocks.find(block)).thenReturn(Optional.empty());
                sites.removed(block, instance, FoliaBlockRemoval.PLAYER_BREAK);
                assertEquals(0, removals.get());
                assertTrue(access.pending(ref));
                assertNotNull(persisted("registry", "site/" + ref.instanceId()));
                assertEquals(1, fixture.chunk.getPersistentDataContainer().getKeys().size());
            } finally {
                stop();
                gate.complete(null);
            }
            try (var sites = restoreSites(directory, observer)) {
                sites.scan(fixture.chunk);
                assertEquals(ref, await(cleaned));
                assertNull(access.find(ref.instanceId()));
                assertNull(persisted("registry", "site/" + ref.instanceId()));
                assertNotNull(persisted("registry", "removed/" + ref.instanceId()));
                assertEquals(1, fixture.chunk.getPersistentDataContainer().getKeys().size());
                assertEquals(9, access.read(source, "stock", Integer.class, -1));
            }
            try (var sites = restoreSites(directory, observer)) {
                sites.scan(fixture.chunk);
                sites.scan(fixture.chunk);
                assertTrue(fixture.chunk.getPersistentDataContainer().getKeys().isEmpty());
                assertTrue(store.retired(ref.instanceId()));
                assertEquals(1, removals.get());
                assertEquals(9, access.read(source, "stock", Integer.class, -1));
                assertTrue(sites.reserve(block, actor, TYPE, UUID.randomUUID()));
                verify(block, never()).getDrops();
                verify(block, never()).breakNaturally();
            }
        }
    }

    @Test
    void firstStockWaitsForFullScanAndRejectsNewSourcesBeforeAdmission() throws Exception {
        stop();
        var restored = restore();
        for (var ref : restored.machines()) {
            assertTrue(presence.register(ref));
        }
        assertTrue(presence.load(source));
        var events = new WorkshopEvents(execution, blocks, presence, mock());
        var listener = mock(IWorkshopObserver.class);
        events.start(List.of(listener));
        assertFalse(access.ready());
        assertFalse(access.online(source));
        var premature = await(access.submit(source, UUID.randomUUID(), edit -> fail("补扫期间不能提前打开写入口。")));
        assertEquals(Status.REJECTED, premature.status());
        assertStock(10, 2);
        events.scanned();
        events.scanned();
        assertTrue(access.ready());
        verify(listener).ready();
        var changed = await(access.submit(source, UUID.randomUUID(), edit -> {
            assertTrue(edit.requireLoadedSet());
            assertTrue(presence.load(target));
            edit.write(source, "stock", 1);
            return completedFuture(1);
        }));
        assertEquals(Status.REJECTED, changed.status());
        assertStock(10, 2);
        var next = await(access.submit(source, UUID.randomUUID(), edit -> {
            assertTrue(edit.requireLoadedSet());
            assertTrue(edit.require(target, 1, true));
            edit.write(source, "stock", 9);
            return completedFuture(1);
        }));
        assertEquals(Status.COMMITTED, next.status());
        assertStock(9, 2);
        events.close();
    }

    @Test
    void emptyOfferFromDuePlanterPreventsAnotherMachineFromClaimingFirstStock() {
        var row = store.current(source);
        var state = mock(PlanterCycle.State.class);
        when(state.nextAt()).thenReturn(1L);
        var loaded = new MachineRecord(target, 1, Map.of("growth", state), "尚待结算的盆");
        var directory = mock(WorkshopStore.class);
        when(directory.current(target)).thenReturn(loaded);
        var edit = new WorkshopEdit(UUID.randomUUID(), row, null, presence, directory, execution, mock(), mock());
        assertTrue(edit.current());
        assertNull(edit.offer(target));
        assertEquals(presence.epoch(target), edit.epochs().get(target));
        assertFalse(edit.current());
    }

    /** 在持久化预留和第二次权限复核之后，使取消与实际改槽竞争，核对迟到回调与冷启动结果。 */
    @ParameterizedTest
    @EnumSource(Status.class)
    void disconnectAtPlayerDeliveryDistinguishesNotStartedInFlightAndConfirmed(Status expected) throws Exception {
        var actor = new FoliaOnlinePlayerRef(owner, "领取者", UUID.randomUUID());
        var player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(owner);
        when(world.getUID()).thenReturn(worldId);
        when(player.getEyeLocation()).thenReturn(new Location(world, -16.5, 65.5, 0.5));
        var sample = new StackSample(1, "AQ==", 64);
        var plan = new Transfer.Plan("player:" + owner, List.of(new Transfer.Slot(0, null, 0, sample, 1)), 1);
        var operation = UUID.randomUUID();
        var dispatch = new CompletableFuture<Function<Player, Status>>();
        var scheduled = new CompletableFuture<Status>();
        var visits = new AtomicInteger();
        var tasks = mock(FoliaExecutionService.class, delegatesTo(execution));
        var players = mock(PlayerSlots.class);
        when(players.withdraw(player, sample, 1)).thenReturn(plan);
        when(players.execute(player, operation, plan)).thenAnswer(call -> {
            if (expected == Status.UNCERTAIN) {
                scheduled.cancel(false);
            }
            return Status.COMMITTED;
        });
        doAnswer(call -> {
            // 依次经过玩家试算、两次现场权限核验，最后交给本测试控制实体任务。
            if (visits.incrementAndGet() == 4) {
                dispatch.complete(call.getArgument(1));
                return scheduled;
            }
            Function<Player, ?> callback = call.getArgument(1);
            return completedFuture(callback.apply(player));
        }).when(tasks).supplyForPlayer(eq(actor), any());
        var transactions = new WorkshopTransactions(store, presence, mock(), tasks, mock(), players, mock());
        var service = new WorkshopAccess(presence, store, transactions, mock(), tasks, mock());
        var pending = service.submit(source, actor, operation, edit -> {
            edit.write(source, "stock", 9);
            return edit.withdraw(sample, 1);
        });
        try {
            var callback = await(dispatch);
            assertNotNull(persisted("registry", "pending/" + operation));
            if (expected != Status.REJECTED) {
                assertEquals(Status.COMMITTED, callback.apply(player));
            }
            scheduled.cancel(false);
            var receipt = await(pending);
            assertEquals(expected, receipt.status());
            if (expected == Status.REJECTED) {
                assertEquals(Status.REJECTED, callback.apply(player));
                verify(players, never()).execute(any(), any(), any());
            } else {
                verify(players).execute(player, operation, plan);
            }
            boolean unknown = expected == Status.UNCERTAIN;
            assertEquals(unknown, persisted("registry", "pending/" + operation) != null);
            assertEquals(!unknown, store.reserveEndpoint(plan.endpoint()));
            stop();
            open();
            assertEquals(unknown, access.pending(source));
            assertEquals(!unknown, store.reserveEndpoint(plan.endpoint()));
            assertStock(expected == Status.COMMITTED ? 9 : 10, 2);
        } finally {
            scheduled.cancel(false);
        }
    }

    @Test
    void replacedBlockAfterReservationCancelsBeforeEditingSlots() throws Exception {
        Block replacement = mock();
        when(replacement.getType()).thenReturn(Material.GLASS);
        var other = new FoliaBlockInstance(TYPE, UUID.randomUUID(), Material.GLASS);
        when(blocks.find(replacement)).thenReturn(Optional.of(other));
        var original = world.getBlockAt(-17, 64, 0);
        when(world.getBlockAt(-17, 64, 0)).thenReturn(original, replacement);
        var operation = UUID.randomUUID();
        var slot = new Transfer.Slot(0, null, 0, new StackSample(1, "AQ==", 64), 1);
        var plan = new Transfer.Plan("player:" + owner, List.of(slot), 1);
        var receipt = await(access.submit(source, operation, edit -> {
            edit.write(source, "stock", 9);
            edit.external(plan, () -> fail("同位置已换成另一台机器，仍调用了改槽。"));
            return completedFuture(1);
        }));
        assertEquals(new Transfer(operation, 0, Status.REJECTED), receipt);
        assertStock(10, 2);
        assertFalse(access.pending(source));
        assertTrue(store.reserveEndpoint(plan.endpoint()));
        assertNotNull(persisted("operation/" + operation, "detail"));
        assertNull(persisted("registry", "pending/" + operation));
    }

    @Test
    void grantCannotBeReplacedOrClearedByAStaleRequest() throws Exception {
        String key = "open/" + worldId + "/1/0";
        await(store.grant(key, null, "first"));
        await(store.grant(key, "first", "second"));
        assertThrows(ExecutionException.class, () -> await(store.grant(key, "first", null)));
        stop();
        assertEquals(Map.of(key, "second"), open().grants());
        await(store.grant(key, "second", null));
        assertNull(persisted("registry", key));
    }

    @ParameterizedTest
    @EnumSource(Status.class)
    @NullSource
    void deliveryPersistsIntentBeforeExecutionAndOnlyReleasesKnownResults(@Nullable Status response) throws Exception {
        var operation = UUID.randomUUID();
        var action = new AtomicInteger();
        var started = new CompletableFuture<Void>();
        var confirmation = new CompletableFuture<Status>();
        var sample = new StackSample(1, "AQ==", 64);
        var slot = new Transfer.Slot(1, sample, 3, sample, 7);
        var plan = new Transfer.Plan("player:" + owner, List.of(slot), 4);
        var pendingKey = "pending/" + operation;
        var history = "operation/" + operation;
        var delivery = access.submit(source, operation, edit -> {
            assertTrue(edit.require(target, 1, true));
            edit.write(source, "stock", 6);
            edit.external(plan, () -> {
                action.incrementAndGet();
                started.complete(null);
                return confirmation;
            });
            return completedFuture(plan.amount());
        });
        String intent;
        try {
            await(CompletableFuture.anyOf(started, delivery.toCompletableFuture()));
            assertTrue(started.isDone());
            assertFalse(delivery.toCompletableFuture().isDone());
            intent = persisted("registry", pendingKey);
            assertNotNull(intent);
            assertNull(persisted(history, "outcome"));
            assertStock(10, 2);
            assertFalse(store.reserveEndpoint(plan.endpoint()));
        } finally {
            if (response == null) {
                confirmation.completeExceptionally(new IOException("模拟端点改槽后失去回执。"));
            } else {
                confirmation.complete(response);
            }
        }
        var result = await(delivery);
        var status = response == null ? Status.UNCERTAIN : response;
        assertEquals(1, action.get());
        assertEquals(new Transfer(operation, status == Status.COMMITTED ? 4 : 0, status), result);
        assertEquals(result, await(access.submit(source, operation, ignored -> fail("端点收到重复交付。"))));
        boolean frozen = status == Status.UNCERTAIN;
        assertEquals(frozen, access.pending(source));
        assertEquals(frozen, access.pending(target));
        assertEquals(!frozen, store.reserveEndpoint(plan.endpoint()));
        int expected = status == Status.COMMITTED ? 6 : 10;
        assertStock(expected, 2);
        stop();
        var restored = open();
        assertStock(expected, 2);
        assertEquals(result, await(access.submit(source, operation, ignored -> fail("重启后重复执行改槽。"))));
        assertEquals(frozen, access.pending(source));
        assertEquals(frozen, access.pending(target));
        assertEquals(!frozen, store.reserveEndpoint(plan.endpoint()));
        if (frozen) {
            assertEquals(List.of(operation), restored.unresolved());
            assertEquals(intent, persisted("registry", pendingKey));
            assertNull(persisted(history, "outcome"));
            var blocked = await(access.submit(target, UUID.randomUUID(), ignored -> fail("未决关联机仍可交付。")));
            assertEquals(Status.REJECTED, blocked.status());
        } else {
            assertTrue(restored.unresolved().isEmpty());
            assertNull(persisted("registry", pendingKey));
            assertNotNull(persisted(history, "outcome"));
            assertEquals(intent, persisted(history, "detail"));
        }
    }

    /**
     * 测试输出包含冲突样本，生产扫描入口只加载本次构建的正式组件。
     *
     * @author zExNocs
     * @date 2026/12/25
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private static final class TestOutputFilter extends TypeExcludeFilter {
        private static final String OUTPUT =
                WorkshopStoreTest.class.getProtectionDomain().getCodeSource().getLocation().toExternalForm();

        @Override
        public boolean match(MetadataReader reader, MetadataReaderFactory factory) throws IOException {
            return reader.getResource().getURL().toExternalForm().startsWith(OUTPUT);
        }
    }
}
