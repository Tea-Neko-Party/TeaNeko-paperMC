package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.Registry;
import org.bukkit.inventory.ItemType;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuTypeFixture;
import org.zexnocs.teaneko.mc.feature.breeding.command.HybridCommand;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridConfig;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridFile;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridReader;
import org.zexnocs.teaneko.mc.feature.breeding.config.HybridValidationException;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.CropBreeding;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.HybridSnapshot;
import org.zexnocs.teaneko.mc.feature.breeding.genetics.LegacyBreeding;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 分开推进异步读盘、全局发布与发送者回复，核对规则和指令的生命周期。
 *
 * @author zExNocs
 * @date 2026/12/29
 * @since MC-1.8.0
 * @version MC-1.13.0
 */
class HybridReloadServiceTest {
    private final ArrayDeque<Pending<HybridSnapshot>> async = new ArrayDeque<>();
    private final ArrayDeque<Pending<String>> global = new ArrayDeque<>();
    private final List<String> messages = new ArrayList<>();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private CompletableFuture<Void> delivery = CompletableFuture.completedFuture(null);
    private CropBreeding breeding;
    private HybridReloadService service;
    private HybridCommand command;
    private CommandData<FoliaCommandContext> sender;
    private Path file;
    private ObjectNode candidate;

    @BeforeAll
    static void registries() {
        FoliaMenuTypeFixture.initialize();
        var item = mock(ItemType.class);
        for (var row : HybridFile.bundled().species().values()) {
            var binding = row.binding();
            if (binding.starter() != null) {
                doReturn(item).when(Registry.ITEM).get(binding.starter());
            }
            if (binding.product() != null && binding.product().kind().equals("vanilla")) {
                doReturn(item).when(Registry.ITEM).get(binding.product().id());
            }
        }
    }

    @BeforeEach
    void initialize(@TempDir Path directory) throws IOException {
        file = directory.resolve(HybridConfig.RESOURCE);
        HybridFile.install(file);
        candidate = (ObjectNode) mapper.readTree(Files.readAllBytes(file));
        candidate.put("release", HybridFile.bundled().release() + "-test");
        ((ObjectNode) candidate.at("/rules/formula")).put("r0", 0.25);
        var crops = new NekoCrops(new CropLabels(directory.toString()));
        breeding = new CropBreeding(List.of(crops));
        var execution = mock(FoliaExecutionService.class);
        when(execution.<HybridSnapshot>supplyAsync(any())).thenAnswer(call -> {
            var pending = new Pending<HybridSnapshot>(call.getArgument(0), new CompletableFuture<>());
            async.add(pending);
            return pending.result();
        });
        when(execution.<String>supplyGlobal(any())).thenAnswer(call -> {
            var pending = new Pending<String>(call.getArgument(0), new CompletableFuture<>());
            global.add(pending);
            return pending.result();
        });
        service = new HybridReloadService(breeding, crops, mock(IFoliaItemRegistry.class), execution,
                directory.toString());
        service.initialize(mock(JavaPlugin.class));
        command = new HybridCommand(service);
        var context = mock(FoliaCommandContext.class);
        when(context.actor()).thenReturn(new FoliaCommandActor(null, "测试", FoliaCommandActor.ActorType.CONSOLE,
                null, message -> {
                    messages.add(message);
                    return delivery;
                }));
        sender = CommandData.<FoliaCommandContext>builder().rawData(context).build();
    }

    @AfterEach
    void close() {
        if (service != null) {
            service.close();
        }
    }

    @Test
    void checkReadsOnceOffThreadAndReloadPublishesOnlyOnGlobalBeforeReply() throws Exception {
        var before = breeding.snapshot();
        var changes = new ArrayList<HybridSnapshot>();
        var bytes = mapper.writeValueAsBytes(candidate);
        var next = HybridReader.parse(bytes);
        try (var subscription = breeding.watchRules(() -> changes.add(breeding.snapshot()))) {
            var check = command.check(sender, List.of()).toCompletableFuture();
            assertTrue(global.isEmpty());
            Files.write(file, bytes);
            async.remove().run();
            assertFalse(check.isDone());
            assertTrue(messages.isEmpty());
            global.remove().run();
            check.get(1, TimeUnit.SECONDS);
            assertSame(before, breeding.snapshot());
            assertTrue(changes.isEmpty());
            assertTrue(messages.getLast().contains(next.rulesSha256()));
            assertTrue(messages.getLast().contains("尚未应用"));

            delivery = new CompletableFuture<>();
            var reload = command.reload(sender, List.of()).toCompletableFuture();
            async.remove().run();
            assertSame(before, breeding.snapshot());
            assertTrue(changes.isEmpty());
            Files.writeString(file, "{");
            global.remove().run();
            var published = breeding.snapshot();
            assertEquals(before.generation() + 1, published.generation());
            assertEquals(next.rulesSha256(), published.config().rulesSha256());
            assertEquals(List.of(published), changes);
            assertTrue(messages.getLast().contains("已应用新规则"));
            assertFalse(reload.isDone());
            delivery.complete(null);
            reload.get(1, TimeUnit.SECONDS);

            Files.write(file, bytes);
            var repeated = service.inspect(true);
            async.remove().run();
            global.remove().run();
            assertTrue(repeated.toCompletableFuture().get(1, TimeUnit.SECONDS).contains("未切换"));
            assertSame(published, breeding.snapshot());
            assertEquals(List.of(published), changes);
        }
        Files.write(file, mapper.writeValueAsBytes(candidate.put("release", "next")));
        var last = service.inspect(true);
        async.remove().run();
        global.remove().run();
        last.toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(before.generation() + 2, breeding.snapshot().generation());
        assertEquals(1, changes.size());
    }

    /** 旧外置仍按原代解释。固定参考损坏时连同图鉴保旧，换入完整文件后只发布一次。 */
    @Test
    void existingDiversityFileSwitchesOnlyAfterCompleteExtensionValidation() throws Exception {
        byte[] upgrade = Files.readAllBytes(file);
        byte[] published = HybridBaseline.diversity35();
        Files.write(file, published);
        var directory = file.getParent().getParent();
        try (var old = LegacyBreeding.openExisting(directory, List.of(new NekoCrops(new CropLabels(directory.toString()))))) {
            assertEquals("teaneko.hybrid.numeric/2", old.snapshot().config().rules().formula().algorithm());
            assertArrayEquals(published, Files.readAllBytes(file));
        }
        var previous = service.inspect(true);
        async.remove().run();
        global.remove().run();
        assertTrue(previous.toCompletableFuture().get(1, TimeUnit.SECONDS).contains("teaneko.hybrid.numeric/2"));
        var active = breeding.snapshot();
        var changes = new ArrayList<HybridSnapshot>();
        try (var subscription = breeding.watchRules(() -> changes.add(breeding.snapshot()))) {
            candidate.withObject("rules").withObject("reference").withArray("1").remove(0);
            Files.write(file, mapper.writeValueAsBytes(candidate));
            var broken = service.inspect(true);
            async.remove().run();
            assertTrue(broken.toCompletableFuture().get(1, TimeUnit.SECONDS).contains("$.rules.reference.1"));
            assertTrue(global.isEmpty());
            assertSame(active, breeding.snapshot());
            Files.write(file, upgrade);
            var check = service.inspect(false);
            async.remove().run();
            global.remove().run();
            assertTrue(check.toCompletableFuture().get(1, TimeUnit.SECONDS).contains(HybridFile.bundled().rulesSha256()));
            assertSame(active, breeding.snapshot());
            var reload = service.inspect(true);
            async.remove().run();
            assertSame(active, breeding.snapshot());
            global.remove().run();
            assertTrue(reload.toCompletableFuture().get(1, TimeUnit.SECONDS).contains("teaneko.hybrid.numeric/3"));
            assertEquals(List.of(breeding.snapshot()), changes);
            assertEquals(active.generation() + 1, breeding.snapshot().generation());
            assertEquals(HybridFile.bundled().rulesSha256(), breeding.snapshot().config().rulesSha256());
        }
    }

    @Test
    void concurrentCommandsShareOneSlotUntilGlobalFinishes() throws Exception {
        Files.write(file, mapper.writeValueAsBytes(candidate));
        var pending = command.reload(sender, List.of());
        command.check(sender, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(messages.getLast().contains("正在进行"));
        assertEquals(1, async.size());
        async.remove().run();
        command.reload(sender, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(messages.getLast().contains("正在进行"));
        assertTrue(async.isEmpty());
        assertEquals(1, global.size());
        global.remove().run();
        pending.toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(messages.getLast().contains("已应用新规则"));
    }

    /** 从两种旧算法升级都要先配套更换实物登记，不能偷偷把磁盘留在旧版。 */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void incompatibleOldRosterNeverOverwritesTheFileOrChangesTheActiveRules(boolean legacy) throws Exception {
        var before = breeding.snapshot();
        byte[] expected = Files.readAllBytes(file);
        var old = legacy ? HybridBaseline.legacy29() : HybridBaseline.diversity29();
        byte[] prior = mapper.writeValueAsBytes(old);
        Files.write(file, prior);
        var directory = file.getParent().getParent();
        var crops = new NekoCrops(new CropLabels(directory.toString()));
        var parsed = HybridFile.install(file);
        assertEquals(29, parsed.species().size());
        assertEquals(!legacy, parsed.rules().diversity());
        var mismatch = assertThrows(HybridValidationException.class, () -> {
            try (var unexpected = LegacyBreeding.openExisting(directory, List.of(crops))) {
                fail("旧文件不应启动新物种登记");
            }
        });
        assertTrue(mismatch.getMessage().contains("备份外置规则"), mismatch::getMessage);
        assertTrue(mismatch.getMessage().contains("teaneko:wood_grass"), mismatch::getMessage);
        assertArrayEquals(prior, Files.readAllBytes(file));

        var changes = new ArrayList<HybridSnapshot>();
        try (var subscription = breeding.watchRules(() -> changes.add(breeding.snapshot()))) {
            for (boolean apply : List.of(false, true)) {
                var job = service.inspect(apply);
                async.remove().run();
                var reason = job.toCompletableFuture().get(1, TimeUnit.SECONDS);
                assertNotNull(mismatch.changedId());
                assertTrue(reason.contains(mismatch.changedId()), reason);
                assertTrue(reason.contains(before.config().rulesSha256()), reason);
                assertSame(before, breeding.snapshot());
                assertTrue(global.isEmpty());
                assertTrue(changes.isEmpty());
                assertArrayEquals(prior, Files.readAllBytes(file));
            }
        }
        Files.write(file, expected);
        try (var upgraded = LegacyBreeding.openExisting(directory, List.of(crops))) {
            assertEquals(35, upgraded.seedKeys().size());
            assertTrue(upgraded.seedKeys().containsAll(parsed.species().keySet()));
            assertEquals(before.config().rulesSha256(), upgraded.snapshot().config().rulesSha256());
            parsed.species().forEach((id, type) -> {
                var current = upgraded.snapshot().config().species().get(id);
                assertEquals(type.tier(), current.tier());
                assertEquals(type.model(), current.model());
                assertEquals(type.binding(), current.binding());
            });
        }
        assertArrayEquals(expected, Files.readAllBytes(file));
    }

    @Test
    void unreadableTruncatedAndMixedBindingChangesLeaveTheWholeSnapshotIntact() throws Exception {
        var before = breeding.snapshot();
        var changes = new ArrayList<HybridSnapshot>();
        try (var subscription = breeding.watchRules(() -> changes.add(breeding.snapshot()))) {
            Files.delete(file);
            var missing = service.inspect(true);
            async.remove().run();
            var message = missing.toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertTrue(message.contains("无法读取"));
            assertFalse(message.contains(file.toString()));
            Files.writeString(file, "{\"schema\":");
            var partial = service.inspect(true);
            async.remove().run();
            var syntax = partial.toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertTrue(syntax.contains("校验失败") && syntax.contains("第 1 行") && syntax.contains("列"), syntax);
            var row = (ObjectNode) candidate.at("/species/0");
            row.put("model", "teaneko:crops/changed");
            Files.write(file, mapper.writeValueAsBytes(candidate));
            var mixed = service.inspect(true);
            async.remove().run();
            var reason = mixed.toCompletableFuture().get(1, TimeUnit.SECONDS);
            assertTrue(reason.contains(row.get("id").asString()), reason);
            assertTrue(reason.contains("重新构建并重启"), reason);
            assertTrue(reason.contains(before.config().rulesSha256()));
            assertEquals(reason, service.status());
            assertSame(before, breeding.snapshot());
            assertTrue(global.isEmpty());
            assertTrue(changes.isEmpty());
        }
    }

    @Test
    void invalidFormulaIdentifiesTheFieldWithoutEchoingTheExpression() throws Exception {
        ((ObjectNode) candidate.at("/rules/formula")).put("q", "internal_variable");
        Files.write(file, mapper.writeValueAsBytes(candidate));
        var check = service.inspect(false);
        async.remove().run();
        var reply = check.toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(reply.contains("$.rules.formula.q"), reply);
        assertFalse(reply.contains("internal_variable"), reply);
        assertEquals(reply, service.status());

        candidate.put("private/path", "unknown");
        Files.write(file, mapper.writeValueAsBytes(candidate));
        var unknown = service.inspect(false);
        async.remove().run();
        var rejected = unknown.toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertFalse(rejected.contains("private/path"), rejected);
        assertEquals(rejected, service.status());
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shutdownEndsCommandAndRejectsLateCallbacksAndSubscriptions(boolean prepared) throws Exception {
        Files.write(file, mapper.writeValueAsBytes(candidate));
        var before = breeding.snapshot();
        var changes = new ArrayList<HybridSnapshot>();
        try (var subscription = breeding.watchRules(() -> changes.add(breeding.snapshot()))) {
            var reload = command.reload(sender, List.of()).toCompletableFuture();
            if (prepared) {
                async.remove().run();
            }
            assertFalse(reload.isDone());
            assertTimeoutPreemptively(Duration.ofSeconds(2), service::close);
            assertTrue(reload.isCompletedExceptionally());
            if (prepared) {
                var late = global.remove();
                assertTrue(late.result().isCancelled());
                assertThrows(CancellationException.class, late.action()::get);
            } else {
                var late = async.remove();
                assertTrue(late.result().isCancelled());
                late.run();
            }
            assertTrue(global.isEmpty());
            assertTrue(messages.isEmpty());
            assertSame(before, breeding.snapshot());
            assertTrue(service.inspect(true).toCompletableFuture().get(1, TimeUnit.SECONDS).contains("停用"));
            assertTrue(async.isEmpty());
            assertThrows(CancellationException.class, () -> breeding.watchRules(() -> fail("停用后不接收订阅")));
            var preparedRules = before.prepare(Files.readAllBytes(file));
            assertThrows(IllegalStateException.class, () -> breeding.publish(before, preparedRules));
            assertSame(before, breeding.snapshot());
            assertTrue(changes.isEmpty());
        }
    }

    @Test
    void rejectNonfiniteAndUnderflowedProbabilitiesBeforeTheyCanRefreshMenus() throws Exception {
        var active = breeding.snapshot();
        var changes = new ArrayList<HybridSnapshot>();
        try (var subscription = breeding.watchRules(() -> changes.add(breeding.snapshot()))) {
            for (var value : List.of("[\"pow\",2,1024]", "[\"pow\",2,-1075]", "[\"*\",1e-250,1e-260]")) {
                var changed = candidate.deepCopy();
                ((ObjectNode) changed.at("/rules/formula")).set("q", mapper.readTree(value));
                Files.write(file, mapper.writeValueAsBytes(changed));
                var pending = service.inspect(true);
                async.remove().run();
                var reply = pending.toCompletableFuture().get(1, TimeUnit.SECONDS);
                assertTrue(reply.contains("$.rules.formula.q"), reply);
                assertTrue(reply.contains(active.config().rulesSha256()), reply);
                assertSame(active, breeding.snapshot());
                assertTrue(global.isEmpty());
                assertTrue(changes.isEmpty());
            }
        }
    }

    @Test
    void statusAndSurplusArgumentsNeverStartWorkOrAcceptAnotherPath() throws Exception {
        Files.delete(file);
        var before = breeding.snapshot();
        command.status(sender, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        var status = messages.getFirst();
        assertTrue(status.contains(before.config().rulesSha256()));
        assertTrue(status.contains(before.config().release()));
        assertTrue(status.contains(before.config().channel()));
        assertTrue(status.contains("teaneko.hybrid.numeric/3"));
        assertTrue(status.contains("第 " + before.generation() + " 代"));
        var extra = List.of("other.json");
        command.status(sender, extra).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.check(sender, extra).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.reload(sender, extra).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(List.of(status, service.usage(), service.usage(), service.usage()), messages);
        assertTrue(async.isEmpty());
        assertTrue(global.isEmpty());
    }

    /**
     * 保留调度时交出的任务，模拟停用时已有回调进入执行域、无法从队列中移除的情形。
     *
     * @param <T> 执行域任务产生的结果
     * @author zExNocs
     * @date 2026/12/26
     * @since MC-1.8.0
     * @version MC-1.8.0
     */
    private record Pending<T>(Supplier<T> action, CompletableFuture<T> result) {
        void run() {
            try {
                result.complete(action.get());
            } catch (RuntimeException failure) {
                result.completeExceptionally(failure);
            }
        }
    }
}
