package org.zexnocs.teaneko.mc.feature.workshop;

import org.bukkit.NamespacedKey;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.ConfigurableTransactionManager;
import org.springframework.transaction.TransactionExecution;
import org.springframework.transaction.TransactionExecutionListener;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.database.easydata.core.EasyDataRepositoryScanner;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.database.easydata.general.GeneralEasyData;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.handler.FoliaSpringSettings;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageRecovery;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageService;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import tools.jackson.databind.JsonNode;

import javax.sql.DataSource;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static java.util.concurrent.CompletableFuture.completedFuture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;

/**
 * 用真实 H2 验证工坊内账、外部交付的存档恢复与停写命令。原生层只提供可控事实，不能代替游戏存档或物理断电验收。
 *
 * @author zExNocs
 * @date 2026/12/30
 * @since MC-1.8.0
 * @version MC-1.14.0
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(90)
class WorkshopRecoveryTest {
    private static final StackSample ITEM = new StackSample(1, "c3RvbmU=", 64);
    private static final StackSample SEED = new StackSample(1, "c2VlZA==", 64);
    private static final StackSample CANE = new StackSample(1, "Y2FuZQ==", 64);
    private static final StackSample AMBER = new StackSample(1, "YW1iZXI=", 64);
    private static final String STOCK = "silo_stock";
    private final UUID archive = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID instance = UUID.randomUUID();
    private final String unit = "player/" + owner;
    private final MachineRef silo = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 48, 64, 8),
            new NamespacedKey("teaneko", "silo"), instance, owner);
    private final MachineRef recycler = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 49, 64, 8),
            new NamespacedKey("teaneko", "recycler"), UUID.randomUUID(), owner);
    private ConfigurableApplicationContext context;
    private WorkshopCodec codec;
    private WorkshopJournal journal;
    private JdbcTemplate jdbc;
    private Class<?> stock;
    private FoliaStorageRecovery storage;
    private Path root;
    private String url;

    /** 外部 prod 配置只指向本用例新建的临时文件库，命令自行装配全新的数据库上下文。 */
    @BeforeAll
    void start(@TempDir Path directory) {
        url = "jdbc:h2:file:" + directory.resolve("recovery").toString().replace('\\', '/') + ";WRITE_DELAY=0";
        context = new SpringApplicationBuilder(WorkshopOfflineDatabase.class)
                .web(WebApplicationType.NONE).registerShutdownHook(false)
                .run("--spring.profiles.active=prod", "--spring.main.banner-mode=off",
                        "--spring.config.location=classpath:/application.properties",
                        "--spring.datasource.driver-class-name=org.h2.Driver", "--spring.datasource.url=" + url,
                        "--spring.datasource.username=sa", "--spring.datasource.password=",
                        "--spring.jpa.hibernate.ddl-auto=create-drop");
        context.getBean(TaskStageScanner.class).init();
        context.getBean(EasyDataRepositoryScanner.class).init();
        var formats = List.copyOf(context.getBeansOfType(IWorkshopRecords.class).values());
        codec = new WorkshopCodec(formats);
        stock = Objects.requireNonNull(codec.inventoryType(silo.type(), STOCK));
        jdbc = context.getBean(JdbcTemplate.class);
        journal = new WorkshopJournal(context.getBean(IEasyDataService.class),
                context.getBean("virtualExecutor", Executor.class), context.getBean(DataSource.class));
        journal.openWrites();
    }

    @AfterAll
    void close() {
        if (context != null) {
            context.close();
        }
    }

    /** 每笔重建 215 件实存，另有一件在背包。所有清理仅针对临时 H2 文件库。 */
    @BeforeEach
    void reset(@TempDir Path directory) throws Exception {
        root = directory.toRealPath();
        jdbc.update("delete from general_data where namespace=?", "teaneko.workshop");
        new GeneralEasyData(context.getBean(IEasyDataService.class), "teaneko.workshop").get("registry").refresh();
        storage = mock(FoliaStorageRecovery.class);
        when(storage.archive()).thenReturn(archive);
        when(storage.units()).thenReturn(Set.of());
        var binding = WorkshopArchiveFixture.prepare(root, url);
        var ticket = Objects.requireNonNull(binding.inspect(archive, Map.of()).ticket());
        await(journal.bind(WorkshopInspection.baseline(archive, ticket.signature(), Map.of()), Map.of()));
        try (var cold = mockStatic(FoliaStorageRecovery.class)) {
            cold.when(() -> FoliaStorageRecovery.publishOnce(any(), any())).thenAnswer(WorkshopArchiveFixture::publish);
            binding.confirm(binding.inspect(archive, journal.snapshot()), null);
        }
        var register = WorkshopRequest.of(UUID.randomUUID(), "register");
        var identity = new WorkshopJournal.Identity(owner, null, instance, true, register);
        var changes = new WorkshopJournal.Changes(identity, Map.of(), Map.of(instance.toString(), machine(1, 215)), null);
        await(journal.internal(archive, changes, new Transfer(register.opId(), 1, Transfer.Status.COMMITTED)));
    }

    private String machine(long revision, int count) {
        var value = JSON.convertValue(Map.of("sample", ITEM, "amount", count), stock);
        return codec.encode(silo, revision, Map.of(STOCK, value)).raw();
    }

    /** 一次存一件或取一件，试算时不改变任一端。 */
    private WorkshopJournal.Pending reserve(boolean deposit) throws Exception {
        var previous = storage.inspect(unit)
                .map(mark -> mark.applied() ? mark.afterReceipt() : mark.beforeReceipt()).orElse("");
        return reserve(deposit, previous);
    }

    private WorkshopJournal.Pending reserve(boolean deposit, String previous) throws Exception {
        var id = UUID.randomUUID();
        var action = deposit ? "silo.deposit" : "silo.withdraw";
        var request = WorkshopRequest.of(id, action, instance.toString(), "", "", "true", deposit ? "3" : "",
                deposit ? "1" : "", "0", "1", ITEM.encoded(), "64");
        var identity = new WorkshopJournal.Identity(owner, owner, instance, false, request);
        var current = journal.snapshot().get("registry").get("site/" + instance);
        var body = JSON.readTree(current);
        int amount = body.path("fields").path(STOCK).path("amount").intValue();
        long revision = body.path("revision").longValue();
        var changes = new WorkshopJournal.Changes(identity, Map.of(instance.toString(), current),
                Map.of(instance.toString(), machine(revision + 1, amount + (deposit ? 1 : -1))), null);
        var slot = deposit ? new Transfer.Slot(3, ITEM, 1, null, 0) : new Transfer.Slot(3, null, 0, ITEM, 1);
        var target = new Delivery.Target(unit, "player:" + owner, "playerdata/" + owner, previous, id.toString());
        var plan = new Transfer.Plan(target.endpoint(), List.of(slot), 1);
        codec.verify(changes, plan);
        return await(journal.prepare(archive, UUID.randomUUID(), changes, target, plan));
    }

    private static Delivery.Proof proof(WorkshopJournal.Pending pending, boolean after) {
        return new Delivery.Proof(pending.intent().ticket(), after ? Delivery.Phase.AFTER : Delivery.Phase.BEFORE,
                pending.intent().floor() + (after ? 2 : 1), "原始槽位", "目标槽位");
    }

    private static FoliaStorageFact fact(Delivery.Proof proof, boolean exact) {
        var ticket = proof.ticket();
        var target = ticket.target();
        return new FoliaStorageFact(ticket.archive(), ticket.run(), ticket.opId(), ticket.token(), ticket.sequence(),
                ticket.previous(), target.unit(), target.endpoint(), target.identity(), target.beforeReceipt(),
                target.afterReceipt(), proof.phase() == Delivery.Phase.AFTER, proof.generation(), proof.before(),
                proof.after(), exact);
    }

    private void disk(FoliaStorageFact fact) throws IOException {
        when(storage.units()).thenReturn(Set.of(unit));
        when(storage.inspect(unit)).thenReturn(Optional.of(fact));
    }

    private WorkshopInspection inspect() {
        return WorkshopInspection.check(journal.snapshot(), storage, codec);
    }

    /** 每次创建新的在线目录，由调用方恢复并在排空后关闭。 */
    private WorkshopStore onlineDirectory() {
        var online = mock(FoliaStorageService.class);
        when(online.available()).thenReturn(true);
        when(online.archive()).thenReturn(archive);
        when(online.units()).thenReturn(Set.of());
        var formats = List.copyOf(context.getBeansOfType(IWorkshopRecords.class).values());
        var binding = new WorkshopBinding(FoliaSpringSettings.load(root.resolve("plugins/TeaNekoMC"), "prod"));
        return new WorkshopStore(context.getBean(IEasyDataService.class), formats, online, binding,
                context.getBean(DataSource.class));
    }

    /** 每次从已绑定的 H2 库重新加载在线目录，不复用上一次的机器快照。 */
    private Map<UUID, MachineRecord> reloadInternalStocks() throws Exception {
        try (var store = onlineDirectory()) {
            await(store.restore());
            await(store.writers().drain());
            return store.snapshot(owner);
        }
    }

    /** 试送只改出口和实仓。提交前中断须全旧，提交后未发布须全新，另行启用的许可随收集器恢复。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void collectionRestoresBothStocksAndReplaysOnlyTheOriginalTrial(boolean interruptBeforeCommit) throws Exception {
        var world = silo.position().worldId();
        var grinder = new MachineRef(new FoliaBlockPosition(world, 46, 64, 8),
                new NamespacedKey("teaneko", "grinder"), UUID.randomUUID(), owner);
        var collector = new MachineRef(new FoliaBlockPosition(world, 47, 64, 8),
                new NamespacedKey("teaneko", "collector"), UUID.randomUUID(), owner);
        var target = new MachineRef(new FoliaBlockPosition(world, 47, 64, 9), silo.type(), UUID.randomUUID(), owner);
        var sourceId = grinder.instanceId();
        var controller = collector.instanceId();
        var destination = target.instanceId();
        var fields = context.getBeansOfType(IWorkshopRecords.class).values().stream()
                .filter(format -> format.machines().contains(collector.type())).findFirst().orElseThrow()
                .fields(collector.type());
        var arrow = JSON.convertValue(Map.of("silo", destination, "detached", false), fields.get("logistics").type());
        var old = codec.encode(collector, 1, Map.of("logistics", arrow));
        var gravel = new StackSample(1, "Z3JhdmVs", 64);
        var processing = Objects.requireNonNull(codec.inventoryType(grinder.type(), "processing"));
        var outlet = new HashMap<String, Object>(Map.of("version", 1, "at", 64000, "inputCount", 0,
                "product", gravel, "productCount", 8, "batch", 0, "remaining", 0, "nextAt", Long.MAX_VALUE));
        var full = codec.encode(grinder, 1, Map.of("processing", JSON.convertValue(outlet, processing)));
        var before = Map.of(sourceId, full, controller, old, destination, codec.initial(target));

        outlet.put("at", 65000);
        outlet.put("productCount", 7);
        var remaining = codec.encode(grinder, 2, Map.of("processing", JSON.convertValue(outlet, processing)));
        var cursor = Map.of("position", grinder.position(), "instanceId", sourceId);
        var received = JSON.convertValue(Map.of("sample", gravel, "amount", 1, "last", cursor), stock);
        var filled = codec.encode(target, 2, Map.of(STOCK, received));
        var trial = WorkshopRequest.of(UUID.randomUUID(), "logistics.collection", "TRY_ONE", sourceId.toString(),
                controller.toString(), destination.toString(), "null", "1", gravel.encoded(), "64",
                "1", "1", "1", "8", "0", "1");
        var identity = new WorkshopJournal.Identity(owner, owner, controller, false, trial);
        var batch = new WorkshopStore.Batch(identity, before, Map.of(sourceId, remaining, destination, filled), null);
        var enable = WorkshopRequest.of(UUID.randomUUID(), "logistics.collection", "ENABLE", sourceId.toString(),
                controller.toString(), destination.toString(), "null", "1", gravel.encoded(), "64",
                "2", "1", "2", "7", "1", "0");
        var route = Map.of("silo", destination, "sample", gravel, "id", enable.opId(), "enabled", true);
        var permits = JSON.convertValue(Map.of("version", 1, "entries", Map.of(sourceId, route)),
                fields.get("collection_permits").type());
        var enabled = codec.encode(collector, 2, Map.of("logistics", arrow, "collection_permits", permits));
        verifyTrialRecovery(batch, interruptBeforeCommit, enable, enabled);
    }

    /** 旧转运器无方向许可。补料试送只减仓加主料，仓留量和后续启用的工艺各自随原实物恢复。 */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void supplyRestoresReserveInputAndPermissionAcrossTrialInterruption(boolean interruptBeforeCommit) throws Exception {
        var world = silo.position().worldId();
        var source = new MachineRef(new FoliaBlockPosition(world, 45, 64, 8), silo.type(), UUID.randomUUID(), owner);
        var transporter = new MachineRef(new FoliaBlockPosition(world, 46, 64, 8),
                new NamespacedKey("teaneko", "transporter"), UUID.randomUUID(), owner);
        var target = new MachineRef(new FoliaBlockPosition(world, 47, 64, 8),
                new NamespacedKey("teaneko", "grinder"), UUID.randomUUID(), owner);
        var sourceId = source.instanceId();
        var controller = transporter.instanceId();
        var destination = target.instanceId();
        var logistics = context.getBeansOfType(IWorkshopRecords.class).values().stream()
                .filter(format -> format.machines().contains(transporter.type())).findFirst().orElseThrow();
        var gravel = new StackSample(1, "Z3JhdmVs", 64);
        var sand = new StackSample(1, "c2FuZA==", 64);
        var reserve = JSON.convertValue(Map.of("version", 1, "amount", 2),
                logistics.fields(source.type()).get("silo_reserve").type());
        var full = codec.encode(source, 1, Map.of("silo_reserve", reserve,
                STOCK, JSON.convertValue(Map.of("sample", gravel, "amount", 8), stock)));
        var shell = codec.encode(transporter, 1, Map.of());
        var before = Map.of(sourceId, full, controller, shell, destination, codec.initial(target));
        var remaining = codec.encode(source, 2, Map.of("silo_reserve", reserve,
                STOCK, JSON.convertValue(Map.of("sample", gravel, "amount", 7), stock)));
        var feed = Map.of("recipe", "GRAVEL", "sample", gravel, "result", sand);
        var processing = Objects.requireNonNull(codec.inventoryType(target.type(), "processing"));
        var input = JSON.convertValue(Map.of("version", 1, "at", 1000, "feed", feed, "inputCount", 1,
                "productCount", 0, "batch", 0, "remaining", 0, "nextAt", Long.MAX_VALUE), processing);
        var filled = codec.encode(target, 2, Map.of("processing", input));
        String recipe = "teaneko:grinder/gravel";
        var trial = WorkshopRequest.of(UUID.randomUUID(), "logistics.supply", "TRY_ONE", sourceId.toString(),
                controller.toString(), destination.toString(), "null", "1", gravel.encoded(), "64",
                recipe, "6", "0", "2", "1", "1", "1", "8", "0", "1");
        var identity = new WorkshopJournal.Identity(owner, owner, controller, false, trial);
        var batch = new WorkshopStore.Batch(identity, before, Map.of(sourceId, remaining, destination, filled), null);
        var enable = WorkshopRequest.of(UUID.randomUUID(), "logistics.supply", "ENABLE", sourceId.toString(),
                controller.toString(), destination.toString(), "null", "1", gravel.encoded(), "64",
                recipe, "6", "0", "2", "2", "1", "2", "7", "1", "0");
        var line = Map.of("source", sourceId, "target", destination, "sample", gravel, "recipe", recipe,
                "fillTo", 6, "reserve", 0, "id", enable.opId(), "enabled", true);
        var setting = JSON.convertValue(Map.of("version", 1, "line", line),
                logistics.fields(transporter.type()).get("supply_setting").type());
        var enabled = codec.encode(transporter, 2, Map.of("supply_setting", setting));
        verifyTrialRecovery(batch, interruptBeforeCommit, enable, enabled);
    }

    /** 收货与补料共用同一事务边界。先冷读旧控制设备，再核试送回执，最后单独写入持续许可。 */
    private void verifyTrialRecovery(WorkshopStore.Batch batch, boolean interruptBeforeCommit,
                                     WorkshopRequest enable, MachineRecord enabled) throws Exception {
        for (var row : batch.before().values()) {
            var placement = new WorkshopStore.Batch(owner, UUID.randomUUID(), Map.of(),
                    Map.of(row.ref().instanceId(), row), null);
            await(journal.internal(archive, placement.changes(),
                    new Transfer(placement.operation(), 1, Transfer.Status.COMMITTED)));
        }
        var original = reloadInternalStocks();
        batch.before().forEach((id, row) -> assertEquals(row, original.get(id)));
        var identity = batch.identity();
        var controller = identity.entry();
        var entry = original.get(controller).ref();
        var trial = identity.request();
        var receipt = new Transfer(trial.opId(), 1, Transfer.Status.COMMITTED);
        if (interruptBeforeCommit) {
            var tx = context.getBean(ConfigurableTransactionManager.class);
            var interrupted = new AtomicBoolean();
            var listener = new TransactionExecutionListener() {
                @Override
                public void beforeCommit(TransactionExecution transaction) {
                    if (!transaction.isReadOnly() && interrupted.compareAndSet(false, true)) {
                        throw new IllegalStateException("模拟工坊试送在提交前中断。");
                    }
                }
            };
            tx.addListener(listener);
            try {
                assertThrows(ExecutionException.class,
                        () -> await(journal.internal(archive, batch.changes(), receipt)));
            } finally {
                tx.getTransactionExecutionListeners().remove(listener);
            }
            assertTrue(interrupted.get());
            assertNull(journal.previous(identity, archive));
            assertEquals(original, reloadInternalStocks());
            return;
        }

        // 直接提交内账后丢弃旧目录，不调用发布。新目录只能从数据库取得两端实存与原号回执。
        await(journal.internal(archive, batch.changes(), receipt));
        var expected = new HashMap<>(original);
        expected.putAll(batch.after());
        try (var store = onlineDirectory()) {
            await(store.restore());
            assertEquals(expected, store.snapshot(owner));
            var actor = new FoliaOnlinePlayerRef(owner, "机主", UUID.randomUUID());
            var presence = mock(WorkshopPresence.class);
            when(presence.active()).thenReturn(true);
            var execution = mock(FoliaExecutionService.class);
            doReturn(completedFuture(true)).when(execution).supplyForPlayer(eq(actor), any());
            var access = new WorkshopAccess(presence, store, mock(), mock(), mock(), execution, mock());
            assertEquals(receipt, await(access.submit(entry, actor, trial, edit -> fail("重启后重复试送。"))));
            var arguments = new ArrayList<>(trial.arguments());
            arguments.set(3, instance.toString());
            var changed = new WorkshopRequest(trial.opId(), trial.action(), arguments);
            var conflict = access.submit(entry, actor, changed, edit -> fail("同号改向仍进入试算。"));
            var failure = assertThrows(ExecutionException.class, () -> await(conflict));
            assertInstanceOf(WorkshopJournal.Conflict.class, failure.getCause());
            await(access.drain());
        }

        var current = new HashMap<>(batch.before());
        current.putAll(batch.after());
        var grant = new WorkshopStore.Batch(new WorkshopJournal.Identity(owner, owner, controller, false, enable),
                current, Map.of(controller, enabled), null);
        await(journal.internal(archive, grant.changes(), new Transfer(enable.opId(), 1, Transfer.Status.COMMITTED)));
        expected.put(controller, enabled);
        assertEquals(expected, reloadInternalStocks());
        assertEquals(receipt, journal.previous(identity, archive));
    }

    /** 样板登记和撤销只改中枢。三仓内账直接落库，跳过内存发布后从原号和实存核对结果。 */
    @Test
    void hubCraftRestoresAllThreeStocksAndReceiptBeforePublication() throws Exception {
        var world = silo.position().worldId();
        var hub = new MachineRef(new FoliaBlockPosition(world, 15, 64, 8),
                new NamespacedKey("teaneko", "workshop_hub"), UUID.randomUUID(), owner);
        var id = hub.instanceId();
        var logistics = context.getBeansOfType(IWorkshopRecords.class).values().stream()
                .filter(format -> format.machines().contains(hub.type())).findFirst().orElseThrow();
        var fields = logistics.fields(hub.type());
        var patterns = fields.get("craft_patterns").type();
        var membership = logistics.fields(silo.type()).get("logistics").type();
        var powder = new StackSample(1, "Z3VucG93ZGVy", 64);
        var meal = new StackSample(1, "Ym9uZV9tZWFs", 64);
        var fertilizer = new StackSample(1, "bml0cm9waG9zcGhhdGU=", 64);
        var samples = List.of(powder, meal, fertilizer);
        var pattern = UUID.randomUUID();
        var recipeId = "teaneko:nitrophosphate";
        var intent = new ArrayList<>(List.of("1", recipeId, "1", "2", "1", powder.encoded(), "64",
                "1", meal.encoded(), "64", "1", fertilizer.encoded(), "64", "3"));
        var register = new WorkshopRequest(pattern, "hub.register", intent);
        intent.set(0, "2");
        intent.add(pattern.toString());
        intent.add("2");
        var routes = JSON.convertValue(Map.of("automatic", true, "products", Map.of()), fields.get("logistics").type());
        var old = codec.encode(hub, 1, Map.of("logistics", routes));
        var before = new HashMap<UUID, MachineRecord>();
        var after = new HashMap<UUID, MachineRecord>();
        before.put(id, old);
        for (int i = 0; i < samples.size(); i++) {
            var ref = new MachineRef(new FoliaBlockPosition(world, 16 + i, 64, 8), silo.type(),
                    UUID.randomUUID(), owner);
            var ticket = UUID.randomUUID();
            var member = JSON.convertValue(Map.of("hub", id, "ticket", ticket), membership);
            boolean target = i == 2;
            var initial = target ? Map.of("amount", 0) : Map.of("sample", samples.get(i), "amount", 1);
            var result = Map.of("sample", samples.get(i), "amount", target ? 3 : 0);
            intent.addAll(List.of(id.toString(), ref.instanceId().toString(), id.toString(), ticket.toString(), "1"));
            intent.addAll(target ? List.of("3", "0", "", "", "")
                    : List.of("1", "1", "1", samples.get(i).encoded(), "64"));
            before.put(ref.instanceId(), codec.encode(ref, 1,
                    Map.of("logistics", member, STOCK, JSON.convertValue(initial, stock))));
            after.put(ref.instanceId(), codec.encode(ref, 2,
                    Map.of("logistics", member, STOCK, JSON.convertValue(result, stock))));
        }
        for (var row : before.values()) {
            var placement = new WorkshopStore.Batch(owner, UUID.randomUUID(), Map.of(),
                    Map.of(row.ref().instanceId(), row), null);
            await(journal.internal(archive, placement.changes(),
                    new Transfer(placement.operation(), 1, Transfer.Status.COMMITTED)));
        }
        assertEquals(old, reloadInternalStocks().get(id));

        var recipe = Map.of("recipeId", recipeId, "version", 1, "inputs", List.of(powder, meal),
                "output", fertilizer, "amount", 3);
        var book = JSON.convertValue(Map.of("entries", Map.of(pattern, recipe)), patterns);
        var registered = codec.encode(hub, 2, Map.of("logistics", routes, "craft_patterns", book));
        var registration = new WorkshopStore.Batch(new WorkshopJournal.Identity(owner, owner, id, false, register),
                Map.of(id, old), Map.of(id, registered), null);
        await(journal.internal(archive, registration.changes(), new Transfer(pattern, 1, Transfer.Status.COMMITTED)));
        var loaded = reloadInternalStocks();
        assertEquals(registered, loaded.get(id));

        // 三仓尚未变化，但中枢前像过期。条件写失败时不能有任何扣料、定品或成交回执。
        var other = new WorkshopRequest(UUID.randomUUID(), "hub.craft", intent);
        var stale = new WorkshopStore.Batch(new WorkshopJournal.Identity(owner, owner, id, false, other),
                before, after, null);
        var attempted = new Transfer(other.opId(), 3, Transfer.Status.COMMITTED);
        assertThrows(ExecutionException.class, () -> await(journal.internal(archive, stale.changes(), attempted)));
        assertNull(journal.previous(stale.identity(), archive));
        assertEquals(loaded, reloadInternalStocks());

        before.put(id, registered);
        var request = new WorkshopRequest(UUID.randomUUID(), "hub.craft", intent);
        var craft = new WorkshopJournal.Identity(owner, owner, id, false, request);
        var receipt = new Transfer(request.opId(), 3, Transfer.Status.COMMITTED);
        await(journal.internal(archive, new WorkshopStore.Batch(craft, before, after, null).changes(), receipt));
        var expected = new HashMap<>(loaded);
        expected.putAll(after);
        assertEquals(expected, reloadInternalStocks());
        assertEquals(receipt, journal.previous(craft, archive));

        var empty = JSON.convertValue(Map.of("entries", Map.of()), patterns);
        var revoked = codec.encode(hub, 3, Map.of("logistics", routes, "craft_patterns", empty));
        var revoke = new WorkshopJournal.Identity(owner, owner, id, false,
                WorkshopRequest.of(UUID.randomUUID(), "hub.revoke", "2", pattern.toString()));
        var removal = new WorkshopStore.Batch(revoke, Map.of(id, registered), Map.of(id, revoked), null);
        await(journal.internal(archive, removal.changes(),
                new Transfer(removal.operation(), 1, Transfer.Status.COMMITTED)));
        expected.put(id, revoked);
        assertEquals(expected, reloadInternalStocks());
    }

    /** 从独立算例给出期望原文，交由离线目录选取实际库存类型，避免复用计分实现计算期望。 */
    private MachineRecord recyclerState(long revision, long progress, int count, @Nullable StackSample sample) {
        var type = Objects.requireNonNull(codec.inventoryType(recycler.type(), "recycler"));
        var body = JSON.createObjectNode().put("version", 1).put("progress", progress).put("productCount", count);
        body.set("product", JSON.valueToTree(sample));
        return codec.encode(recycler, revision, Map.of("recycler", JSON.treeToValue(body, type)));
    }

    private WorkshopJournal.Changes recyclerChanges(MachineRecord before, MachineRecord after,
                                                    WorkshopRequest request) {
        var identity = new WorkshopJournal.Identity(owner, owner, recycler.instanceId(), false, request);
        var key = recycler.instanceId().toString();
        return new WorkshopJournal.Changes(identity, Map.of(key, before.raw()), Map.of(key, after.raw()), null);
    }

    private WorkshopJournal.Pending prepareRecycler(WorkshopJournal.Changes changes, Transfer.Slot slot)
            throws Exception {
        var id = changes.identity().request().opId();
        var previous = storage.inspect(unit)
                .map(fact -> fact.applied() ? fact.afterReceipt() : fact.beforeReceipt()).orElse("");
        var target = new Delivery.Target(unit, "player:" + owner, "playerdata/" + owner, previous, id.toString());
        int amount = Math.abs(slot.beforeCount() - slot.afterCount());
        var plan = new Transfer.Plan(target.endpoint(), List.of(slot), amount);
        codec.verify(changes, plan);
        return await(journal.prepare(archive, UUID.randomUUID(), changes, target, plan));
    }

    /** 只交给核账层数据库快照和盘面事实。结案时使用重新读出的原票，不沿用内存中的预留。 */
    private MachineRecord recoverRecycler(WorkshopJournal.Changes changes, Transfer.Slot slot,
                                          String stage, String mark) throws Exception {
        var identity = changes.identity();
        var id = identity.request().opId();
        int amount = Math.abs(slot.beforeCount() - slot.afterCount());
        var pending = prepareRecycler(changes, slot);
        if (stage.equals("ARMED")) {
            pending = await(journal.arm(pending, proof(pending, false)));
        }
        boolean applied = mark.equals("AFTER");
        if (!mark.equals("NONE")) {
            disk(fact(proof(pending, applied), true));
        }
        var check = inspect();
        var key = recycler.instanceId().toString();
        assertEquals(List.of(id), check.ids());
        assertEquals(changes.before().get(key), check.machines().get(recycler.instanceId()).raw());
        assertEquals(Transfer.Status.UNCERTAIN, journal.previous(identity, archive).status());
        var decision = check.decisions().getFirst();
        var receipt = await(journal.finish(decision.pending(), decision.evidence()));
        assertEquals(new Transfer(id, applied ? amount : 0,
                applied ? Transfer.Status.COMMITTED : Transfer.Status.REJECTED), receipt);
        assertEquals(receipt, journal.previous(identity, archive));
        var settled = inspect();
        assertTrue(settled.decisions().isEmpty());
        var actual = settled.machines().get(recycler.instanceId());
        assertEquals((applied ? changes.after() : changes.before()).get(key), actual.raw());
        return actual;
    }

    private MachineRecord registerRecycler() throws Exception {
        var initial = codec.initial(recycler);
        assertTrue(codec.removable(initial));
        var register = WorkshopRequest.of(UUID.randomUUID(), "register");
        var identity = new WorkshopJournal.Identity(owner, null, recycler.instanceId(), true, register);
        var installation = new WorkshopJournal.Changes(identity, Map.of(),
                Map.of(recycler.instanceId().toString(), initial.raw()), null);
        await(journal.internal(archive, installation, new Transfer(register.opId(), 1, Transfer.Status.COMMITTED)));
        return initial;
    }

    /** 同一本账先收整叠甘蔗，再收恰够一枚的猫尾穗。两笔正常结案后从库中复核原号与结余。 */
    @Test
    void recyclerReadsWholeAndExactDepositsInTheSameHistory() throws Exception {
        var initial = registerRecycler();
        var whole = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "1", "1", "3", "61", "61",
                CANE.encoded(), "64", "0", "0", "0", "0", AMBER.encoded(), "64");
        var partial = recyclerState(2, 610_000, 0, null);
        var first = recyclerChanges(initial, partial, whole);
        var ear = new StackSample(1, "ZWFy", 64);
        var exact = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "2", "1", "5", "64", "16",
                ear.encoded(), "64", "1", "0", "0", "0", AMBER.encoded(), "64");
        var result = recyclerState(3, 10_000, 1, AMBER);
        var second = recyclerChanges(partial, result, exact);
        for (var step : List.of(Map.entry(first, new Transfer.Slot(3, CANE, 61, null, 0)),
                Map.entry(second, new Transfer.Slot(5, ear, 64, ear, 48)))) {
            var pending = prepareRecycler(step.getKey(), step.getValue());
            var armed = await(journal.arm(pending, proof(pending, false)));
            var saved = proof(armed, true);
            disk(fact(saved, true));
            await(journal.finish(armed, saved));
        }
        var history = inspect();
        assertTrue(history.decisions().isEmpty());
        assertEquals(result.raw(), history.machines().get(recycler.instanceId()).raw());
        assertEquals(new Transfer(whole.opId(), 61, Transfer.Status.COMMITTED),
                journal.previous(first.identity(), archive));
        assertEquals(new Transfer(exact.opId(), 16, Transfer.Status.COMMITTED),
                journal.previous(second.identity(), archive));
        var changed = new ArrayList<>(exact.arguments());
        changed.set(4, "64");
        var reused = new WorkshopRequest(exact.opId(), exact.action(), changed);
        var conflict = new WorkshopJournal.Identity(owner, owner, recycler.instanceId(), false, reused);
        assertThrows(WorkshopJournal.Conflict.class, () -> journal.previous(conflict, archive));
    }

    /** 整叠高值种袋后只扣一根甘蔗，再按背包实际容纳量领货。扣料与领货各在相同阶段中断。 */
    @ParameterizedTest
    @CsvSource({"PREPARED,NONE", "PREPARED,BEFORE", "ARMED,BEFORE", "ARMED,AFTER"})
    void recyclerRestartPreservesProgressAndSettlesOnlyDeliveredAmber(String stage, String mark) throws Exception {
        var initial = registerRecycler();

        var seeds = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "1", "1", "4", "64", "64",
                SEED.encoded(), "64", "-1", "200", "200", "200", AMBER.encoded(), "64");
        var first = recyclerChanges(initial, recyclerState(2, 998_400, 8, AMBER), seeds);
        var stocked = recoverRecycler(first, new Transfer.Slot(4, SEED, 64, null, 0), "ARMED", "AFTER");
        var cane = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "2", "1", "5", "64", "1",
                CANE.encoded(), "64", "0", "0", "0", "0", AMBER.encoded(), "64");
        var single = recyclerChanges(stocked, recyclerState(3, 8_400, 9, AMBER), cane);
        var ready = recoverRecycler(single, new Transfer.Slot(5, CANE, 64, CANE, 63), stage, mark);
        assertFalse(codec.removable(ready));

        boolean applied = mark.equals("AFTER");
        var take = WorkshopRequest.of(UUID.randomUUID(), "recycler.take", Long.toString(ready.revision()), "1",
                AMBER.encoded(), "64", applied ? "9" : "8");
        var partial = applied ? recyclerState(4, 8_400, 6, AMBER) : recyclerState(3, 998_400, 5, AMBER);
        var remaining = recoverRecycler(recyclerChanges(ready, partial, take),
                new Transfer.Slot(7, AMBER, 61, AMBER, 64), stage, mark);
        if (applied) {
            var last = WorkshopRequest.of(UUID.randomUUID(), "recycler.take", "4", "1", AMBER.encoded(), "64", "6");
            var empty = recoverRecycler(recyclerChanges(remaining, recyclerState(5, 8_400, 0, null), last),
                    new Transfer.Slot(8, null, 0, AMBER, 6), "ARMED", "AFTER");
            assertFalse(codec.removable(empty));
        }
        assertEquals(new Transfer(seeds.opId(), 64, Transfer.Status.COMMITTED),
                journal.previous(first.identity(), archive));
        var reused = new WorkshopRequest(seeds.opId(), cane.action(), cane.arguments());
        var conflict = new WorkshopJournal.Identity(owner, owner, recycler.instanceId(), false, reused);
        assertThrows(WorkshopJournal.Conflict.class, () -> journal.previous(conflict, archive));
    }

    /** 逐件累加独立验证种袋整叠边界。非整叠种袋只准一件，旧库存不能连同请求一起换成另一份出口样品。 */
    @Test
    void recyclerRejectsAlteredFactsPartialDebitsAndTruncatedOutputs() {
        var before = recyclerState(7, 10_000, 55, AMBER);
        var endpoint = "player:" + owner;
        long total = 10_000;
        for (int amount = 1; amount <= 64; amount++) {
            total += 140_600;
            var size = Integer.toString(amount);
            var request = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "7", "1", "3", size, size,
                    SEED.encoded(), "64", "-1", "200", "200", "200", AMBER.encoded(), "64");
            var plan = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(3, SEED, amount, null, 0)), amount);
            var after = recyclerState(8, total % 1_000_000, 55 + (int) (total / 1_000_000), AMBER);
            codec.verify(recyclerChanges(before, after, request), plan);
        }
        var partial = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "7", "1", "3", "64", "2",
                SEED.encoded(), "64", "-1", "200", "200", "200", AMBER.encoded(), "64");
        var split = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(3, SEED, 64, SEED, 62)), 2);
        assertFalse(codec.supports(recyclerChanges(before, recyclerState(8, 291_200, 55, AMBER), partial), split));

        var request = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "7", "1", "3", "64", "64",
                SEED.encoded(), "64", "-1", "200", "200", "200", AMBER.encoded(), "64");
        var plan = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(3, SEED, 64, null, 0)), 64);
        var full = recyclerState(8, 8_400, 64, AMBER);
        codec.verify(recyclerChanges(before, full, request), plan);
        assertFalse(codec.supports(recyclerChanges(recyclerState(7, 10_000, 56, AMBER), full, request), plan));
        assertFalse(codec.supports(recyclerChanges(before, recyclerState(8, 8_401, 64, AMBER), request), plan));
        assertFalse(codec.supports(recyclerChanges(before, recyclerState(8, 8_400, 63, AMBER), request), plan));
        var altered = List.of("6", "2", "4", "63", "1", CANE.encoded(), "16", "0",
                "199", "199", "199", ITEM.encoded(), "16");
        for (int i = 0; i < altered.size(); i++) {
            var args = new ArrayList<>(request.arguments());
            args.set(i, altered.get(i));
            var forged = new WorkshopRequest(request.opId(), request.action(), args);
            var result = i == 11 ? recyclerState(8, 8_400, 64, ITEM) : full;
            assertFalse(codec.supports(recyclerChanges(before, result, forged), plan), "被篡改的参数序号 " + i);
        }
        var cane = WorkshopRequest.of(UUID.randomUUID(), "recycler.put", "8", "1", "5", "1", "1",
                CANE.encoded(), "64", "0", "0", "0", "0", AMBER.encoded(), "64");
        var debit = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(5, CANE, 1, null, 0)), 1);
        assertFalse(codec.supports(recyclerChanges(full, recyclerState(9, 18_400, 64, AMBER), cane), debit));
        var take = WorkshopRequest.of(UUID.randomUUID(), "recycler.take", "8", "1", AMBER.encoded(), "64", "1");
        var one = new Transfer.Plan(endpoint, List.of(new Transfer.Slot(9, null, 0, AMBER, 1)), 1);
        codec.verify(recyclerChanges(full, recyclerState(9, 8_400, 63, AMBER), take), one);
        assertFalse(codec.supports(recyclerChanges(full, recyclerState(9, 0, 63, AMBER), take), one));
    }

    /** 核对两种方向的原号拒绝、成交、晚到结果、再次核对和旧号重提。 */
    @ParameterizedTest
    @CsvSource({"true,PREPARED,NONE", "true,PREPARED,BEFORE", "true,ARMED,BEFORE", "true,ARMED,AFTER",
            "false,PREPARED,NONE", "false,PREPARED,BEFORE", "false,ARMED,BEFORE", "false,ARMED,AFTER"})
    void restartSettlesOnlyTheOriginalTicket(boolean deposit, String stage, String mark) throws Exception {
        var pending = reserve(deposit);
        if (stage.equals("ARMED")) {
            pending = await(journal.arm(pending, proof(pending, false)));
        }
        if (!mark.equals("NONE")) {
            disk(fact(proof(pending, mark.equals("AFTER")), true));
        }
        var identity = pending.intent().changes().identity();
        var opId = identity.request().opId();
        var rows = journal.snapshot();
        var check = inspect();
        assertEquals(List.of(opId), check.ids());
        assertEquals(machine(1, 215), check.machines().get(instance).raw());
        assertEquals(rows, journal.snapshot());
        assertEquals(Transfer.Status.UNCERTAIN, journal.previous(identity, archive).status());
        var decision = check.decisions().getFirst();
        var result = await(journal.finish(decision.pending(), decision.evidence()));
        boolean applied = mark.equals("AFTER");
        assertEquals(applied ? Transfer.Status.COMMITTED : Transfer.Status.REJECTED, result.status());
        assertEquals(result, journal.previous(identity, archive));
        assertTrue(inspect().decisions().isEmpty());
        assertEquals(applied ? machine(2, deposit ? 216 : 214) : machine(1, 215),
                inspect().machines().get(instance).raw());
        assertFalse(journal.snapshot().get("registry").containsKey("pending/" + opId));
        boolean savedBefore = stage.equals("PREPARED") && mark.equals("BEFORE");
        assertEquals(applied || savedBefore, journal.snapshot().get("operation/" + opId).containsKey("proof"));
        if (savedBefore) {
            var state = JSON.readValue(journal.snapshot().get(WorkshopJournal.unitKey(unit)).get("state"),
                    WorkshopJournal.Unit.class);
            assertEquals(1, state.generation());
            assertEquals(0, state.committed());
            when(storage.inspect(unit)).thenReturn(Optional.empty());
            assertThrows(IllegalStateException.class, this::inspect);
        }
    }

    /** 前一笔成交过后允许玩家合法移走实物。后一次拒绝不能抹除水位或使旧成交重复。 */
    @Test
    void terminalHistoryTracksTheLastAppliedSequenceAcrossRejectedAttempts() throws Exception {
        var first = reserve(true);
        first = await(journal.arm(first, proof(first, false)));
        var saved = proof(first, true);
        await(journal.finish(first, saved));
        disk(fact(saved, false));
        assertTrue(inspect().decisions().isEmpty());
        var second = reserve(false);
        assertEquals(1, second.intent().ticket().previous());
        assertNull(inspect().decisions().getFirst().evidence());
        await(journal.finish(second, null));
        var third = reserve(false);
        third = await(journal.arm(third, proof(third, false)));
        disk(fact(proof(third, false), true));
        await(journal.finish(third, null));
        assertTrue(inspect().decisions().isEmpty());
        var state = JSON.readValue(journal.snapshot().get(WorkshopJournal.unitKey(unit)).get("state"),
                WorkshopJournal.Unit.class);
        assertEquals(3, state.sequence());
        assertEquals(1, state.committed());
        disk(fact(saved, true));
        assertThrows(IllegalStateException.class, this::inspect);
        disk(fact(proof(third, true), true));
        assertThrows(IllegalStateException.class, this::inspect);
        when(storage.units()).thenReturn(Set.of());
        assertThrows(IllegalStateException.class, this::inspect);
    }

    /** 相同玩家重新取得持久前像时，不能遗失上一次业务回执。 */
    @Test
    void nextSavedBeforeMustRetainThePreviousReceipt() throws Exception {
        var first = reserve(false);
        var armed = await(journal.arm(first, proof(first, false)));
        var after = proof(armed, true);
        await(journal.finish(armed, after));
        disk(fact(after, true));
        var next = reserve(false, "");
        disk(fact(proof(next, false), true));
        var error = assertThrows(IllegalStateException.class, this::inspect);
        assertTrue(error.getMessage().contains("回执"));
        assertEquals(Transfer.Status.UNCERTAIN, journal.previous(next.intent().changes().identity(), archive).status());
    }

    /** 操作号、票、封签和水位均连续也不能让两笔交付重复抵扣同一次仓库修订。 */
    @Test
    void twoCommittedTransfersCannotShareOneStockRevision() throws Exception {
        for (int i = 0; i < 2; i++) {
            var prepared = reserve(false);
            var armed = await(journal.arm(prepared, proof(prepared, false)));
            var after = proof(armed, true);
            await(journal.finish(armed, after));
            disk(fact(after, true));
            if (i == 0) {
                assertTrue(inspect().decisions().isEmpty());
                assertEquals(1, jdbc.update("update general_data set o_value=? where namespace=? and target=? and o_key=?",
                        machine(1, 215), "teaneko.workshop", "registry", "site/" + instance));
                new GeneralEasyData(context.getBean(IEasyDataService.class), "teaneko.workshop").get("registry").refresh();
            }
        }
        var error = assertThrows(IllegalStateException.class, this::inspect);
        assertTrue(error.getMessage().contains("共用同一次机器修订"));
    }

    /** 放架中断只认原玩家档的授权和前后像。首格双手同号，不能单独补扣工具或把旧票当新票。 */
    @ParameterizedTest
    @CsvSource({"PREPARED,NONE,7", "PREPARED,BEFORE,40", "ARMED,BEFORE,7", "ARMED,AFTER,7",
            "ARMED,AFTER,40", "PREPARED,BEFORE,2", "ARMED,BEFORE,2", "ARMED,AFTER,2"})
    void interruptedHandDebitResolvesOnlyTheOriginalAttempt(String stage, String mark, int hand) throws Exception {
        var key = UUID.randomUUID();
        String player = "player:" + owner;
        String file = "p1|" + owner + "|world/players/data/" + owner + ".dat";
        var material = new Transfer.Slot(40, ITEM, 64, ITEM, 63);
        var slots = switch (hand) {
            case 7 -> List.of(new Transfer.Slot(7, ITEM, 1, null, 0));
            case 40 -> List.of(material);
            default -> List.of(material, new Transfer.Slot(hand, CANE, 1, null, 0));
        };
        var plan = Transfer.Plan.debit(player, slots);
        String payload = "放置依据|" + key;
        var request = WorkshopRequest.of(UUID.randomUUID(), WorkshopJournal.DEBIT, payload);
        var identity = new WorkshopJournal.Identity(owner, owner, key, false, request);
        var changes = new WorkshopJournal.Changes(identity, Map.of(), Map.of(), null);
        var target = new Delivery.Target(file, player, file + "#teaneko:workshop/player_receipt",
                "", request.opId().toString());
        var pending = await(journal.prepare(archive, UUID.randomUUID(), changes, target, plan));
        var original = pending.intent();
        assertThrows(IllegalArgumentException.class, () -> new WorkshopJournal.Intent(4, original.stage(),
                changes, original.ticket(), original.floor(), null));
        if (stage.equals("ARMED")) {
            pending = await(journal.arm(pending, proof(pending, false)));
        }
        boolean applied = mark.equals("AFTER");
        if (!mark.equals("NONE")) {
            var saved = proof(pending, applied);
            when(storage.units()).thenReturn(Set.of(file));
            when(storage.inspect(file)).thenReturn(Optional.of(fact(saved, false)));
            assertThrows(IllegalStateException.class, this::inspect);
            when(storage.inspect(file)).thenReturn(Optional.of(fact(saved, true)));
        }
        var cold = inspect();
        assertTrue(cold.exchanges().isEmpty());
        var decision = cold.decisions().getFirst();
        assertEquals(decision, inspect().decisions().getFirst());
        var result = await(journal.finish(decision.pending(), decision.evidence()));
        assertEquals(applied ? Transfer.Status.COMMITTED : Transfer.Status.REJECTED, result.status());
        assertEquals(applied ? slots.size() : 0, result.amount());
        assertEquals(result, journal.previous(identity, archive));
        var restored = inspect();
        assertTrue(restored.decisions().isEmpty());
        assertEquals(applied ? Map.of(key, payload) : Map.of(), restored.exchanges());
        assertEquals(restored.exchanges(), inspect().exchanges());
        assertEquals(machine(1, 215), restored.machines().get(instance).raw());
        if (applied) {
            // 原架立即拆回。沿用旧领取票，上一笔双手扣件的水位与原回执必须连续。
            var returnKey = UUID.randomUUID();
            String receipt = "取回依据|" + returnKey;
            var refund = WorkshopRequest.of(UUID.randomUUID(), WorkshopJournal.EXCHANGE, receipt);
            var receiver = new WorkshopJournal.Identity(owner, owner, returnKey, false, refund);
            var returned = Transfer.Plan.exchange(player, List.of(new Transfer.Slot(7, null, 0, ITEM, 1)), 1, -1);
            var destination = new Delivery.Target(file, player, target.identity(), target.afterReceipt(),
                    refund.opId().toString());
            var claim = await(journal.prepare(archive, UUID.randomUUID(),
                    new WorkshopJournal.Changes(receiver, Map.of(), Map.of(), null), destination, returned));
            var armed = await(journal.arm(claim, proof(claim, false)));
            when(storage.inspect(file)).thenReturn(Optional.of(fact(proof(armed, true), true)));
            var next = inspect();
            assertEquals(Map.of(key, payload), next.exchanges());
            var returnedOnce = next.decisions().getFirst();
            assertEquals(1, await(journal.finish(returnedOnce.pending(), returnedOnce.evidence())).amount());
            assertEquals(Map.of(key, payload, returnKey, receipt), inspect().exchanges());
            assertTrue(inspect().decisions().isEmpty());
        }
    }

    /** 已授权后中断时，单件原槽换出两种产物只认同一张票的盘面。前像可重试，后像永久核销。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void interruptedExchangeSettlesOneBusinessKey(boolean applied) throws Exception {
        var key = UUID.randomUUID();
        String file = "p1|" + owner + "|world/players/data/" + owner + ".dat";
        String payload = "原始依据|" + UUID.randomUUID();
        var plan = Transfer.Plan.exchange("player:" + owner, List.of(
                new Transfer.Slot(1, ITEM, 1, SEED, 1), new Transfer.Slot(8, CANE, 5, CANE, 7)), 3, 1);
        var request = WorkshopRequest.of(UUID.randomUUID(), WorkshopJournal.EXCHANGE, payload);
        var identity = new WorkshopJournal.Identity(owner, owner, key, false, request);
        var changes = new WorkshopJournal.Changes(identity, Map.of(), Map.of(), null);
        var target = new Delivery.Target(file, plan.endpoint(), file + "#teaneko:workshop/player_receipt",
                "", request.opId().toString());
        var prepared = await(journal.prepare(archive, UUID.randomUUID(), changes, target, plan));
        var armed = await(journal.arm(prepared, proof(prepared, false)));
        var saved = fact(proof(armed, applied), true);
        when(storage.units()).thenReturn(Set.of(file));
        when(storage.inspect(file)).thenReturn(Optional.of(saved));
        var cold = inspect();
        assertTrue(cold.exchanges().isEmpty());
        var decision = cold.decisions().getFirst();
        var result = await(journal.finish(decision.pending(), decision.evidence()));
        assertEquals(applied ? Transfer.Status.COMMITTED : Transfer.Status.REJECTED, result.status());
        assertEquals(applied ? 3 : 0, result.amount());
        assertEquals(applied ? Map.of(key, payload) : Map.of(), inspect().exchanges());
        if (!applied) {
            var retry = WorkshopRequest.of(UUID.randomUUID(), WorkshopJournal.EXCHANGE, "重试依据");
            var second = new WorkshopJournal.Identity(owner, owner, key, false, retry);
            var next = new Delivery.Target(file, plan.endpoint(), target.identity(), "", retry.opId().toString());
            var attempt = await(journal.prepare(archive, UUID.randomUUID(),
                    new WorkshopJournal.Changes(second, Map.of(), Map.of(), null), next, plan));
            var granted = await(journal.arm(attempt, proof(attempt, false)));
            var after = proof(granted, true);
            await(journal.finish(granted, after));
            when(storage.inspect(file)).thenReturn(Optional.of(fact(after, true)));
            assertEquals(Map.of(key, "重试依据"), inspect().exchanges());
        }
        var broken = new HashMap<>(journal.snapshot());
        var registry = new HashMap<>(broken.get("registry"));
        registry.remove("exchange/" + key);
        broken.put("registry", registry);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(broken, storage, codec));
    }

    /** 用独立的空机签发一件，原仓库 215 件始终不是返还来源。 */
    private WorkshopReturn dismantle() throws Exception {
        var old = codec.initial(recycler);
        var entry = old.ref().instanceId();
        var placement = UUID.randomUUID();
        var register = new WorkshopJournal.Identity(owner, null, entry, true,
                WorkshopRequest.of(placement, "register"));
        await(journal.internal(archive, new WorkshopJournal.Changes(register, Map.of(),
                Map.of(entry.toString(), old.raw()), null), new Transfer(placement, 1, Transfer.Status.COMMITTED)));
        var source = new WorkshopReturn(archive, old.ref(), old.revision(), UUID.randomUUID(), owner, ITEM);
        var removal = new WorkshopJournal.Changes(WorkshopJournal.retirement(source),
                Map.of(entry.toString(), old.raw()), Map.of(), entry.toString());
        await(journal.internal(archive, removal, new Transfer(source.removal(), 1, Transfer.Status.COMMITTED)));
        assertEquals(Map.of(source.removal(), source), inspect().available());
        return source;
    }

    /** 只以玩家正式单元的原票、原槽和水位裁定。重启中再次退出也不能重建已消费的权利。 */
    @ParameterizedTest
    @CsvSource({"PREPARED,NONE", "PREPARED,BEFORE", "ARMED,BEFORE", "ARMED,AFTER"})
    void restartRedeemsOnlyTheFrozenMachine(String stage, String mark) throws Exception {
        var source = dismantle();
        var id = UUID.randomUUID();
        var identity = new WorkshopJournal.Identity(owner, owner, recycler.instanceId(), false, source.request(id));
        var changes = new WorkshopJournal.Changes(identity, Map.of(), Map.of(), null);
        String file = "p1|" + owner + "|world/players/data/" + owner + ".dat";
        var target = new Delivery.Target(file, "player:" + owner, file + "#teaneko:workshop/player_receipt",
                "", id.toString());
        var plan = new Transfer.Plan(target.endpoint(), List.of(new Transfer.Slot(2, ITEM, 63, ITEM, 64)), 1);
        var pending = await(journal.prepare(archive, UUID.randomUUID(), changes, target, plan));
        var original = journal.snapshot();
        var altered = new HashMap<>(original);
        var registry = new HashMap<>(original.get("registry"));
        String key = "return/" + source.removal();
        assertEquals(source.held(id), registry.put(key, source.encode()));
        altered.put("registry", registry);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(altered, storage, codec));
        if (stage.equals("ARMED")) {
            pending = await(journal.arm(pending, proof(pending, false)));
        }
        boolean applied = mark.equals("AFTER");
        if (!mark.equals("NONE")) {
            var actual = fact(proof(pending, applied), true);
            when(storage.units()).thenReturn(Set.of(file));
            when(storage.inspect(file)).thenReturn(Optional.of(actual));
        }
        var decision = inspect().decisions().getFirst();
        assertEquals(decision, inspect().decisions().getFirst());
        assertTrue(inspect().available().isEmpty());
        var result = await(journal.finish(decision.pending(), decision.evidence()));
        assertEquals(applied ? Transfer.Status.COMMITTED : Transfer.Status.REJECTED, result.status());
        assertEquals(result, journal.previous(identity, archive));
        var cold = inspect();
        assertTrue(cold.decisions().isEmpty());
        assertEquals(applied ? Map.of() : Map.of(source.removal(), source), cold.available());
        assertEquals(cold.available(), inspect().available());
        assertEquals(machine(1, 215), cold.machines().get(instance).raw());
        assertFalse(cold.machines().containsKey(recycler.instanceId()));
        var broken = new HashMap<>(journal.snapshot());
        registry = new HashMap<>(broken.get("registry"));
        if (applied) {
            registry.put(key, source.encode());
        } else {
            registry.remove(key);
        }
        broken.put("registry", registry);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(broken, storage, codec));
    }

    /** 同机型不同组件、冒领人、地面来源与多件计划都不能通过返还校验。 */
    @Test
    void returningCannotChangeThePlayerOrSpendASecondItem() throws Exception {
        var source = dismantle();
        var request = source.request(UUID.randomUUID());
        var identity = new WorkshopJournal.Identity(owner, owner, recycler.instanceId(), false, request);
        var changes = new WorkshopJournal.Changes(identity, Map.of(), Map.of(), null);
        var single = new Transfer.Slot(0, null, 0, ITEM, 1);
        assertFalse(codec.supports(changes, new Transfer.Plan("player:" + UUID.randomUUID(), List.of(single), 1)));
        assertFalse(codec.supports(changes, new Transfer.Plan("container:" + owner, List.of(single), 1)));
        assertFalse(codec.supports(changes, new Transfer.Plan("player:" + owner,
                List.of(new Transfer.Slot(0, null, 0, SEED, 1)), 1)));
        assertFalse(codec.supports(changes, new Transfer.Plan("player:" + owner,
                List.of(new Transfer.Slot(0, null, 0, ITEM, 2)), 2)));
        var rows = new HashMap<>(journal.snapshot());
        var registry = new HashMap<>(rows.get("registry"));
        registry.put("return/" + UUID.randomUUID(), source.encode());
        rows.put("registry", registry);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(rows, storage, codec));
    }

    /** 单纯移除机器原文或撤去拆机标记，都不应通过反向核账。 */
    @Test
    void registrationAndRemovalReceiptsRequireTheMatchingDirectory() throws Exception {
        String key = instance.toString();
        var missing = new HashMap<>(journal.snapshot());
        var registry = new HashMap<>(missing.get("registry"));
        String raw = registry.remove("site/" + key);
        missing.put("registry", registry);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(missing, storage, codec));
        var request = WorkshopRequest.of(UUID.randomUUID(), "remove");
        var identity = new WorkshopJournal.Identity(owner, null, instance, true, request);
        var removal = new WorkshopJournal.Changes(identity, Map.of(key, raw), Map.of(), key);
        await(journal.internal(archive, removal, new Transfer(request.opId(), 1, Transfer.Status.COMMITTED)));
        assertEquals(request.opId(), inspect().retired().get(instance));
        assertTrue(inspect().available().isEmpty());
        var rollback = new HashMap<>(journal.snapshot());
        registry.put("site/" + key, raw);
        rollback.put("registry", registry);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(rollback, storage, codec));
    }

    /** 旧版已成交外发既有机器后像，迁移不能把同一台仓库退回扣减之前。 */
    @Test
    void legacyReceiptCannotCertifyAnEarlierMachineRevision() {
        var operation = UUID.randomUUID();
        var receipt = new WorkshopJournal.Receipt(owner, new Transfer(operation, 1, Transfer.Status.COMMITTED));
        var slot = new Transfer.Slot(3, null, 0, ITEM, 1);
        var plan = new Transfer.Plan("player:" + owner, List.of(slot), 1);
        var key = instance.toString();
        var raw = machine(1, 215);
        var next = machine(2, 214);
        var detail = JSON.writeValueAsString(Map.of("opId", operation, "machines", List.of(instance), "plan", plan,
                "before", Map.of(key, raw), "after", Map.of(key, next), "preparedAt", 1L));
        var rows = new HashMap<String, Map<String, String>>();
        rows.put("operation/" + operation, Map.of("outcome", JSON.writeValueAsString(receipt), "detail", detail));
        rows.put("registry", Map.of("site/" + key, raw));
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.verifyLegacy(rows, codec));
        rows.put("registry", Map.of("site/" + key, next));
        WorkshopInspection.verifyLegacy(rows, codec);
        rows.put("registry", Map.of("site/" + key, machine(3, 213)));
        WorkshopInspection.verifyLegacy(rows, codec);
    }

    /** 丢失登记不能掩盖正式文件上的标记，拒绝记录也能阻止旧机器被补成空仓。 */
    @Test
    void missingRegistrationOrRejectedMachineCannotBeInterpretedAsEmpty() throws Exception {
        var pending = reserve(true);
        when(storage.inspect(unit)).thenReturn(Optional.of(fact(proof(pending, true), true)));
        assertThrows(IllegalStateException.class, this::inspect);
        when(storage.inspect(unit)).thenReturn(Optional.empty());
        await(journal.finish(pending, null));
        var rows = new HashMap<>(journal.snapshot());
        var registry = new HashMap<>(rows.get("registry"));
        rows.put("registry", registry);
        registry.remove("site/" + instance);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(rows, storage, codec));
        registry.put("site/" + instance, machine(1, 216));
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(rows, storage, codec));
    }

    /** 任一端点证据受损时保留全部原文，无权写拒绝或补扣。 */
    @ParameterizedTest
    @ValueSource(strings = {"未授予却有后像", "缺档", "槽位变化", "错误世代", "旧票", "后像原文不同",
            "后像代次回退", "无占用", "孤立声明", "终态和未决并存", "机器前提变化", "未知单元"})
    void contradictoryProofsHaveNoAction(String fault) throws Exception {
        var prepared = reserve(true);
        var pending = fault.equals("未授予却有后像") ? prepared : await(journal.arm(prepared, proof(prepared, false)));
        var ticket = pending.intent().ticket();
        var op = ticket.opId();
        var proof = proof(pending, true);
        var disk = fact(proof, true);
        var rows = new HashMap<>(journal.snapshot());
        switch (fault) {
            case "槽位变化" -> disk(fact(proof, false));
            case "缺档" -> when(storage.units()).thenReturn(Set.of(unit));
            case "错误世代" -> when(storage.archive()).thenReturn(UUID.randomUUID());
            case "旧票" -> disk(new FoliaStorageFact(archive, disk.run(), disk.opId(), UUID.randomUUID(),
                    disk.sequence(), disk.previous(), unit, disk.endpoint(), disk.identity(), disk.beforeReceipt(),
                    disk.afterReceipt(), true, disk.generation(), disk.before(), disk.after(), true));
            case "后像原文不同" -> disk(fact(new Delivery.Proof(ticket, Delivery.Phase.AFTER, proof.generation(),
                    "其他样品", proof.after()), true));
            case "后像代次回退" -> disk(fact(new Delivery.Proof(ticket, Delivery.Phase.AFTER, 1,
                    proof.before(), proof.after()), true));
            case "无占用" -> rows.remove(WorkshopJournal.unitKey(unit));
            case "孤立声明" -> rows.put("registry", Map.of("durability", rows.get("registry").get("durability")));
            case "终态和未决并存" -> {
                var claim = rows.get("operation/" + op).get("claim");
                rows.put("operation/" + op, Map.of("claim", claim, "outcome", "非法终态"));
            }
            case "机器前提变化" -> {
                var changed = new HashMap<>(rows.get("registry"));
                changed.put("site/" + instance, machine(2, 214));
                rows.put("registry", changed);
            }
            case "未知单元" -> when(storage.units()).thenReturn(Set.of(unit, "其他世界"));
            default -> disk(disk);
        }
        var actual = journal.snapshot();
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(rows, storage, codec));
        assertEquals(actual, journal.snapshot());
    }

    /** 模拟提交在主库已生效，调用方收到失败。只有独立事务完整复读一致才允许返回成功。 */
    @Test
    void lostCommitAcknowledgmentsAreResolvedByFreshMultiTargetSnapshots() throws Exception {
        var tx = context.getBean(ConfigurableTransactionManager.class);
        var stages = new ArrayList<String>();
        var listener = new TransactionExecutionListener() {
            @Override
            public void afterCommit(TransactionExecution transaction, @Nullable Throwable failure) {
                if (!transaction.isReadOnly() && failure == null && stages.size() < 3) {
                    stages.add(transaction.getTransactionName());
                    throw new IllegalStateException("模拟已提交但响应丢失。");
                }
            }
        };
        tx.addListener(listener);
        try {
            var prepared = reserve(true);
            var armed = await(journal.arm(prepared, proof(prepared, false)));
            var after = proof(armed, true);
            var receipt = await(journal.finish(armed, after));
            assertEquals(3, stages.size());
            disk(fact(after, true));
            assertEquals(Transfer.Status.COMMITTED, receipt.status());
            assertEquals(machine(2, 216), inspect().machines().get(instance).raw());
            assertEquals(receipt, journal.previous(armed.intent().changes().identity(), archive));
        } finally {
            tx.getTransactionExecutionListeners().remove(listener);
        }
    }

    /** 预案生成后仍要原子比较机器原文，冲突时整笔回滚。 */
    @Test
    void changedMachineAfterInspectionCannotBeOverwritten() throws Exception {
        var prepared = reserve(false);
        var armed = await(journal.arm(prepared, proof(prepared, false)));
        disk(fact(proof(armed, true), true));
        var action = inspect().decisions().getFirst();
        jdbc.update("update general_data set o_value=? where namespace=? and target=? and o_key=?",
                machine(2, 214), "teaneko.workshop", "registry", "site/" + instance);
        var frozen = journal.snapshot();
        assertThrows(ExecutionException.class, () -> await(journal.finish(action.pending(), action.evidence())));
        assertEquals(frozen, journal.snapshot());
    }

    /** 旧库缺少写入条件仍允许只读核账，连接时不执行配置里的初始化 SQL。 */
    @Test
    void readingAnOldFileDoesNotApplyWriteSettingsOrRunInitialization(@TempDir Path directory) throws Exception {
        var file = directory.resolve("old.mv.db");
        var target = "jdbc:h2:file:" + directory.resolve("old").toString().replace('\\', '/')
                + ";DATABASE_TO_LOWER=TRUE";
        try (var connection = DriverManager.getConnection(target, "sa", "");
             var statement = connection.createStatement()) {
            statement.execute("create table general_data (id int primary key)");
            statement.execute("insert into general_data values (1)");
        }
        var original = Files.readAllBytes(file);
        var old = WorkshopArchiveFixture.configure(directory, target + ";INIT=DELETE FROM general_data");
        assertThrows(IllegalStateException.class, old::requireWriteConfiguration);
        var settings = FoliaSpringSettings.load(directory.resolve("plugins/TeaNekoMC"), "prod");
        try (var inspection = WorkshopOfflineDatabase.open(settings, true)) {
            var read = new JdbcTemplate(inspection.getBean(DataSource.class));
            assertEquals(Boolean.TRUE, read.queryForObject("select readonly()", Boolean.class));
            assertEquals(1, read.queryForObject("select count(*) from general_data", Integer.class));
        }
        assertArrayEquals(original, Files.readAllBytes(file));
        // 旧地址取得的首次登记仍属于同一文件。保留原票，只在停写的原 URL 上显式关闭写入延迟。
        var config = directory.resolve("plugins/TeaNekoMC/application-prod.properties");
        var properties = Files.readString(config).replace(";INIT=DELETE FROM general_data", "");
        Files.writeString(config, properties);
        var originalBinding = new WorkshopBinding(FoliaSpringSettings.load(config.getParent(), "prod"));
        try (var cold = mockStatic(FoliaStorageRecovery.class)) {
            cold.when(() -> FoliaStorageRecovery.publishOnce(any(), any())).thenAnswer(WorkshopArchiveFixture::publish);
            originalBinding.issue(originalBinding.inspect(null, Map.of()), "a".repeat(64));
        }
        var before = originalBinding.inspect(null, Map.of()).ticket();
        assertNotNull(before);
        Files.writeString(config, properties.replace(target, target + ";WRITE_DELAY=0"));
        var upgraded = FoliaSpringSettings.load(config.getParent(), "prod");
        var binding = new WorkshopBinding(upgraded);
        binding.requireWriteConfiguration();
        assertEquals(before, binding.inspect(null, Map.of()).ticket());
        try (var writable = WorkshopOfflineDatabase.open(upgraded, false)) {
            var source = writable.getBean(DataSource.class);
            new WorkshopDurability(source);
            assertEquals(1, new JdbcTemplate(source).queryForObject("select count(*) from general_data", Integer.class));
        }
    }

    /** 离线入口按原始输入授权，物理重做前不能要求先读损坏的存档头。 */
    @Test
    void offlineCommandValidatesInputAndSurvivesAnotherRecoveryRun() throws Exception {
        var prepared = reserve(true);
        var armed = await(journal.arm(prepared, proof(prepared, false)));
        disk(fact(proof(armed, true), true));
        var redo = new AtomicBoolean(true);
        try (var cold = mockStatic(FoliaStorageRecovery.class)) {
            cold.when(() -> FoliaStorageRecovery.probe(root)).thenAnswer(call ->
                    new FoliaStorageRecovery.Probe(archive, redo.get(), redo.get() ? "a".repeat(64) : "b".repeat(64)));
            cold.when(() -> FoliaStorageRecovery.open(root, false)).thenAnswer(call -> {
                assertFalse(redo.get());
                return storage;
            });
            cold.when(() -> FoliaStorageRecovery.open(root, true)).thenAnswer(call -> {
                redo.set(false);
                return storage;
            });
            var first = command("inspect", null);
            assertTrue(first.path("redo").asBoolean());
            assertFalse(first.path("clean").asBoolean());
            assertEquals(armed.intent().ticket().opId().toString(), first.path("pending").get(0).asString());
            assertThrows(IllegalStateException.class, () -> command("recover", "0".repeat(64)));
            assertTrue(redo.get());
            var recovered = command("recover", first.path("input").asString());
            assertTrue(recovered.path("clean").asBoolean());
            assertEquals("COMMITTED", recovered.path("decisions").get(0).path("status").asString());
            var checked = command("inspect", null);
            assertEquals(recovered.path("output"), checked.path("input"));
            assertTrue(checked.path("pending").isEmpty());
            var again = command("recover", checked.path("input").asString());
            assertTrue(again.path("decisions").isEmpty());
            assertEquals(checked.path("input"), again.path("output"));
            assertEquals(machine(2, 216), inspect().machines().get(instance).raw());
        }
    }

    /** 两个首次发布点和数据库提交分开中断，下一次只能使用同一份初始化票。 */
    @Test
    void initialRegistrationCanResumeBetweenEachPublicationWithoutChangingIdentity() throws Exception {
        jdbc.update("delete from general_data where namespace=?", "teaneko.workshop");
        root = Files.createDirectory(root.resolve("first")).toRealPath();
        var binding = WorkshopArchiveFixture.configure(root, url);
        var installed = new AtomicBoolean();
        var interrupt = new AtomicBoolean(true);
        var initial = root.resolve("plugins/TeaNekoMC/workshop-initial-v2.json");
        var bound = root.resolve("plugins/TeaNekoMC/workshop-bound-v2.json");
        try (var cold = mockStatic(FoliaStorageRecovery.class)) {
            cold.when(() -> FoliaStorageRecovery.probe(root)).thenAnswer(call ->
                    new FoliaStorageRecovery.Probe(installed.get() ? archive : null, false, "a".repeat(64)));
            cold.when(() -> FoliaStorageRecovery.publishOnce(any(), any())).thenAnswer(WorkshopArchiveFixture::publish);
            cold.when(() -> FoliaStorageRecovery.initialize(root)).thenAnswer(call -> {
                if (interrupt.getAndSet(false)) {
                    throw new IOException("模拟初始票已发布但世代还未发布。");
                }
                installed.set(true);
                return archive;
            });
            cold.when(() -> FoliaStorageRecovery.open(root, false)).thenReturn(storage);
            var fresh = command("inspect", null);
            assertTrue(fresh.path("fresh").asBoolean());
            assertTrue(Files.notExists(initial));
            assertThrows(IllegalStateException.class, () -> command("prepare", "f".repeat(64)));
            assertTrue(Files.notExists(initial));
            assertThrows(IllegalStateException.class, () -> command("prepare", fresh.path("input").asString()));
            String raw = Files.readString(initial);
            var interrupted = command("inspect", null);
            assertTrue(interrupted.path("initializing").asBoolean());
            assertFalse(interrupted.path("fresh").asBoolean());
            assertTrue(interrupted.path("archive").isNull());
            var ready = command("prepare", interrupted.path("input").asString());
            assertEquals(archive.toString(), ready.path("archive").asString());
            assertEquals(raw, Files.readString(initial));
            assertTrue(journal.snapshot().isEmpty());
            var signature = Objects.requireNonNull(binding.inspect(archive, Map.of()).ticket()).signature();
            await(journal.bind(WorkshopInspection.baseline(archive, signature, Map.of()), Map.of()));
            assertTrue(Files.notExists(bound));
            var pending = command("inspect", null);
            assertTrue(pending.path("initializing").asBoolean());
            assertTrue(pending.path("clean").asBoolean());
            binding.confirm(binding.inspect(archive, journal.snapshot()), null);
            assertFalse(command("inspect", null).path("initializing").asBoolean());
            assertThrows(IllegalStateException.class, () -> binding.inspect(archive, Map.of()));
            assertThrows(IllegalStateException.class, () -> binding.inspect(UUID.randomUUID(), journal.snapshot()));
            assertEquals(raw, Files.readString(initial));
        }
    }

    /** 未放行的库即使没有任何实存，也不得跳过登记摘要复核或改绑到另一空库。 */
    @Test
    void interruptedRegistrationRejectsChangedDatabaseAndIncorrectLegacyManifest() throws Exception {
        jdbc.update("delete from general_data where namespace=?", "teaneko.workshop");
        root = Files.createDirectory(root.resolve("damaged")).toRealPath();
        var binding = WorkshopArchiveFixture.prepare(root, url);
        var ticket = Objects.requireNonNull(binding.inspect(archive, Map.of()).ticket());
        var valid = WorkshopInspection.baseline(archive, ticket.signature(), Map.of());
        var invalid = new WorkshopJournal.Baseline(2, archive, valid.registration(), valid.legacyDigest(), 1);
        await(journal.bind(invalid, Map.of()));
        try (var cold = mockStatic(FoliaStorageRecovery.class)) {
            cold.when(() -> FoliaStorageRecovery.probe(root)).thenReturn(new FoliaStorageRecovery.Probe(
                    archive, false, "a".repeat(64)));
            cold.when(() -> FoliaStorageRecovery.open(root, false)).thenReturn(storage);
            assertThrows(IllegalStateException.class, () -> command("inspect", null));
        }
        var data = root.resolve("plugins/TeaNekoMC");
        var location = data.resolve("application-prod.properties");
        Files.writeString(location, Files.readString(location).replace(url, url.replace(";WRITE", "-different;WRITE")));
        var changed = new WorkshopBinding(FoliaSpringSettings.load(data, "prod"));
        assertThrows(IllegalStateException.class, () -> changed.inspect(archive, Map.of()));
        assertTrue(Files.notExists(data.resolve("workshop-bound-v2.json")));
        assertEquals(JSON.writeValueAsString(invalid), journal.snapshot().get("registry").get("durability"));
    }

    /** 可信旧库迁移只追加清单，不重写旧回执。再次运行不改变摘要。 */
    @Test
    void legacyMigrationPreservesReceiptsAndRefusesMissingOrUnresolvedEvidence() throws Exception {
        var existing = journal.snapshot();
        var registry = new HashMap<>(existing.get("registry"));
        registry.remove("durability");
        var key = existing.keySet().stream().filter(value -> value.startsWith("operation/")).findFirst().orElseThrow();
        var outcome = existing.get(key).get("outcome");
        var old = Map.of("registry", Map.copyOf(registry), key, Map.of("outcome", outcome));
        WorkshopInspection.verifyLegacy(old, codec);
        var mixed = new HashMap<>(old);
        registry.put("pending/" + UUID.randomUUID(), "无持久前像的旧意向");
        mixed.put("registry", registry);
        assertThrows(IllegalStateException.class, () -> WorkshopInspection.verifyLegacy(mixed, codec));
        jdbc.update("delete from general_data where namespace=? and o_key in ('durability','claim')",
                "teaneko.workshop");
        assertEquals(old, journal.snapshot());
        root = Files.createDirectory(root.resolve("legacy")).toRealPath();
        WorkshopArchiveFixture.configure(root, url);
        var stored = new AtomicBoolean();
        try (var cold = mockStatic(FoliaStorageRecovery.class)) {
            cold.when(() -> FoliaStorageRecovery.probe(root)).thenAnswer(call ->
                    new FoliaStorageRecovery.Probe(stored.get() ? archive : null, false, "a".repeat(64)));
            cold.when(() -> FoliaStorageRecovery.publishOnce(any(), any())).thenAnswer(WorkshopArchiveFixture::publish);
            cold.when(() -> FoliaStorageRecovery.initialize(root)).thenAnswer(call -> {
                stored.set(true);
                return archive;
            });
            cold.when(() -> FoliaStorageRecovery.open(root, false)).thenReturn(storage);
            var report = command("inspect", null);
            assertTrue(report.path("legacy").asBoolean());
            assertFalse(report.path("clean").asBoolean());
            var upgraded = command("migrate", report.path("input").asString());
            assertTrue(upgraded.path("clean").asBoolean());
            var repeated = command("migrate", upgraded.path("output").asString());
            assertEquals(upgraded.path("output"), repeated.path("output"));
            assertEquals(old.get(key), journal.snapshot().get(key));
            var id = UUID.fromString(key.substring("operation/".length()));
            var identity = new WorkshopJournal.Identity(owner, null, instance, false, WorkshopRequest.of(id, "query"));
            assertEquals(Transfer.Status.COMMITTED, journal.previous(identity, archive).status());
            var noReceipt = new HashMap<>(journal.snapshot());
            noReceipt.remove(key);
            assertThrows(IllegalStateException.class, () -> WorkshopInspection.check(noReceipt, storage, codec));
        }
    }

    private JsonNode command(String mode, @Nullable String digest) throws IOException {
        Path file = root.resolve(UUID.randomUUID() + ".json");
        var args = new ArrayList<>(List.of(mode, root.toString(), file.toString()));
        if (digest != null) {
            args.add(digest);
        }
        try {
            WorkshopRecovery.main(args.toArray(String[]::new));
        } catch (IllegalStateException failure) {
            throw new IllegalStateException(Files.readString(file), failure);
        }
        return JSON.readTree(Files.readString(file));
    }

    private static <T> T await(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(12, TimeUnit.SECONDS);
    }
}
