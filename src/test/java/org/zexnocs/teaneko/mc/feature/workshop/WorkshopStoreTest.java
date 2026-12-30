package org.zexnocs.teaneko.mc.feature.workshop;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.text.Component;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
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
import org.junit.jupiter.params.provider.ValueSource;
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
import org.zexnocs.teaneko.mc.core.block.FoliaBlockPersistence;
import org.zexnocs.teaneko.mc.core.block.FoliaBlockService;
import org.zexnocs.teaneko.mc.core.block.FoliaChunkDataFixture;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockInstance;
import org.zexnocs.teaneko.mc.core.block.api.FoliaBlockRemoval;
import org.zexnocs.teaneko.mc.core.block.storage.FoliaBlockField;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.inventory.IFoliaPlayerExchange.Outcome;
import org.zexnocs.teaneko.mc.core.item.FoliaItemStackFixture;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageRequest;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.WorkshopProductionTest.Batch;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshop;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEdit;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopEndpoint;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopObserver;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer.Status;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import org.zexnocs.teaneko.mc.feature.workshop.planter.PlanterCycle;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.PlayerSlots;
import org.zexnocs.teaneko.mc.feature.workshop.transfer.StorageFixture;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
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
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class WorkshopStoreTest {
    private static final NamespacedKey TYPE = new NamespacedKey("teaneko", "test_store");
    private static final StackSample SAMPLE = new StackSample(1, "AQ==", 64);
    private static final IWorkshopRecords FORMAT = new IWorkshopRecords() {
        @Override
        public Set<NamespacedKey> machines() {
            return Set.of(TYPE);
        }

        @Override
        public Map<String, Field<?>> fields(NamespacedKey type) {
            return TYPE.equals(type) ? Map.of("stock", Field.inventory(Integer.class, null, count -> count == 0),
                    "batch", Field.inventory(Batch.class, null, batch -> batch.productCount() == 0),
                    "link", Field.setting(Integer.class), "growth", Field.setting(String.class)) : Map.of();
        }

        @Override
        public boolean matchesSource(UUID entry, UUID source, long revision, WorkshopRequest request) {
            return entry.equals(source) && Set.of("deliver", "withdraw").contains(request.action());
        }

        /** 测试机只存一种物品，机器减量必须等于外部各槽的净增量。 */
        @Override
        public boolean matchesTransfer(String key, @Nullable Object before, Object after, Transfer.Plan plan,
                                       WorkshopRequest request) {
            long change = plan.slots().stream().mapToLong(slot -> slot.afterCount() - slot.beforeCount()).sum();
            return "stock".equals(key) && before instanceof Integer old && old >= 0
                    && after instanceof Integer next && next >= 0 && old - (long) next == change
                    && plan.slots().stream().allMatch(slot ->
                            (slot.before() == null || SAMPLE.equals(slot.before()))
                                    && (slot.after() == null || SAMPLE.equals(slot.after())));
        }
    };

    private final UUID owner = UUID.randomUUID();
    private final UUID archive = UUID.randomUUID();
    private final Map<String, FoliaStorageFact> facts = new ConcurrentHashMap<>();
    private final UUID worldId = UUID.randomUUID();
    private final World world = mock();
    private final RegionScheduler region = mock();
    private final FoliaBlockService blocks = mock();
    private final FoliaExecutionService execution = new FoliaExecutionService(mock());
    private final Player breaker = mock();
    private final FoliaExecutionService siteExecution = mock();
    private ConfigurableApplicationContext context;
    private JdbcTemplate jdbc;
    private WorkshopStore store;
    private WorkshopBinding binding;
    private WorkshopPresence presence;
    private IWorkshop access;
    private UUID sourceTicket;
    private MachineRef source;
    private MachineRef target;

    /** 测试库与本地开发库隔离，三个调度器默认在收到任务后立即发出回调。 */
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
                        "--spring.datasource.url=jdbc:h2:file:" + directory.resolve("store").toString().replace('\\', '/')
                                + ";WRITE_DELAY=0",
                        "--spring.jpa.hibernate.ddl-auto=create-drop",
                        "--teaneko.mc.data-directory=" + directory, "--teaneko.paper.data-directory=" + directory,
                        "--teaneko.plugin.version=MC-1.8.0");
        jdbc = context.getBean(JdbcTemplate.class);
        JavaPlugin plugin = mock();
        Server server = mock();
        AsyncScheduler async = mock();
        GlobalRegionScheduler global = mock();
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
    void prepare(@TempDir Path directory) throws Exception {
        binding = WorkshopArchiveFixture.prepare(directory,
                context.getEnvironment().getRequiredProperty("spring.datasource.url"));
        jdbc.update("delete from general_data where namespace = ?", "teaneko.workshop");
        facts.clear();
        open();
        sourceTicket = UUID.randomUUID();
        source = register(-17, 10, sourceTicket);
        target = register(17, 2, UUID.randomUUID());
    }

    /** 保留 H2 库，丢弃目录、缓存、在线代次和未决端点表，按冷启动顺序恢复。 */
    private WorkshopStore.Recovery open() throws Exception {
        var recovery = restore();
        assertTrue(presence.scanned());
        presence.activate();
        for (var ref : recovery.machines()) {
            assertTrue(presence.register(ref));
            assertTrue(presence.load(ref));
        }
        return recovery;
    }

    private WorkshopStore.Recovery restore() throws Exception {
        context.getBean(ICacheService.class).manualCleanAll();
        var storage = mock(FoliaStorageService.class);
        when(storage.available()).thenReturn(true);
        when(storage.archive()).thenReturn(archive);
        when(storage.run()).thenReturn(UUID.randomUUID());
        when(storage.units()).thenAnswer(ignored -> Set.copyOf(facts.keySet()));
        when(storage.inspect(anyString())).thenAnswer(call -> Optional.ofNullable(facts.get(call.getArgument(0))));
        doAnswer(WorkshopArchiveFixture::publish).when(storage).publishOnce(any(), any());
        store = new WorkshopStore(context.getBean(IEasyDataService.class), List.of(FORMAT), storage, binding,
                context.getBean(DataSource.class));
        presence = new WorkshopPresence(execution, blocks, store);
        ILogger logger = mock();
        var production = new WorkshopProduction(store, List.of(new WorkshopProductionTest.Rule(TYPE, "batch")));
        var transactions = new WorkshopTransactions(store, presence, mock(), execution, production, mock(), logger);
        access = new WorkshopAccess(presence, store, transactions, production, mock(), execution, logger);
        return await(store.restore());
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
        var row = store.codec().encode(ref, 1, Map.of("stock", stock));
        var batch = new WorkshopStore.Batch(owner, ticket, Map.of(), Map.of(ref.instanceId(), row), null);
        var result = await(commit(batch, 1));
        assertEquals(result, store.previous(batch.identity()));
        assertEquals(row.raw(), persisted("registry", "site/" + ref.instanceId()));
        assertTrue(presence.load(ref));
        return ref;
    }

    private CompletionStage<Transfer> commit(WorkshopStore.Batch batch, int amount) {
        var receipt = new Transfer(batch.operation(), amount, Status.COMMITTED);
        return store.serial(owner, () -> store.finish(batch, receipt));
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(10, TimeUnit.SECONDS);
    }

    /** 失去查询资格或尚未受理时，不能凭空得到原操作的终态。 */
    private static void assertNotAdmitted(CompletionStage<Transfer> stage) {
        var error = assertThrows(ExecutionException.class, () -> await(stage));
        assertInstanceOf(RejectedExecutionException.class, error.getCause());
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
    void missingPlayerPlanCannotBecomeAnInternalWrite() throws Exception {
        var request = WorkshopRequest.of(UUID.randomUUID(), "withdraw");
        var result = await(access.submit(source, request, edit -> edit.withdraw(SAMPLE, 1).thenApply(actual -> {
            assertEquals(0, actual);
            edit.write(source, "stock", 9);
            return 1;
        })));
        assertEquals(new Transfer(request.opId(), 0, Status.REJECTED), result);
        assertEquals(result, await(access.submit(source, request, ignored -> fail("重复执行缺少外部计划的请求。"))));
        assertTrue(facts.isEmpty());
        assertStock(10, 2);
    }

    /** 设置允许离线更新，任何未绑定实物代次的跨机存量变化都必须按原号明确拒绝。 */
    @Test
    void onlineProofIsMandatoryForStockButNotRelationsOrNamesakeSettings() throws Exception {
        long epoch = access.loadEpoch(target);
        assertTrue(epoch >= 0);
        assertTrue(presence.unload(target));
        assertTrue(access.loadEpoch(target) < 0);
        for (boolean loaded : List.of(false, true)) {
            if (loaded) {
                assertTrue(presence.load(target));
                assertTrue(access.loadEpoch(target) >= 0 && access.loadEpoch(target) != epoch);
            }
            var request = WorkshopRequest.of(UUID.randomUUID(), "move");
            var result = await(access.submit(source, request, edit -> {
                assertTrue(edit.require(target, 1, false));
                edit.write(source, "stock", 9);
                edit.write(target, "stock", 3);
                return completedFuture(1);
            }));
            assertEquals(new Transfer(request.opId(), 0, Status.REJECTED), result);
            assertEquals(result, await(access.submit(source, request, ignored -> fail("拒绝后重复执行移交。"))));
            assertStock(10, 2);
        }
        assertTrue(presence.unload(target));
        var link = WorkshopRequest.of(UUID.randomUUID(), "detach");
        var changed = await(access.submit(source, link, edit -> {
            edit.write(target, "growth", "独立设置");
            edit.write(target, "link", 0);
            return completedFuture(1);
        }));
        assertEquals(Status.COMMITTED, changed.status());
        assertEquals("独立设置", access.read(target, "growth", String.class, ""));
        assertStock(10, 2);
        assertTrue(access.ready());
    }

    /** 业务不支持或试算错误时，端点从未占用。下一笔原号不同且合法的交付仍然可用。 */
    @Test
    void unapprovedSourceOrInvalidPlanRejectsBeforeReservationAndDoesNotStopOtherMachines() throws Exception {
        var address = "container:" + UUID.randomUUID();
        var one = new Transfer.Slot(0, null, 0, SAMPLE, 1);
        var plan = new Transfer.Plan(address, List.of(one), 1);
        var mixed = new Transfer.Plan(address, List.of(one,
                new Transfer.Slot(1, null, 0, new StackSample(1, "Ag==", 64), 1)), 2);
        var reverse = new Transfer.Plan(address, List.of(new Transfer.Slot(1, null, 0, SAMPLE, 2),
                new Transfer.Slot(2, SAMPLE, 1, null, 0)), 1);
        for (var test : List.of("未授权", "混品", "反向槽", "来源未绑定", "实存不符")) {
            var selected = switch (test) {
                case "混品" -> mixed;
                case "反向槽" -> reverse;
                default -> plan;
            };
            var request = WorkshopRequest.of(UUID.randomUUID(), test.equals("未授权") ? "unknown" : "deliver");
            var endpoint = new Endpoint(request.opId(), selected);
            var result = await(access.submit(source, request, edit -> {
                if (test.equals("来源未绑定")) {
                    edit.write(target, "stock", 1);
                } else {
                    edit.write(source, "stock", test.equals("实存不符") ? 8 : 10 - selected.amount());
                }
                edit.external(selected, endpoint);
                return completedFuture(selected.amount());
            }));
            assertEquals(new Transfer(request.opId(), 0, Status.REJECTED), result);
            assertFalse(endpoint.started.isDone());
            assertFalse(endpoint.releaseStarted.isDone());
            assertTrue(facts.isEmpty());
            assertNull(persisted("registry", "pending/" + request.opId()));
            assertEquals(result, await(access.submit(source, request, ignored -> fail("拒绝的交付重复试算。"))));
            assertTrue(access.ready());
            assertStock(10, 2);
        }
        var next = WorkshopRequest.of(UUID.randomUUID(), "deliver", address, "1");
        var endpoint = new Endpoint(next.opId(), plan);
        var valid = access.submit(source, next, edit -> {
            edit.write(source, "stock", 9);
            edit.external(plan, endpoint);
            return completedFuture(1);
        });
        endpoint.respond(await(endpoint.started), Status.COMMITTED);
        assertEquals(new Transfer(next.opId(), 1, Status.COMMITTED), await(valid));
        assertStock(9, 2);
        await(access.drain());
        stop();
        open();
        assertStock(9, 2);
        assertTrue(access.ready());
    }

    /** 查账不能越过同主尚未落库的试算。现场条件只验证入口，未通过时按原号明确拒绝。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void automaticStartRechecksItsSiteAndRecoversOnlyTheOriginalRequest(boolean ready) throws Exception {
        var operation = UUID.randomUUID();
        var request = WorkshopRequest.of(operation, "industry.start", "本次开批");
        var machine = source.instanceId();
        assertTrue(await(access.receipt(owner, machine, request)).isEmpty());
        var quoted = new CompletableFuture<Void>();
        var gate = new CompletableFuture<Integer>();
        var actual = access.submit(source, request, edit -> {
            assertTrue(edit.require(target, 1, true));
            edit.requireSite(block -> block.getX() == -17);
            edit.requireSite(Block::isBlockPowered);
            edit.write(source, "stock", 9);
            quoted.complete(null);
            return gate;
        });
        var body = world.getBlockAt(-17, 64, 0);
        CompletionStage<Optional<Transfer>> lookup;
        try {
            await(quoted);
            lookup = access.receipt(owner, machine, request);
            assertFalse(lookup.toCompletableFuture().isDone());
            when(body.getX()).thenReturn(-17);
            when(body.isBlockPowered()).thenReturn(ready);
        } finally {
            gate.complete(1);
        }
        var expected = new Transfer(operation, ready ? 1 : 0, ready ? Status.COMMITTED : Status.REJECTED);
        assertEquals(expected, await(actual));
        assertEquals(Optional.of(expected), await(lookup));
        verify(body).isBlockPowered();
        assertStock(ready ? 9 : 10, 2);
        await(access.drain());
        stop();
        restore();
        var cold = access.receipt(owner, machine, request);
        assertTrue(presence.scanned());
        assertFalse(cold.toCompletableFuture().isDone());
        presence.activate();
        assertEquals(Optional.of(expected), await(cold));
        var conflict = WorkshopRequest.of(operation, "industry.start", "另一批");
        var error = assertThrows(ExecutionException.class, () -> await(access.receipt(owner, machine, conflict)));
        assertInstanceOf(WorkshopJournal.Conflict.class, error.getCause());
        assertTrue(access.ready());
    }

    @Test
    void twoRegionsCommitOnceAndReplayAfterRestart() throws Exception {
        var operation = UUID.randomUUID();
        var request = WorkshopRequest.of(operation, "move", target.instanceId().toString(), "7");
        var registration = new WorkshopStore.Batch(owner, sourceTicket, Map.of(),
                Map.of(source.instanceId(), store.current(source)), null);
        var gate = new CompletableFuture<Integer>();
        var first = access.submit(source, request, edit -> {
            assertTrue(edit.require(target, 1, true));
            edit.write(source, "stock", edit.read(source, "stock", Integer.class, 0) - 7);
            edit.write(target, "stock", edit.read(target, "stock", Integer.class, 0) + 7);
            return gate;
        });
        var duplicate = access.submit(source, request, ignored -> fail("同号操作重复执行。"));
        try {
            assertFalse(duplicate.toCompletableFuture().isDone());
            assertConflict(WorkshopRequest.of(operation, "withdraw", target.instanceId().toString(), "7"));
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
        assertConflict(WorkshopRequest.of(operation, "move", target.instanceId().toString(), "6"));
        assertEquals(receipt, await(access.submit(source, request, ignored -> fail("重启后重放了交付。"))));
        var other = new WorkshopJournal.Identity(UUID.randomUUID(), null, source.instanceId(), false, request);
        assertThrows(WorkshopJournal.Conflict.class, () -> store.previous(other));
    }

    /** 在途请求和冷启动后复读的声明都必须拒绝冒用原号，冲突不能关停其他请求。 */
    private void assertConflict(WorkshopRequest request) {
        var conflict = access.submit(source, request, ignored -> fail("同号不同请求仍进入试算。"));
        var failure = assertThrows(ExecutionException.class, () -> await(conflict));
        assertInstanceOf(WorkshopJournal.Conflict.class, failure.getCause());
        assertTrue(access.ready());
    }

    /** 错误的收集器先给目标入账，扣取失败或写回旧库存后仍报成功。核对数据库、冷启及原号重提。 */
    @ParameterizedTest
    @ValueSource(strings = {"超量", "覆盖", "正常"})
    void productionTransferPersistsBothSidesOrNeither(String mode) throws Exception {
        var ready = new Batch(Long.MAX_VALUE, SAMPLE, 4);
        var seed = WorkshopRequest.of(UUID.randomUUID(), "produce");
        assertEquals(Status.COMMITTED, await(access.submit(source, seed, edit -> {
            edit.write(source, "batch", ready);
            return completedFuture(4);
        })).status());
        int amount = mode.equals("超量") ? 5 : 2;
        var request = WorkshopRequest.of(UUID.randomUUID(), "collect", source.instanceId().toString(),
                Integer.toString(amount));
        boolean success = mode.equals("正常");
        var expected = new Transfer(request.opId(), success ? amount : 0, success ? Status.COMMITTED : Status.REJECTED);
        assertEquals(expected, await(access.submit(target, request, edit -> {
            var offer = edit.offer(source);
            assertNotNull(offer);
            edit.write(target, "stock", 2 + amount);
            edit.write(source, "link", 7);
            assertEquals(amount <= 4, edit.take(offer, amount));
            if (mode.equals("覆盖")) {
                edit.write(source, "batch", ready);
            }
            return completedFuture(amount);
        })));
        assertStock(10, success ? 4 : 2);
        var rows = store.snapshot(owner);
        stop();
        assertTrue(open().grants().isEmpty());
        assertEquals(expected, await(access.submit(target, request, ignored -> fail("重启后再次收集了成品。"))));
        assertEquals(rows, store.snapshot(owner));
        assertStock(10, success ? 4 : 2);
        assertEquals(new Batch(Long.MAX_VALUE, SAMPLE, success ? 2 : 4), store.current(source).fields().get("batch"));
        assertEquals(success ? 7 : -1, access.read(source, "link", Integer.class, -1));
        assertEquals(success ? 3 : 2, access.revision(source));
        assertEquals(success ? 2 : 1, access.revision(target));
        assertFalse(access.pending(source));
        assertFalse(access.pending(target));
    }

    @Test
    void removalAfterRequireAllowsSnapshotReadButRejectsOnlyThisRequest() throws Exception {
        var request = WorkshopRequest.of(UUID.randomUUID(), "move", target.instanceId().toString(), "1");
        var required = new CompletableFuture<Void>();
        var resume = new CompletableFuture<Void>();
        var pending = access.submit(source, request, edit -> {
            assertTrue(edit.require(target, 1, true));
            required.complete(null);
            return resume.thenApply(ignored -> {
                assertEquals(2, edit.read(target, "stock", Integer.class, -1));
                edit.write(source, "stock", 9);
                edit.write(target, "stock", 3);
                return 1;
            });
        });
        var rejected = new Transfer(request.opId(), 0, Status.REJECTED);
        try {
            await(required);
            assertTrue(presence.breaking(store.current(target)));
            resume.complete(null);
            assertEquals(rejected, await(pending));
        } finally {
            resume.complete(null);
            presence.cancelBreak(target);
        }
        assertTrue(access.ready());
        assertFalse(access.pending(target));
        assertEquals(rejected, await(access.submit(source, request, ignored -> fail("撤销拆机后重跑了原号。"))));
        assertStock(10, 2);
    }

    @Test
    void staleSecondMachineRollsBackFirstAndReceipt() throws Exception {
        var rows = store.snapshot(owner);
        var ids = rows.keySet().stream().sorted().toList();
        var first = rows.get(ids.getFirst());
        var last = rows.get(ids.getLast());
        var stale = store.codec().encode(last.ref(), 1, Map.of("stock", 99));
        var changed = store.codec().encode(first.ref(), 2, Map.of("stock", 0));
        var batch = new WorkshopStore.Batch(owner, UUID.randomUUID(),
                Map.of(ids.getFirst(), first, ids.getLast(), stale), Map.of(ids.getFirst(), changed), null);
        assertThrows(ExecutionException.class, () -> await(commit(batch, 1)));
        assertStock(10, 2);
        assertEquals(rows, store.snapshot(owner));
        assertNull(persisted("operation/" + batch.operation(), "outcome"));
        assertNull(store.previous(batch.identity()));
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
    private WorkshopSites restoreSites(Path path, IWorkshopObserver observer) throws Exception {
        stop();
        var records = restore();
        var events = new WorkshopEvents(execution, blocks, presence, mock());
        events.start(List.of(observer));
        var production = new WorkshopProduction(store, List.of());
        var transactions = new WorkshopTransactions(store, presence, events, execution, production, mock(), mock());
        var persistence = mock(FoliaBlockPersistence.class);
        when(persistence.checkpoint(any(), any(), any(), anyString(), any(), any())).thenReturn(completedFuture(true));
        var claims = mock(WorkshopClaims.class);
        when(claims.wrench(breaker)).thenReturn(true);
        when(claims.sample(TYPE)).thenReturn(SAMPLE);
        when(claims.fits(breaker, SAMPLE)).thenReturn(true);
        when(breaker.getName()).thenReturn("拆机者");
        var connection = new FoliaOnlinePlayerRef(owner, breaker.getName(), UUID.randomUUID());
        doAnswer(call -> {
            BiConsumer<FoliaOnlinePlayerRef, Player> action = call.getArgument(1);
            action.accept(connection, breaker);
            return true;
        }).when(siteExecution).visitOwnedPlayer(any(), any());
        doReturn(CompletableFuture.failedStage(new CancellationException("测试世界暂未加载。")))
                .when(siteExecution).runAtBlock(any(), any());
        var sites = new WorkshopSites(store, events, transactions, production, presence, blocks, persistence,
                siteExecution, mock(), claims, path.toString());
        sites.restore(records);
        events.scanned();
        return sites;
    }

    /** 退役需解绑关联机。新拆机不得抢先落旧修订，已落盘的两张旧标记则各自以原修订结案。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void linkedRemovalsPreserveTheRevisionOfEachPhysicalMarker(boolean recovering, @TempDir Path directory)
            throws Exception {
        var anchors = new FoliaBlockField<>(new NamespacedKey("teaneko", "workshop/site"), PersistentDataType.STRING);
        try (var fixture = new FoliaChunkDataFixture(2, 1)) {
            var left = fixture.block(34, 64, 19, Material.GLASS);
            var right = fixture.block(35, 64, 19, Material.GLASS);
            var first = new MachineRef(FoliaBlockPosition.capture(left), TYPE, UUID.randomUUID(), owner);
            var second = new MachineRef(FoliaBlockPosition.capture(right), TYPE, UUID.randomUUID(), owner);
            var one = new FoliaBlockInstance(TYPE, first.instanceId(), Material.GLASS);
            var two = new FoliaBlockInstance(TYPE, second.instanceId(), Material.GLASS);
            var markers = new HashMap<MachineRef, WorkshopAnchor>();
            for (var ref : List.of(first, second)) {
                var ticket = UUID.randomUUID();
                var row = store.codec().encode(ref, 1, Map.of());
                await(commit(new WorkshopStore.Batch(owner, ticket, Map.of(), Map.of(ref.instanceId(), row), null), 1));
                var anchor = new WorkshopAnchor(ref, recovering ? UUID.randomUUID() : ticket, recovering ? 1 : 0);
                markers.put(ref, anchor);
                anchors.write(fixture.chunk, ref.position(), anchor.encode());
            }
            when(blocks.find(left)).thenReturn(recovering ? Optional.empty() : Optional.of(one));
            when(blocks.find(right)).thenReturn(recovering ? Optional.empty() : Optional.of(two));
            var retired = new CompletableFuture<Void>();
            IWorkshopObserver observer = new IWorkshopObserver() {
                @Override
                public void changed(MachineRef ref, Change change) {
                    if (ref.equals(first) && change == Change.REMOVED) {
                        retired.complete(null);
                    }
                }

                @Override
                public void removing(MachineRef ref, IWorkshopEdit edit) {
                    var member = ref.equals(first) ? second : first;
                    if (store.current(member) != null) {
                        assertEquals(0, edit.read(member, "link", Integer.class, 0));
                        edit.write(member, "link", 0);
                    }
                }
            };
            try (var sites = restoreSites(directory, observer)) {
                sites.scan(fixture.chunk);
                if (recovering) {
                    await(access.drain());
                    for (var marker : markers.values()) {
                        assertTrue(store.retiredBy(marker.ref().instanceId(), marker.operation()));
                        assertNull(persisted("registry", "site/" + marker.ref().instanceId()));
                    }
                    return;
                }
                // 夹具世界独立于执行域，首次核验后的实物由下一次加载回调接回。
                sites.loaded(left, one);
                sites.loaded(right, two);
                var actor = breaker;
                when(actor.isOnline()).thenReturn(true);
                when(actor.getUniqueId()).thenReturn(owner);
                when(actor.getGameMode()).thenReturn(GameMode.SURVIVAL);
                var eye = new Location(left.getWorld(), 34.5, 65.5, 19.5);
                when(actor.getEyeLocation()).thenReturn(eye);
                var gate = new CompletableFuture<Void>();
                store.serial(owner, () -> gate);
                try {
                    assertTrue(sites.beginBreak(left, one, actor, ignored -> true));
                    assertTrue(sites.verifyBreak(left, one, actor));
                    when(left.getType()).thenReturn(Material.AIR);
                    when(blocks.find(left)).thenReturn(Optional.empty());
                    sites.removed(left, one, FoliaBlockRemoval.PLAYER_BREAK);
                    assertFalse(sites.beginBreak(right, two, actor, ignored -> true));
                    assertEquals(markers.get(second).encode(),
                            anchors.read(fixture.chunk, second.position()).orElseThrow());
                } finally {
                    gate.complete(null);
                }
                await(retired);
                assertEquals(2, access.revision(second));
                assertTrue(sites.beginBreak(right, two, actor, ignored -> true));
                assertTrue(sites.verifyBreak(right, two, actor));
                when(right.getType()).thenReturn(Material.AIR);
                when(blocks.find(right)).thenReturn(Optional.empty());
                sites.removed(right, two, FoliaBlockRemoval.PLAYER_BREAK);
                await(access.drain());
                assertTrue(store.retired(first.instanceId()));
                assertTrue(store.retired(second.instanceId()));
            }
        }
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
                edit.write(source, "link", edit.read(source, "link", Integer.class, 10) - 1);
            }
        };
        try (var fixture = new FoliaChunkDataFixture(2, 1)) {
            var block = fixture.block(34, 64, 19, Material.GLASS);
            var actor = breaker;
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
                assertTrue(sites.verifyBreak(block, instance, actor));
                when(block.getType()).thenReturn(Material.AIR);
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
                assertEquals(9, access.read(source, "link", Integer.class, -1));
                assertEquals(10, access.read(source, "stock", Integer.class, -1));
            }
            try (var sites = restoreSites(directory, observer)) {
                // 数据库已有正式退役凭证。断档时若旧标还在，复核同号后只清标，保留新出现的普通块。
                when(block.getType()).thenReturn(Material.STONE);
                // 数据库回读在工作线程完成，方块回访交给持有该区块的夹具线程。
                var visit = new CompletableFuture<Consumer<Block>>();
                var cleared = new CompletableFuture<Void>();
                doAnswer(call -> {
                    visit.complete(call.getArgument(1));
                    return cleared;
                }).when(siteExecution).runAtBlock(eq(ref.position()), any());
                sites.scan(fixture.chunk);
                await(visit).accept(block);
                cleared.complete(null);
                sites.scan(fixture.chunk);
                assertTrue(fixture.chunk.getPersistentDataContainer().getKeys().isEmpty());
                assertTrue(store.retired(ref.instanceId()));
                assertEquals(Material.STONE, block.getType());
                verify(block, never()).setType(any());
                verify(block, never()).setType(any(), anyBoolean());
                assertEquals(1, removals.get());
                assertEquals(9, access.read(source, "link", Integer.class, -1));
                assertEquals(10, access.read(source, "stock", Integer.class, -1));
                when(block.getType()).thenReturn(Material.AIR);
                var ticket = UUID.randomUUID();
                assertTrue(sites.reserve(block, actor, TYPE, ticket));
                sites.abort(ref.position(), ticket, false);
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
        assertNotAdmitted(access.submit(source, WorkshopRequest.of(UUID.randomUUID(), "early"),
                edit -> fail("补扫期间不能提前打开写入口。")));
        assertStock(10, 2);
        events.scanned();
        events.scanned();
        assertTrue(access.ready());
        verify(listener).ready();
        var changed = await(access.submit(source, WorkshopRequest.of(UUID.randomUUID(), "first", "9"), edit -> {
            assertTrue(edit.requireLoadedSet());
            assertTrue(presence.load(target));
            edit.write(source, "stock", 1);
            return completedFuture(1);
        }));
        assertEquals(Status.REJECTED, changed.status());
        assertStock(10, 2);
        var next = await(access.submit(source, WorkshopRequest.of(UUID.randomUUID(), "first", "1"), edit -> {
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
    void removingAnEmptyMachineCannotConsumeAnotherMachinesStock() {
        var ref = new MachineRef(source.position(), TYPE, UUID.randomUUID(), owner);
        var request = WorkshopRequest.of(UUID.randomUUID(), "remove");
        var identity = new WorkshopJournal.Identity(owner, null, ref.instanceId(), true, request);
        var empty = store.codec().initial(ref);
        var edit = new WorkshopEdit(identity, empty, null, presence, store, execution, mock(),
                new WorkshopProduction(store, List.of()));
        edit.write(target, "stock", 1);
        var failure = assertThrows(IllegalStateException.class, () -> edit.seal(true));
        assertTrue(failure.getMessage().contains("拆机"));
        assertStock(10, 2);
    }

    @Test
    void emptyOfferFromDuePlanterPreventsAnotherMachineFromClaimingFirstStock() {
        var row = store.current(source);
        var state = mock(PlanterCycle.State.class);
        when(state.nextAt()).thenReturn(1L);
        var loaded = new MachineRecord(target, 1, Map.of("growth", state), "尚待结算的盆");
        var directory = mock(WorkshopStore.class);
        when(directory.current(target)).thenReturn(loaded);
        var request = WorkshopRequest.of(UUID.randomUUID(), "first", "1");
        var identity = new WorkshopJournal.Identity(owner, null, source.instanceId(), false, request);
        var cycle = mock(PlanterCycle.class);
        when(cycle.machines()).thenReturn(Set.of(target.type()));
        when(cycle.field()).thenReturn("growth");
        when(cycle.type()).thenReturn(PlanterCycle.State.class);
        var codec = mock(WorkshopCodec.class);
        when(directory.codec()).thenReturn(codec);
        doReturn(PlanterCycle.State.class).when(codec).inventoryType(target.type(), "growth");
        var production = new WorkshopProduction(directory, List.of(cycle));
        var edit = new WorkshopEdit(identity, row, null, presence, directory, execution, mock(), production);
        assertTrue(edit.current());
        assertNull(edit.offer(target));
        assertEquals(presence.epoch(target), edit.epochs().get(target));
        assertFalse(edit.current());
    }

    private Player ownerAtSource() {
        var player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getUniqueId()).thenReturn(owner);
        when(world.getUID()).thenReturn(worldId);
        when(player.getEyeLocation()).thenReturn(new Location(world, -16.5, 65.5, 0.5));
        return player;
    }

    /** 两名玩家持有同一业务号，第一人已认领后关闸，排空必须等原票，重启只发布这一人的原文。 */
    @ParameterizedTest
    @ValueSource(strings = {"领取", "双槽换物", "按量换物", "主手", "双手", "双手释放失败"})
    void exchangeExcludesOtherPlayersAndSurvivesDrain(String action) throws Exception {
        var player = ownerAtSource();
        var actor = new FoliaOnlinePlayerRef(owner, "首次领取", UUID.randomUUID());
        var other = mock(Player.class);
        var visitor = new FoliaOnlinePlayerRef(UUID.randomUUID(), "重复领取", UUID.randomUUID());
        when(other.isOnline()).thenReturn(true);
        when(other.getUniqueId()).thenReturn(visitor.uuid());
        var slots = mock(PlayerSlots.class);
        var start = new CompletableFuture<Endpoint>();
        var outputs = List.of(mock(ItemStack.class));
        when(slots.exchange(any(), eq(-1), isNull(), eq(outputs))).thenAnswer(call ->
                Transfer.Plan.exchange("player:" + call.getArgument(0, Player.class).getUniqueId(),
                        List.of(new Transfer.Slot(0, null, 0, SAMPLE, 1)), 1, -1));
        when(slots.endpoint(any(), any(), any(), any(), any())).thenAnswer(call -> {
            var endpoint = new Endpoint(call.getArgument(2), call.getArgument(3));
            start.complete(endpoint);
            return endpoint;
        });
        var exchange = new WorkshopTransactions(store, presence, mock(), execution, mock(), slots, mock());
        var key = UUID.randomUUID();
        String payload = "业务依据|" + UUID.randomUUID();
        var fake = WorkshopRequest.of(UUID.randomUUID(), action.equals("领取") || action.endsWith("换物")
                ? WorkshopJournal.EXCHANGE : WorkshopJournal.DEBIT, payload);
        assertNotAdmitted(access.submit(source, fake, ignored -> fail("机器请求冒用玩家业务号。")));
        CompletionStage<Outcome> first;
        if (action.equals("领取")) {
            first = exchange.exchange(player, actor, key, payload, -1, null, outputs, Player::isOnline);
        } else {
            var items = new FoliaItemStackFixture();
            var stack = items.stack(Material.OAK_FENCE_GATE, 9, Map.of(TYPE, "架"));
            if (action.equals("双槽换物")) {
                var hand = items.stack(Material.WHEAT_SEEDS, 1, Map.of(TYPE, "原件"));
                var output = items.stack(Material.WHEAT_SEEDS, 1, Map.of(TYPE, "产物"));
                var inventory = mock(PlayerInventory.class);
                when(player.getInventory()).thenReturn(inventory);
                when(inventory.getHeldItemSlot()).thenReturn(7);
                when(inventory.getItem(7)).thenReturn(hand);
                when(inventory.getItem(24)).thenReturn(stack);
                when(slots.exchange(player, 7, hand, 24, stack, output)).thenCallRealMethod();
                try (var factory = mockStatic(ItemStack.class)) {
                    factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(call ->
                            items.restore(call.getArgument(0)));
                    first = exchange.exchange(player, actor, key, payload, 7, hand, 24, stack, output, Player::isOnline);
                }
            } else if (action.equals("按量换物")) {
                var output = items.stack(Material.WHEAT_SEEDS, 1, Map.of(TYPE, "产物"));
                var contents = new ItemStack[36];
                contents[5] = stack.asQuantity(2);
                contents[35] = stack;
                var inventory = mock(PlayerInventory.class);
                when(player.getInventory()).thenReturn(inventory);
                when(inventory.getStorageContents()).thenReturn(contents);
                when(inventory.getMaxStackSize()).thenReturn(64);
                when(inventory.getItem(5)).thenReturn(contents[5]);
                when(inventory.getItem(35)).thenReturn(contents[35]);
                when(slots.exchange(eq(player), any(), eq(3), eq(output))).thenCallRealMethod();
                var costs = Map.of(35, stack.clone(), 5, contents[5].clone());
                assertEquals(Outcome.REJECTED, await(exchange.exchange(player, actor, key, payload, costs,
                        4, output, Player::isOnline)));
                first = exchange.exchange(player, actor, key, payload, costs, 3, output, Player::isOnline);
            } else if (action.startsWith("双手")) {
                var tool = items.stack(Material.STICK, 1, Map.of(TYPE, "杖"));
                when(slots.debit(eq(player), eq(40), any(), eq(9), eq(7), any(), eq(1))).thenAnswer(call -> {
                    StackSample rack = call.getArgument(2);
                    StackSample wand = call.getArgument(5);
                    return Transfer.Plan.debit("player:" + owner,
                            List.of(new Transfer.Slot(40, rack, 9, rack, 8), new Transfer.Slot(7, wand, 1, null, 0)));
                });
                first = exchange.debit(player, actor, key, payload, 40, stack, 7, tool, Player::isOnline);
            } else {
                when(slots.debit(eq(player), eq(7), any(), eq(9))).thenAnswer(call -> {
                    StackSample rack = call.getArgument(2);
                    return Transfer.Plan.debit("player:" + owner, List.of(new Transfer.Slot(7, rack, 9, rack, 8)));
                });
                first = exchange.debit(player, actor, key, payload, 7, stack, Player::isOnline);
            }
        }
        var endpoint = await(start);
        try {
            var permit = await(endpoint.started);
            assertTrue(permit.claim());
            assertTrue(exchange.pending(key));
            assertTrue(exchange.committed(key).isEmpty());
            var duplicate = await(exchange.exchange(other, visitor, key, "另一依据", -1, null, outputs, Player::isOnline));
            assertEquals(Outcome.REJECTED, duplicate);
            var drain = access.drain().toCompletableFuture();
            assertFalse(drain.isDone());
            var released = new CompletableFuture<Void>();
            endpoint.releaseExit = released;
            endpoint.respond(permit, Status.COMMITTED);
            assertEquals(Status.COMMITTED, await(endpoint.releaseStarted));
            assertFalse(first.toCompletableFuture().isDone());
            assertFalse(drain.isDone());
            if (action.equals("双手释放失败")) {
                released.completeExceptionally(new IOException("模拟成交后玩家保护未释放。"));
                assertEquals(Outcome.UNCERTAIN, await(first));
                assertThrows(ExecutionException.class, () -> await(drain));
            } else {
                released.complete(null);
                assertEquals(Outcome.COMMITTED, await(first));
                await(drain);
            }
        } finally {
            endpoint.confirmation.cancel(false);
        }
        stop();
        restore();
        var restarted = new WorkshopTransactions(store, presence, mock(), execution, mock(), slots, mock());
        var recovered = restarted.restored().thenApply(ignored -> {
            assertTrue(restarted.ready(), "区块先加载时必须能在首次恢复回调中直接核销原票。");
            return restarted.committed(key);
        }).toCompletableFuture();
        assertFalse(recovered.isDone());
        assertTrue(presence.scanned());
        assertFalse(recovered.isDone(), "机器关系尚未开放，不得提前唤醒玩家交付。");
        presence.activate();
        assertEquals(Optional.of(payload), await(recovered));
        var repeated = await(restarted.exchange(other, visitor, key, "另一依据", -1, null, outputs, Player::isOnline));
        assertEquals(Outcome.REJECTED, repeated);
        assertStock(10, 2);
        await(access.drain());
    }

    /** 在掉线后更新物品名称和说明，核对重试、争领和释放失败时背包收到的仍是原样一件。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void returnOneMachineToItsOwnerOnlyOnce(boolean releaseFailure, @TempDir Path directory) throws Exception {
        var actor = new FoliaOnlinePlayerRef(owner, "拆机者", UUID.randomUUID());
        var player = ownerAtSource();
        var inventory = mock(PlayerInventory.class);
        var data = mock(PersistentDataContainer.class);
        var stored = new HashMap<NamespacedKey, String>();
        var slots = new ItemStack[1];
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.hasPermission(WorkshopClaims.PERMISSION)).thenReturn(true);
        when(player.getInventory()).thenReturn(inventory);
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(data.get(any(), eq(PersistentDataType.STRING))).thenAnswer(call -> stored.get(call.getArgument(0)));
        doAnswer(call -> stored.put(call.getArgument(0), call.getArgument(2)))
                .when(data).set(any(), eq(PersistentDataType.STRING), anyString());
        when(inventory.getMaxStackSize()).thenReturn(64);
        when(inventory.getStorageContents()).thenAnswer(call -> slots.clone());
        when(inventory.getItem(0)).thenAnswer(call -> slots[0]);
        doAnswer(call -> slots[0] = call.getArgument(1)).when(inventory).setItem(eq(0), any());

        var stacks = new FoliaItemStackFixture();
        var machine = stacks.stack(Material.GLASS, 1, Map.of(TYPE, "原组件"));
        machine.editMeta(meta -> {
            meta.itemName(Component.text("原机名"));
            meta.lore(List.of(Component.text("原说明")));
        });
        var updated = machine.clone();
        updated.editMeta(meta -> {
            meta.itemName(Component.text("新机名"));
            meta.lore(List.of(Component.text("新说明")));
        });
        var items = mock(IFoliaItemRegistry.class);
        when(items.create(TYPE, 1)).thenReturn(machine);
        when(items.keyOf(any())).thenAnswer(call -> {
            if (call.getArgument(0, ItemStack.class).getType() != Material.GLASS) {
                throw new IllegalArgumentException("原机型的物品材质已失效。");
            }
            return Optional.of(TYPE);
        });
        var tasks = mock(FoliaExecutionService.class);
        doAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            try (var factory = mockStatic(ItemStack.class)) {
                factory.when(() -> ItemStack.deserializeBytes(any())).thenAnswer(read -> {
                    byte[] bytes = read.getArgument(0);
                    if (bytes.length == 1 && bytes[0] == 0) {
                        throw new RuntimeException(new IOException("旧样品压缩数据损坏。"));
                    }
                    return stacks.restore(bytes);
                });
                return completedFuture(action.apply(player));
            }
        }).when(tasks).supplyForPlayer(eq(actor), any());
        doCallRealMethod().when(tasks).runForPlayer(eq(actor), any());
        var disk = new StorageFixture();
        var unit = "p1|" + owner + "|world/players/data/" + owner + ".dat";
        doAnswer(call -> new FoliaStorageRequest.Target(unit, unit + "#" + call.getArgument(1)))
                .when(disk.bridge).player(eq(owner), anyString());
        doAnswer(call -> {
            var before = StorageFixture.before(call.getArgument(0));
            facts.put(unit, before);
            if (before.sequence() == 1) {
                slots[0] = machine.asQuantity(64);
            }
            return completedFuture(Optional.of(before));
        }).when(disk.bridge).capture(any());
        doAnswer(call -> {
            BooleanSupplier apply = call.getArgument(1);
            assertTrue(apply.getAsBoolean());
            var after = StorageFixture.after(call.getArgument(0));
            facts.put(unit, after);
            return completedFuture(Optional.of(after));
        }).when(disk.bridge).apply(any(), any());
        var players = new PlayerSlots(mock(), tasks, disk.storage);
        var transactions = new WorkshopTransactions(store, presence, mock(), tasks, mock(), players, mock());
        var claims = new WorkshopClaims(store, presence, transactions, tasks, items, players, mock(), directory.toString());
        var messages = FoliaMessages.bundled("workshop-return");
        claims.verifying(actor);
        verify(player).sendMessage(Component.text(messages.text("workshop.return.verifying")));
        var old = register(35, 0, UUID.randomUUID());
        WorkshopReturn receipt;
        try (var factory = mockStatic(ItemStack.class)) {
            factory.when(() -> ItemStack.deserializeBytes(any()))
                    .thenAnswer(read -> stacks.restore(read.getArgument(0))).thenReturn(updated);
            receipt = new WorkshopReturn(archive, old, 1, UUID.randomUUID(), owner, claims.sample(TYPE));
            assertThrows(IllegalStateException.class, () -> claims.sample(TYPE));
        }
        var removal = new WorkshopStore.Batch(WorkshopJournal.retirement(receipt),
                Map.of(old.instanceId(), store.current(old)), Map.of(), old.instanceId());
        await(commit(removal, 1));
        assertNotAdmitted(access.submit(source, receipt.request(UUID.randomUUID()), edit -> fail("扩展冒领机器。")));
        var stranger = new FoliaOnlinePlayerRef(UUID.randomUUID(), "其他人", UUID.randomUUID());
        assertEquals(messages.text("workshop.return.empty"), await(claims.claim(stranger)));
        var disconnected = new FoliaOnlinePlayerRef(owner, "旧连接", UUID.randomUUID());
        doReturn(CompletableFuture.failedStage(new CancellationException("旧连接已失效。")))
                .when(tasks).supplyForPlayer(eq(disconnected), any());
        assertEquals(messages.text("workshop.return.pending"), await(claims.claim(disconnected)));
        when(items.create(TYPE, 1)).thenReturn(updated);
        slots[0] = machine.asQuantity(64);
        assertEquals(messages.text("workshop.return.pending"), await(claims.claim(actor)));
        assertTrue(facts.isEmpty());
        slots[0] = null;
        assertEquals(messages.text("workshop.return.pending"), await(claims.claim(actor)));
        assertFalse(facts.get(unit).applied());
        assertEquals(receipt.encode(), persisted("registry", "return/" + receipt.removal()));
        assertTrue(stored.isEmpty());

        WorkshopReturn held = null;
        if (releaseFailure) {
            slots[0] = null;
            doReturn(CompletableFuture.failedStage(new IOException("模拟原生端点释放失败。")))
                    .when(disk.bridge).release(eq(unit), any());
            assertEquals(messages.text("workshop.return.paid"), await(claims.claim(actor)));
            assertThrows(ExecutionException.class, () -> await(access.drain()));
        } else {
            // 队首旧机型身份失效，同一次手动领取仍可选中后面的有效记录。
            var incompatible = register(36, 0, UUID.randomUUID());
            var outdated = stacks.stack(Material.IRON_BLOCK, 1, Map.of(TYPE, "原材质"));
            held = new WorkshopReturn(archive, incompatible, 1, new UUID(Long.MIN_VALUE, 0), owner,
                    StackSample.of(outdated));
            await(commit(new WorkshopStore.Batch(WorkshopJournal.retirement(held),
                    Map.of(incompatible.instanceId(), store.current(incompatible)), Map.of(),
                    incompatible.instanceId()), 1));
            var broken = register(37, 0, UUID.randomUUID());
            var invalid = new WorkshopReturn(archive, broken, 1, new UUID(Long.MIN_VALUE, 1), owner,
                    new StackSample(1, "AA==", 64));
            await(commit(new WorkshopStore.Batch(WorkshopJournal.retirement(invalid),
                    Map.of(broken.instanceId(), store.current(broken)), Map.of(), broken.instanceId()), 1));
            assertEquals(messages.text("workshop.return.pending"), await(claims.claim(actor)));
            assertEquals(held.encode(), persisted("registry", "return/" + held.removal()));
            assertEquals(invalid.encode(), persisted("registry", "return/" + invalid.removal()));
            slots[0] = machine.asQuantity(63);
            claims.claim(actor, receipt.removal());
            assertEquals(messages.text("workshop.return.uncertain"), await(claims.claim(actor)));
            await(access.drain());
        }
        var paid = facts.get(unit);
        assertTrue(paid.applied());
        assertEquals(paid.opId().toString(), stored.get(new NamespacedKey("teaneko", "workshop/player_receipt")));
        assertEquals(releaseFailure ? 1 : 64, slots[0].getAmount());
        assertTrue(slots[0].isSimilar(machine));
        assertNull(persisted("registry", "return/" + receipt.removal()));
        stop();
        open();
        assertNull(store.available(owner, receipt.removal()));
        assertTrue(store.retiredBy(old.instanceId(), receipt.removal()));
        assertEquals(held, store.available(owner, null));
    }

    private WorkshopAccess playerAccess(FoliaExecutionService tasks, PlayerSlots players) {
        var production = new WorkshopProduction(store, List.of());
        var transactions = new WorkshopTransactions(store, presence, mock(), tasks, production, players, mock());
        return new WorkshopAccess(presence, store, transactions, production, mock(), tasks, mock());
    }

    /** 目标区域尚未核实实物时撤权，提交须按原连接复验全部节点，重启后恢复授权也不能让原号成交。 */
    @Test
    void allDeclaredPermissionsMustStillHoldAfterRemoteInspection() throws Exception {
        Function<IWorkshopEdit, CompletionStage<Integer>> move = edit -> {
            assertTrue(edit.require(target, 1, true));
            edit.requirePermission("test.take");
            edit.requirePermission("test.put");
            edit.write(source, "stock", 9);
            edit.write(target, "stock", 3);
            return completedFuture(1);
        };
        var automatic = WorkshopRequest.of(UUID.randomUUID(), "move");
        assertEquals(new Transfer(automatic.opId(), 0, Status.REJECTED), await(access.submit(source, automatic, move)));

        var actor = new FoliaOnlinePlayerRef(owner, "搬运者", UUID.randomUUID());
        var player = ownerAtSource();
        var granted = ConcurrentHashMap.<String>newKeySet();
        granted.addAll(Set.of("test.take", "test.put"));
        when(player.hasPermission(anyString())).thenAnswer(call -> granted.contains(call.getArgument(0)));
        var tasks = mock(FoliaExecutionService.class, delegatesTo(execution));
        doAnswer(call -> {
            Function<Player, ?> check = call.getArgument(1);
            return completedFuture(check.apply(player));
        }).when(tasks).supplyForPlayer(eq(actor), any());
        var service = playerAccess(tasks, mock());
        var remote = new CompletableFuture<Runnable>();
        var position = target.position();
        doAnswer(call -> {
            Consumer<ScheduledTask> callback = call.getArgument(4);
            ScheduledTask task = mock();
            remote.complete(() -> callback.accept(task));
            return task;
        }).doAnswer(dispatch(4)).when(region).runDelayed(any(), eq(world), eq(position.chunkX()),
                eq(position.chunkZ()), any(), eq(1L));

        var request = WorkshopRequest.of(UUID.randomUUID(), "move");
        var pending = service.submit(source, actor, request, move);
        var inspect = await(remote);
        try {
            assertStock(10, 2);
            assertNull(persisted("operation/" + request.opId(), "outcome"));
        } finally {
            granted.remove("test.take");
            inspect.run();
        }
        var denied = await(pending);
        assertEquals(new Transfer(request.opId(), 0, Status.REJECTED), denied);
        granted.add("test.take");
        granted.remove("test.put");
        var next = WorkshopRequest.of(UUID.randomUUID(), "move");
        assertEquals(Status.REJECTED, await(service.submit(source, actor, next, move)).status());
        assertStock(10, 2);

        await(service.drain());
        stop();
        open();
        granted.add("test.put");
        var restarted = playerAccess(tasks, mock());
        assertEquals(denied, await(restarted.submit(source, actor, request, ignored -> fail("撤权拒绝后重复试算。"))));
        assertStock(10, 2);
        var valid = WorkshopRequest.of(UUID.randomUUID(), "move");
        assertEquals(Status.COMMITTED, await(restarted.submit(source, actor, valid, move)).status());
        assertStock(9, 3);
    }

    /** 首笔已取写者票，尚未通过实体域验权。关闸时不能因查无记录而替首笔给出拒绝回执。 */
    @Test
    void drainingWhilePlayerCheckIsOutstandingDoesNotInventAnOutcome() throws Exception {
        var actor = new FoliaOnlinePlayerRef(owner, "领取者", UUID.randomUUID());
        var player = ownerAtSource();
        var gate = new CompletableFuture<Player>();
        var calls = new AtomicInteger();
        var tasks = mock(FoliaExecutionService.class, delegatesTo(execution));
        doAnswer(call -> {
            Function<Player, ?> check = call.getArgument(1);
            return calls.getAndIncrement() == 0 ? gate.thenApply(check) : completedFuture(check.apply(player));
        }).when(tasks).supplyForPlayer(eq(actor), any());
        var service = playerAccess(tasks, mock());
        var request = WorkshopRequest.of(UUID.randomUUID(), "waiting");
        var first = service.submit(source, actor, request, edit -> fail("停服期间不应开始试算。"));
        var drained = service.drain().toCompletableFuture();
        try {
            assertFalse(drained.isDone());
            assertNotAdmitted(service.submit(source, actor, request, edit -> fail("同号重复执行。")));
            assertNull(persisted("operation/" + request.opId(), "claim"));
            assertFalse(drained.isDone());
        } finally {
            gate.complete(player);
        }
        var receipt = await(first);
        assertEquals(Status.REJECTED, receipt.status());
        await(drained);
        assertEquals(receipt, await(service.submit(source, actor, request, edit -> fail("停写后重复执行。"))));
        assertNotNull(persisted("operation/" + request.opId(), "outcome"));
    }

    /** 现场权限只决定能否看到旧回执。错误连接、旁观、走远和卸载都不能反转已成交结果。 */
    @Test
    void deniedObservationsDoNotContradictAnExistingReceiptOrStopNewWrites() throws Exception {
        var actor = new FoliaOnlinePlayerRef(owner, "领取者", UUID.randomUUID());
        var player = ownerAtSource();
        var near = player.getEyeLocation();
        var tasks = mock(FoliaExecutionService.class, delegatesTo(execution));
        doAnswer(call -> {
            Function<Player, ?> callback = call.getArgument(1);
            return completedFuture(callback.apply(player));
        }).when(tasks).supplyForPlayer(eq(actor), any());
        var service = playerAccess(tasks, mock());
        var request = WorkshopRequest.of(UUID.randomUUID(), "setting", "1");
        var receipt = await(service.submit(source, actor, request, edit -> {
            edit.write(source, "link", 1);
            return completedFuture(1);
        }));
        assertEquals(Status.COMMITTED, receipt.status());
        var original = persisted("operation/" + request.opId(), "outcome");
        assertNotNull(original);
        var revision = service.revision(source);
        Function<FoliaOnlinePlayerRef, CompletionStage<Transfer>> again = viewer ->
                service.submit(source, viewer, request, edit -> fail("查询回执时重复执行。"));
        assertNotAdmitted(again.apply(new FoliaOnlinePlayerRef(owner, "未绑定")));
        assertNotAdmitted(again.apply(new FoliaOnlinePlayerRef(UUID.randomUUID(), "其他玩家", UUID.randomUUID())));
        var retired = new FoliaOnlinePlayerRef(owner, "旧连接", UUID.randomUUID());
        doReturn(CompletableFuture.failedStage(new CancellationException("连接已经退休。")))
                .when(tasks).supplyForPlayer(eq(retired), any());
        assertNotAdmitted(again.apply(retired));
        when(player.getGameMode()).thenReturn(GameMode.SPECTATOR);
        assertNotAdmitted(again.apply(actor));
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getEyeLocation()).thenReturn(near.clone().add(7, 0, 0));
        assertNotAdmitted(again.apply(actor));
        when(player.getEyeLocation()).thenReturn(near);
        assertTrue(presence.unload(source));
        assertNotAdmitted(again.apply(actor));
        assertTrue(presence.load(source));
        assertEquals(receipt, await(again.apply(actor)));
        assertEquals(revision, service.revision(source));
        assertTrue(service.ready());
        var next = WorkshopRequest.of(UUID.randomUUID(), "setting", "2");
        assertEquals(Status.COMMITTED, await(service.submit(source, actor, next, edit -> {
            edit.write(source, "link", 2);
            return completedFuture(1);
        })).status());
        await(service.drain());
        when(player.isOnline()).thenReturn(false);
        assertNotAdmitted(again.apply(actor));
        when(player.isOnline()).thenReturn(true);
        assertEquals(receipt, await(again.apply(actor)));
        assertEquals(original, persisted("operation/" + request.opId(), "outcome"));
        assertStock(10, 2);
    }

    /** 区块核验允许查询现有凭据，不能让新号进入写队列或消耗它的首次提交机会。 */
    @Test
    void pendingSiteOnlyObservesExistingRequests() throws Exception {
        var request = WorkshopRequest.of(UUID.randomUUID(), "setting", "1");
        var receipt = await(access.submit(source, request, edit -> {
            edit.write(source, "link", 1);
            return completedFuture(1);
        }));
        var next = WorkshopRequest.of(UUID.randomUUID(), "setting", "2");
        var marker = new WorkshopAnchor(source, sourceTicket, 0);
        assertNull(presence.beginCheck(marker));
        try {
            assertTrue(access.pending(source));
            assertEquals(receipt, await(access.submit(source, request, edit -> fail("核对中重复执行。"))));
            var changed = WorkshopRequest.of(request.opId(), "setting", "3");
            var conflict = assertThrows(ExecutionException.class, () -> await(access.submit(source, changed,
                    edit -> fail("核对期间同号换参执行。"))));
            assertInstanceOf(WorkshopJournal.Conflict.class, conflict.getCause());
            assertNotAdmitted(access.submit(source, next, edit -> fail("核对期间执行了新业务。")));
            assertNull(persisted("operation/" + next.opId(), "claim"));
        } finally {
            presence.endCheck(marker);
        }
        assertTrue(access.ready());
        assertEquals(Status.COMMITTED, await(access.submit(source, next, edit -> {
            edit.write(source, "link", 2);
            return completedFuture(1);
        })).status());
        await(access.drain());
    }

    /** 正常业务内部的拒绝执行仍是写者故障，不能当作入口处的未受理。 */
    @Test
    void rejectedExecutionInsideAdmittedWorkStillFailsTheDrain() {
        var request = WorkshopRequest.of(UUID.randomUUID(), "writer-error");
        var failure = new RejectedExecutionException("模拟已接管任务的执行器关闭。");
        var result = access.submit(source, request, edit -> CompletableFuture.failedStage(failure));
        assertThrows(ExecutionException.class, () -> await(result));
        assertFalse(access.ready());
        assertThrows(ExecutionException.class, () -> await(access.drain()));
        assertNull(persisted("operation/" + request.opId(), "outcome"));
    }

    /** 在授权之后控制玩家任务的认领和回执，核对迟到回调与冷启动结果。 */
    @ParameterizedTest
    @EnumSource(Status.class)
    void disconnectAtPlayerDeliveryDistinguishesNotStartedInFlightAndConfirmed(Status expected) throws Exception {
        var actor = new FoliaOnlinePlayerRef(owner, "领取者", UUID.randomUUID());
        var player = ownerAtSource();
        var plan = new Transfer.Plan("player:" + owner, List.of(new Transfer.Slot(0, null, 0, SAMPLE, 1)), 1);
        var operation = UUID.randomUUID();
        var request = WorkshopRequest.of(operation, "withdraw", "1");
        var endpoint = new Endpoint(operation, plan);
        var tasks = mock(FoliaExecutionService.class, delegatesTo(execution));
        var players = mock(PlayerSlots.class);
        when(players.withdraw(player, SAMPLE, 1)).thenReturn(plan);
        when(players.endpoint(eq(player), eq(actor), eq(operation), eq(plan), any())).thenReturn(endpoint);
        doAnswer(call -> {
            Function<Player, ?> callback = call.getArgument(1);
            return completedFuture(callback.apply(player));
        }).when(tasks).supplyForPlayer(eq(actor), any());
        var service = playerAccess(tasks, players);
        var pending = service.submit(source, actor, request, edit -> {
            edit.write(source, "stock", 9);
            return edit.withdraw(SAMPLE, 1);
        });
        try {
            await(CompletableFuture.anyOf(endpoint.started, pending.toCompletableFuture()));
            assertTrue(endpoint.started.isDone());
            var permit = await(endpoint.started);
            assertNotNull(persisted("registry", "pending/" + operation));
            if (expected == Status.COMMITTED) {
                assertTrue(permit.claim());
                when(player.isOnline()).thenReturn(false);
                assertNotAdmitted(service.submit(source, actor, request, ignored -> fail("失权重提改槽。")));
                when(player.isOnline()).thenReturn(true);
                assertTrue(service.ready());
            }
            endpoint.respond(permit, expected);
            endpoint.confirmation.cancel(false);
            var result = await(pending);
            assertEquals(new Transfer(operation, expected == Status.COMMITTED ? 1 : 0, expected), result);
            assertFalse(permit.claim(), "迟到的玩家任务仍能取得执行权。");
            assertEquals(expected != Status.REJECTED, permit.claimed());
            boolean unknown = expected == Status.UNCERTAIN;
            if (unknown) {
                assertEquals(result, await(service.submit(source, actor, request,
                        ignored -> fail("未决的玩家交付仍能重复执行。"))));
            }
            assertEquals(unknown, persisted("registry", "pending/" + operation) != null);
            assertEquals(unknown ? null : expected, endpoint.releaseStarted.getNow(null));
            if (expected == Status.COMMITTED) {
                assertFalse(store.reserve(endpoint.target()), "线上接受了交付前的旧报价。");
            }
            assertEquals(!unknown, store.reserve(endpoint.nextTarget()));
            assertStock(expected == Status.COMMITTED ? 9 : 10, 2);
            stop();
            if (unknown) {
                assertRestoreBlocked(operation);
            } else {
                open();
                assertFalse(access.pending(source));
                if (expected == Status.COMMITTED) {
                    assertFalse(store.reserve(endpoint.target()), "重启丢失了上笔成交的回执。");
                }
                assertTrue(store.reserve(endpoint.nextTarget()));
                assertStock(expected == Status.COMMITTED ? 9 : 10, 2);
            }
        } finally {
            endpoint.confirmation.cancel(false);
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
        var slot = new Transfer.Slot(0, null, 0, SAMPLE, 1);
        var plan = new Transfer.Plan("container:" + UUID.randomUUID(), List.of(slot), 1);
        var request = WorkshopRequest.of(operation, "deliver", plan.endpoint(), "1");
        var endpoint = new Endpoint(operation, plan);
        endpoint.confirmation.completeExceptionally(new AssertionError("同位置已换机，仍调用了改槽。"));
        var receipt = await(access.submit(source, request, edit -> {
            edit.write(source, "stock", 9);
            edit.external(plan, endpoint);
            return completedFuture(1);
        }));
        assertEquals(new Transfer(operation, 0, Status.REJECTED), receipt);
        assertStock(10, 2);
        assertFalse(access.pending(source));
        assertFalse(endpoint.started.isDone());
        assertTrue(facts.isEmpty());
        assertEquals(Status.REJECTED, endpoint.releaseStarted.getNow(null));
        assertTrue(store.reserve(endpoint.nextTarget()));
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
        var slot = new Transfer.Slot(1, SAMPLE, 3, SAMPLE, 7);
        var plan = new Transfer.Plan("container:" + UUID.randomUUID(), List.of(slot), 4);
        var request = WorkshopRequest.of(operation, "deliver", plan.endpoint(), "4");
        var endpoint = new Endpoint(operation, plan);
        var pendingKey = "pending/" + operation;
        var history = "operation/" + operation;
        var delivery = access.submit(source, request, edit -> {
            assertTrue(edit.require(target, 1, true));
            edit.write(source, "stock", 6);
            edit.external(plan, endpoint);
            return completedFuture(plan.amount());
        });
        String intent;
        try {
            await(CompletableFuture.anyOf(endpoint.started, delivery.toCompletableFuture()));
            assertTrue(endpoint.started.isDone());
            assertFalse(delivery.toCompletableFuture().isDone());
            var permit = await(endpoint.started);
            intent = persisted("registry", pendingKey);
            assertNotNull(intent);
            var armed = WorkshopEncoding.JSON.readValue(intent, WorkshopJournal.Intent.class);
            assertEquals(WorkshopJournal.Stage.ARMED, armed.stage());
            assertEquals(permit.before(), armed.before());
            assertEquals(request, armed.changes().identity().request());
            assertFalse(facts.get(endpoint.target().unit()).applied());
            assertNull(persisted(history, "outcome"));
            assertStock(10, 2);
            assertFalse(store.reserve(endpoint.target()));
            endpoint.respond(permit, response);
        } finally {
            endpoint.confirmation.cancel(false);
        }
        var result = await(delivery);
        var status = response == null ? Status.UNCERTAIN : response;
        assertEquals(new Transfer(operation, status == Status.COMMITTED ? 4 : 0, status), result);
        assertEquals(result, await(access.submit(source, request, ignored -> fail("端点收到重复交付。"))));
        boolean frozen = status == Status.UNCERTAIN;
        assertEquals(frozen, access.pending(source));
        assertEquals(frozen, access.pending(target));
        assertEquals(frozen, store.uncertain(source));
        assertEquals(frozen, store.uncertain(target));
        assertEquals(frozen ? null : status, endpoint.releaseStarted.getNow(null));
        assertEquals(!frozen, store.reserve(endpoint.nextTarget()));
        int expected = status == Status.COMMITTED ? 6 : 10;
        assertStock(expected, 2);
        if (frozen) {
            var next = WorkshopRequest.of(UUID.randomUUID(), "deliver", plan.endpoint(), "1");
            assertNotAdmitted(access.submit(target, next, ignored -> fail("未决关联机仍可交付。")));
            stop();
            assertRestoreBlocked(operation);
            assertEquals(intent, persisted("registry", pendingKey));
        } else {
            stop();
            open();
            assertStock(expected, 2);
            assertEquals(result, await(access.submit(source, request, ignored -> fail("重启后重复执行改槽。"))));
            assertFalse(access.pending(source));
            assertFalse(access.pending(target));
            assertTrue(store.reserve(endpoint.nextTarget()));
            assertNull(persisted("registry", pendingKey));
            assertNotNull(persisted(history, "outcome"));
            assertEquals(intent, persisted(history, "detail"));
            assertEquals(status == Status.COMMITTED, persisted(history, "proof") != null);
        }
    }

    /** 取消排队观察不能抢回实际在途名额。饱和时不执行新回调，首笔仍能正常结案。 */
    @Test
    void saturationNeverConsumesAnUnacceptedIdentifierOrStarvesSettlement() throws Exception {
        var started = new CompletableFuture<Void>();
        var gate = new CompletableFuture<Integer>();
        var original = WorkshopRequest.of(UUID.randomUUID(), "first");
        var next = WorkshopRequest.of(UUID.randomUUID(), "later");
        var first = access.submit(source, original, edit -> {
            started.complete(null);
            return gate;
        });
        try {
            await(started);
            for (int i = 1; i < 1024; i++) {
                var observer = access.submit(source, original, edit -> fail("同号重新执行试算。"));
                assertTrue(observer.toCompletableFuture().cancel(false));
            }
            var overloaded = access.submit(source, next, edit -> fail("饱和时不应执行新请求。"));
            var error = assertThrows(ExecutionException.class, () -> await(overloaded));
            assertInstanceOf(RejectedExecutionException.class, error.getCause());
            assertNull(persisted("operation/" + next.opId(), "claim"));
        } finally {
            gate.complete(0);
        }
        assertEquals(Status.REJECTED, await(first).status());
        assertEquals(Status.REJECTED, await(access.submit(source, next, edit -> completedFuture(0))).status());
        assertNotNull(persisted("operation/" + next.opId(), "outcome"));
        await(access.drain());
    }

    /** 端点释放失败须封住新写入，但复核已结案请求仍须获得唯一的实际结果。 */
    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"COMMITTED", "REJECTED"})
    void failedReleaseLeavesTheConfirmedResultAndPreventsCleanShutdown(Status expected) throws Exception {
        var operation = UUID.randomUUID();
        var plan = new Transfer.Plan("container:" + UUID.randomUUID(),
                List.of(new Transfer.Slot(0, null, 0, SAMPLE, 1)), 1);
        var request = WorkshopRequest.of(operation, "deliver", plan.endpoint(), "1");
        var endpoint = new Endpoint(operation, plan);
        endpoint.releaseExit = CompletableFuture.failedStage(new IOException("模拟原版保护解除失败。"));
        var result = access.submit(source, request, edit -> {
            edit.write(source, "stock", 9);
            edit.external(plan, endpoint);
            return completedFuture(1);
        });
        try {
            await(CompletableFuture.anyOf(endpoint.started, result.toCompletableFuture()));
            endpoint.respond(await(endpoint.started), expected);
            var actual = await(result);
            assertEquals(new Transfer(operation, expected == Status.COMMITTED ? 1 : 0, expected), actual);
            assertEquals(actual, await(access.submit(source, request, edit -> fail("收尾失败后重跑交付。"))));
            assertNull(persisted("registry", "pending/" + operation));
            assertEquals(expected, await(endpoint.releaseStarted));
            assertStock(expected == Status.COMMITTED ? 9 : 10, 2);
            assertFalse(access.ready());
            assertFalse(store.reserve(endpoint.target()));
            assertTrue(store.uncertain(source));
            assertThrows(ExecutionException.class, () -> await(access.drain()));
        } finally {
            endpoint.confirmation.cancel(false);
        }
    }

    /** 试装函数直接报告取消时尚无改槽权，不让一次正常离线停掉全部工坊。 */
    @Test
    void synchronousCancellationBeforeHandOffRejectsOnlyThisRequest() throws Exception {
        var request = WorkshopRequest.of(UUID.randomUUID(), "interrupted");
        var result = await(access.submit(source, request, edit -> {
            edit.write(source, "stock", 9);
            throw new CancellationException("试装时玩家离线。");
        }));
        assertEquals(new Transfer(request.opId(), 0, Status.REJECTED), result);
        assertEquals(result, await(access.submit(source, request, edit -> fail("取消的请求重跑。"))));
        assertTrue(access.ready());
        assertStock(10, 2);
        await(access.drain());
    }

    /** 所有观察者都取消后，排空仍须等待原任务。关闸时是否已认领决定最终交付结果。 */
    @ParameterizedTest
    @EnumSource(value = Status.class, names = {"COMMITTED", "REJECTED"})
    void drainWaitsForTheSoleWriterThroughReleaseAfterObserversCancel(Status expected) throws Exception {
        var operation = UUID.randomUUID();
        var plan = new Transfer.Plan("container:" + UUID.randomUUID(),
                List.of(new Transfer.Slot(0, null, 0, SAMPLE, 1)), 1);
        var request = WorkshopRequest.of(operation, "deliver", plan.endpoint(), "1");
        var endpoint = new Endpoint(operation, plan);
        var exit = new CompletableFuture<Void>();
        endpoint.releaseExit = exit;
        var first = access.submit(source, request, edit -> {
            edit.write(source, "stock", 9);
            edit.external(plan, endpoint);
            return completedFuture(1);
        }).toCompletableFuture();
        boolean claimed = expected == Status.COMMITTED;
        try {
            await(CompletableFuture.anyOf(endpoint.started, first));
            assertTrue(endpoint.started.isDone());
            var permit = await(endpoint.started);
            var duplicate = access.submit(source, request, ignored -> fail("重提重新试算。")).toCompletableFuture();
            if (claimed) {
                assertTrue(permit.claim());
            }
            assertTrue(first.cancel(false));
            assertTrue(duplicate.cancel(false));
            var drained = access.drain().toCompletableFuture();
            assertFalse(access.ready());
            assertFalse(drained.isDone());
            assertFalse(permit.claim(), "排空后仍可取得新的改槽权。");
            assertEquals(claimed, permit.claimed());
            assertNull(persisted("operation/" + operation, "outcome"));
            assertStock(10, 2);
            endpoint.respond(permit, expected);
            assertEquals(expected, await(endpoint.releaseStarted));
            var receipt = new Transfer(operation, claimed ? 1 : 0, expected);
            var outcome = persisted("operation/" + operation, "outcome");
            assertNotNull(outcome);
            assertEquals(receipt, WorkshopJournal.receipt(operation, outcome).transfer());
            assertEquals(claimed, persisted("operation/" + operation, "proof") != null);
            assertNull(persisted("registry", "pending/" + operation));
            assertEquals(claimed, facts.get(endpoint.target().unit()).applied());
            assertStock(claimed ? 9 : 10, 2);
            assertFalse(drained.isDone());
            assertFalse(store.reserve(endpoint.target()));
            exit.complete(null);
            await(drained);
            assertTrue(store.reserve(endpoint.nextTarget()));
            assertEquals(receipt, await(access.submit(source, request, edit -> fail("停写后重跑交付。"))));
            var conflict = WorkshopRequest.of(operation, "deliver", plan.endpoint(), "2");
            var mismatch = assertThrows(ExecutionException.class, () -> await(access.submit(source, conflict,
                    edit -> fail("停写后同号换参执行。"))));
            assertInstanceOf(WorkshopJournal.Conflict.class, mismatch.getCause());
            var fresh = WorkshopRequest.of(UUID.randomUUID(), "new_after_drain");
            assertNotAdmitted(access.submit(source, fresh, edit -> fail("停写后受理了新号。")));
            assertNull(persisted("operation/" + fresh.opId(), "claim"));
            assertEquals(outcome, persisted("operation/" + operation, "outcome"));
        } finally {
            endpoint.confirmation.cancel(false);
            exit.complete(null);
        }
    }

    /** 即便可读到精确后像，未决交付也必须先在停写窗口结案，在线启动不能发布旧库存。 */
    private void assertRestoreBlocked(UUID operation) {
        assertTrue(facts.values().stream().anyMatch(fact -> fact.opId().equals(operation)
                && fact.applied() && fact.exact()));
        var failure = assertThrows(ExecutionException.class, this::restore);
        var cause = assertInstanceOf(IllegalStateException.class, failure.getCause());
        assertTrue(cause.getMessage().contains("离线恢复") && cause.getMessage().contains(operation.toString()),
                cause::getMessage);
        assertFalse(access.ready());
        assertTrue(store.snapshot(owner).isEmpty());
        assertNotNull(persisted("registry", "pending/" + operation));
        assertNull(persisted("operation/" + operation, "outcome"));
    }

    /**
     * 端点前后像与数据库分开保留，模拟原生存档已写入但完成通知丢失的窗口。
     *
     * @author zExNocs
     * @date 2026/12/30
     * @since MC-1.8.0
     * @version MC-1.13.0
     */
    private final class Endpoint implements IWorkshopEndpoint {
        private final Delivery.Target target;
        private final CompletableFuture<Delivery.Permit> started = new CompletableFuture<>();
        private final CompletableFuture<Optional<Delivery.Proof>> confirmation = new CompletableFuture<>();
        private final CompletableFuture<Status> releaseStarted = new CompletableFuture<>();
        private CompletionStage<Void> releaseExit = completedFuture(null);

        Endpoint(UUID operation, Transfer.Plan plan) {
            if (plan.exchangeSlot() != null || plan.debitSlot() != null) {
                String player = plan.endpoint().substring("player:".length());
                String file = "p1|" + player + "|world/players/data/" + player + ".dat";
                target = new Delivery.Target(file, plan.endpoint(), file + "#teaneko:workshop/player_receipt",
                        "", operation.toString());
                return;
            }
            var unit = plan.endpoint().startsWith("player:") ? plan.endpoint() : "chunk:" + worldId + "/1/0";
            target = new Delivery.Target(unit, plan.endpoint(), "实物/" + plan.endpoint(), "", operation.toString());
        }

        @Override
        public Delivery.Target target() {
            return target;
        }

        /** 只有已成交的端点会携带新的原生回执。 */
        Delivery.Target nextTarget() {
            String prior = releaseStarted.getNow(null) == Status.COMMITTED
                    ? target.afterReceipt() : target.beforeReceipt();
            return new Delivery.Target(target.unit(), target.endpoint(), target.identity(), prior,
                    UUID.randomUUID().toString());
        }

        @Override
        public CompletionStage<Optional<Delivery.Proof>> capture(Delivery.Ticket ticket, BooleanSupplier valid) {
            if (!valid.getAsBoolean()) {
                return completedFuture(Optional.empty());
            }
            var before = WorkshopEncoding.JSON.writeValueAsString(ticket.plan().slots().stream()
                    .map(slot -> new Object[]{slot.index(), slot.before(), slot.beforeCount()}).toList());
            var after = WorkshopEncoding.JSON.writeValueAsString(ticket.plan().slots().stream()
                    .map(slot -> new Object[]{slot.index(), slot.after(), slot.afterCount()}).toList());
            var proof = new Delivery.Proof(ticket, Delivery.Phase.BEFORE, 1, before, after);
            save(proof);
            return completedFuture(Optional.of(proof));
        }

        @Override
        public CompletionStage<Optional<Delivery.Proof>> apply(Delivery.Permit permit) {
            assertTrue(started.complete(permit), "同一笔请求重复调度改槽。");
            return confirmation;
        }

        /** 认领之前退出可确证未改槽，认领之后先写真实后像，再决定回执能否送达。 */
        void respond(Delivery.Permit permit, @Nullable Status response) {
            if (response == Status.REJECTED) {
                confirmation.complete(Optional.empty());
                return;
            }
            if (!permit.claimed()) {
                assertTrue(permit.claim());
            }
            var proof = new Delivery.Proof(permit.ticket(), Delivery.Phase.AFTER, 2,
                    permit.before().before(), permit.before().after());
            save(proof);
            if (response == null) {
                confirmation.completeExceptionally(new IOException("模拟端点改槽后失去回执。"));
            } else if (response == Status.UNCERTAIN) {
                confirmation.cancel(false);
            } else {
                confirmation.complete(Optional.of(proof));
            }
        }

        private void save(Delivery.Proof proof) {
            var ticket = proof.ticket();
            facts.put(target.unit(), new FoliaStorageFact(ticket.archive(), ticket.run(), ticket.opId(),
                    ticket.token(), ticket.sequence(), ticket.previous(), target.unit(), target.endpoint(),
                    target.identity(), target.beforeReceipt(), target.afterReceipt(),
                    proof.phase() == Delivery.Phase.AFTER, proof.generation(), proof.before(), proof.after(), true));
        }

        @Override
        public CompletionStage<Void> release(Delivery.Ticket ticket, Status status) {
            assertEquals(target, ticket.target());
            assertTrue(releaseStarted.complete(status), "同一笔请求重复释放端点。");
            return releaseExit;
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
