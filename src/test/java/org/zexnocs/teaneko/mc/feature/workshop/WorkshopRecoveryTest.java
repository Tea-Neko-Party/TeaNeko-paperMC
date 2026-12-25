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
import org.zexnocs.teaneko.mc.core.handler.FoliaSpringSettings;
import org.zexnocs.teaneko.mc.core.storage.FoliaStorageRecovery;
import org.zexnocs.teaneko.mc.core.storage.bridge.FoliaStorageFact;
import org.zexnocs.teaneko.mc.core.world.FoliaBlockPosition;
import org.zexnocs.teaneko.mc.feature.workshop.api.Delivery;
import org.zexnocs.teaneko.mc.feature.workshop.api.IWorkshopRecords;
import org.zexnocs.teaneko.mc.feature.workshop.api.MachineRef;
import org.zexnocs.teaneko.mc.feature.workshop.api.StackSample;
import org.zexnocs.teaneko.mc.feature.workshop.api.Transfer;
import org.zexnocs.teaneko.mc.feature.workshop.api.WorkshopRequest;
import tools.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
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

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.zexnocs.teaneko.mc.feature.workshop.WorkshopEncoding.JSON;

/**
 * 真实 H2、正式单品仓格式与停写命令组合验证。原生层只提供可控事实，不能代替游戏存档或物理断电验收。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@Timeout(90)
class WorkshopRecoveryTest {
    private static final StackSample ITEM = new StackSample(1, "c3RvbmU=", 64);
    private static final String STOCK = "silo_stock";
    private final UUID archive = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();
    private final UUID instance = UUID.randomUUID();
    private final String unit = "player/" + owner;
    private final MachineRef silo = new MachineRef(new FoliaBlockPosition(UUID.randomUUID(), 48, 64, 8),
            new NamespacedKey("teaneko", "silo"), instance, owner);
    private ConfigurableApplicationContext context;
    private WorkshopCodec codec;
    private WorkshopJournal journal;
    private JdbcTemplate jdbc;
    private Class<?> stock;
    private FoliaStorageRecovery storage;
    private Path root;
    private final String url = "jdbc:h2:mem:recovery-" + UUID.randomUUID();

    /** 外部 prod 配置只指向本用例新建的内存库，命令自行装配全新的数据库上下文。 */
    @BeforeAll
    void start() {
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
                context.getBean("virtualExecutor", Executor.class));
    }

    @AfterAll
    void close() {
        if (context != null) {
            context.close();
        }
    }

    /** 每笔重建 215 件实存，另有一件在背包。所有清理仅针对随机 H2 内存库。 */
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
        Files.writeString(location, Files.readString(location).replace(url, url + "-different"));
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
