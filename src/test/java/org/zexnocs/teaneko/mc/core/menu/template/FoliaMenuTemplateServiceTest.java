package org.zexnocs.teaneko.mc.core.menu.template;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Server;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.actuator.task.KeyedStageQueue;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 通过模板服务入口验证文件保存、编辑冲突、完整快照重载与资源关闭。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class FoliaMenuTemplateServiceTest {
    @TempDir
    Path directory;
    private ExecutorService worker;
    private AsyncScheduler async;
    private FoliaExecutionService execution;
    private FoliaMenuTemplateService templates;
    private JavaPlugin plugin;

    @BeforeEach
    void setUp() {
        worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
        plugin = mock(JavaPlugin.class);
        Server server = mock();
        async = mock(AsyncScheduler.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getGlobalRegionScheduler()).thenReturn(mock(GlobalRegionScheduler.class));
        when(server.getAsyncScheduler()).thenReturn(async);
        doAnswer(call -> {
            ScheduledTask task = mock();
            Consumer<ScheduledTask> callback = call.getArgument(1);
            worker.execute(() -> callback.accept(task));
            return task;
        }).when(async).runNow(eq(plugin), any());
        execution = new FoliaExecutionService(mock(FoliaPlayerDirectory.class));
        execution.initialize(plugin);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        Logger logger = Logger.getLogger("菜单模板文件测试");
        logger.setLevel(Level.OFF);
        when(plugin.getLogger()).thenReturn(logger);
        templates = new FoliaMenuTemplateService(execution);
    }

    @AfterEach
    void tearDown() {
        templates.close();
        execution.close();
        worker.close();
    }

    @Test
    void roundTripPreservesItemDataAndReadableTextOverrides() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var item = new FoliaMenuTemplateItem(Base64.getEncoder().encodeToString(new byte[]{1, 2, 3}),
                "<gold>确认", List.of("<gray>第一行", "第二行"));
        var template = new FoliaMenuTemplate("workbench", "<green>操作菜单", 3, Map.of(12, item));
        templates.save(template, null).toCompletableFuture().get(3, TimeUnit.SECONDS);
        assertTrue(Files.isRegularFile(directory.resolve("menus/workbench.json")));
        String json = Files.readString(directory.resolve("menus/workbench.json"));
        assertTrue(json.contains("第一行"));
        assertTrue(json.contains("AQID"));
        templates.reload().toCompletableFuture().get(3, TimeUnit.SECONDS);
        assertEquals(template, templates.find("workbench").orElseThrow());
        assertEquals(List.of("workbench"), templates.ids());
        assertThrows(UnsupportedOperationException.class, () -> templates.ids().add("other"));
        assertThrows(UnsupportedOperationException.class,
                () -> templates.find("workbench").orElseThrow().slots().clear());
    }

    @Test
    void sortedIdsFollowPublicationWithoutChangingEarlierResults() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        for (String id : List.of("zoo", "alpha", "beta")) {
            templates.save(new FoliaMenuTemplate(id, id, Map.of()), null)
                    .toCompletableFuture().get(3, TimeUnit.SECONDS);
        }
        var previous = templates.ids();
        assertEquals(List.of("alpha", "beta", "zoo"), previous);
        Files.delete(directory.resolve("menus/beta.json"));
        templates.reload().toCompletableFuture().get(3, TimeUnit.SECONDS);
        assertEquals(List.of("alpha", "zoo"), templates.ids());
        assertTrue(templates.find("beta").isEmpty());
        assertEquals(List.of("alpha", "beta", "zoo"), previous);
    }

    @Test
    void omittedRowsDefaultsToSixAndInvalidSlotRejectsTheWholeReload() throws Exception {
        Files.createDirectories(directory.resolve("menus"));
        Files.writeString(directory.resolve("menus/default.json"),
                "{\"version\":1,\"id\":\"default\",\"title\":\"默认\",\"slots\":{}}");
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        assertEquals(6, templates.find("default").orElseThrow().rows());
        Files.writeString(directory.resolve("menus/default.json"), """
                {"version":1,"id":"default","title":"错误","rows":1,
                 "slots":{"9":{"data":"AQID","name":null,"lore":null}}}
                """);
        assertThrows(ExecutionException.class,
                () -> templates.reload().toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertEquals("默认", templates.find("default").orElseThrow().title());
    }

    @Test
    void newFileAndConcurrentEditorCannotOverwriteExistingTemplate() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var original = new FoliaMenuTemplate("shared", "原始", Map.of());
        templates.save(original, null).toCompletableFuture().get(3, TimeUnit.SECONDS);
        var winner = new FoliaMenuTemplate("shared", "第一位编辑者", Map.of());
        templates.save(winner, original).toCompletableFuture().get(3, TimeUnit.SECONDS);
        var loser = new FoliaMenuTemplate("shared", "第二位编辑者", Map.of());
        var failure = assertThrows(ExecutionException.class,
                () -> templates.save(loser, original).toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertEquals("shared", assertInstanceOf(FoliaMenuTemplateConflictException.class, failure.getCause()).id());
        assertThrows(ExecutionException.class,
                () -> templates.save(loser, null).toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertEquals(winner, templates.find("shared").orElseThrow());
        assertTrue(Files.readString(directory.resolve("menus/shared.json")).contains("第一位编辑者"));
    }

    @Test
    void diskChangesAreComparedEvenBeforeWatcherPublication() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var original = new FoliaMenuTemplate("external", "旧内容", Map.of());
        templates.save(original, null).toCompletableFuture().get(3, TimeUnit.SECONDS);
        var external = new FoliaMenuTemplate("external", "外部新内容", Map.of());
        Files.writeString(directory.resolve("menus/external.json"), JsonMapper.builder().build()
                .writeValueAsString(external));
        assertThrows(ExecutionException.class, () -> templates.save(
                new FoliaMenuTemplate("external", "过期草稿", Map.of()), original)
                .toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertTrue(Files.readString(directory.resolve("menus/external.json")).contains("外部新内容"));
    }

    @Test
    void malformedFileKeepsThePreviouslyPublishedCompleteCatalog() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var original = new FoliaMenuTemplate("stable", "保留", Map.of());
        templates.save(original, null).toCompletableFuture().get(3, TimeUnit.SECONDS);
        Files.writeString(directory.resolve("menus/broken.json"), "{");
        Files.writeString(directory.resolve("menus/new_template.json"), JsonMapper.builder().build()
                .writeValueAsString(new FoliaMenuTemplate("new_template", "新模板", Map.of())));
        assertThrows(ExecutionException.class,
                () -> templates.reload().toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertEquals(List.of("stable"), templates.ids());
        assertEquals(original, templates.find("stable").orElseThrow());
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
    }

    @Test
    void unsupportedVersionFailsReadinessAndExplicitReloadRecovers() throws Exception {
        Files.createDirectories(directory.resolve("menus"));
        Path file = directory.resolve("menus/future.json");
        Files.writeString(file, "{\"version\":2,\"id\":\"future\",\"title\":\"未来\",\"slots\":{}}");
        templates.initialize(plugin);
        assertThrows(ExecutionException.class,
                () -> templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertThrows(IllegalStateException.class, templates::ids);
        Files.writeString(file, "{\"version\":1,\"id\":\"future\",\"title\":\"已修复\",\"slots\":{}}");
        templates.reload().toCompletableFuture().get(3, TimeUnit.SECONDS);
        assertEquals("已修复", templates.find("future").orElseThrow().title());
    }

    @Test
    void directoryWatchPublishesExternalEditsWithoutPolling() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var changed = new CompletableFuture<Void>();
        try (var subscription = templates.onReload(ids -> {
            if (ids.contains("watched")) {
                changed.complete(null);
            }
        })) {
            Files.writeString(directory.resolve("menus/watched.json"), JsonMapper.builder().build()
                    .writeValueAsString(new FoliaMenuTemplate("watched", "热更新", Map.of())));
            changed.get(3, TimeUnit.SECONDS);
            assertEquals("热更新", templates.find("watched").orElseThrow().title());
        }
    }

    @Test
    void closingEndsQueuedReadinessWithoutWaitingForAsyncTask() throws Exception {
        var scheduled = new CompletableFuture<Runnable>();
        ScheduledTask task = mock();
        doAnswer(call -> {
            Consumer<ScheduledTask> callback = call.getArgument(1);
            scheduled.complete(() -> callback.accept(task));
            return task;
        }).when(async).runNow(eq(plugin), any());
        templates.initialize(plugin);
        var ready = templates.ready().toCompletableFuture();
        var late = scheduled.get(3, TimeUnit.SECONDS);
        assertFalse(ready.isDone());
        templates.close();
        assertTrue(ready.isCompletedExceptionally());
        verify(task).cancel();
        assertThrows(IllegalStateException.class, templates::ids);
        late.run();
        assertFalse(Files.exists(directory.resolve("menus")));
    }

    @Test
    void delayedFileReadCannotWaitForAQueuedSuccessorOfItsCaller() throws Exception {
        var scheduled = new CompletableFuture<Runnable>();
        doAnswer(call -> {
            ScheduledTask task = mock();
            Consumer<ScheduledTask> callback = call.getArgument(1);
            scheduled.complete(() -> callback.accept(task));
            return task;
        }).when(async).runNow(eq(plugin), any());
        try (var players = new KeyedStageQueue<String>()) {
            var blocked = players.submit("玩家", () -> {
                templates.initialize(plugin);
                return templates.ready().thenCompose(ignored -> players.submit("玩家",
                        () -> CompletableFuture.completedStage(1)));
            });
            scheduled.get(2, TimeUnit.SECONDS).run();
            var failure = assertThrows(ExecutionException.class,
                    () -> blocked.toCompletableFuture().get(2, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(List.of(), templates.ids());
        }
    }

    @Test
    void directoryCreationFailureCanBeExplicitlyRecovered() throws Exception {
        Path conflictingFile = directory.resolve("menus");
        Files.writeString(conflictingFile, "占用目录位置的文件");
        templates.initialize(plugin);
        assertThrows(ExecutionException.class,
                () -> templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS));
        assertThrows(IllegalStateException.class, templates::ids);
        Files.delete(conflictingFile);
        templates.reload().toCompletableFuture().get(3, TimeUnit.SECONDS);
        assertTrue(Files.isDirectory(conflictingFile));
        assertEquals(List.of(), templates.ids());
        templates.close();
        templates.close();
    }

    @Test
    void identifiersCannotEscapeTheTemplateDirectory() {
        for (String id : List.of("../outside", "a/b", "a\\b", "UPPER", "con", "nul", "com1", "")) {
            assertThrows(IllegalArgumentException.class, () -> new FoliaMenuTemplate(id, "无效", Map.of()));
        }
        assertThrows(IllegalArgumentException.class,
                () -> new FoliaMenuTemplate(2, "future", "无效版本", 6, Map.of()));
    }

    @Test
    void closingAnOldSubscriptionCannotRemoveTheNextRegistration() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var notifications = new AtomicInteger();
        Consumer<Set<String>> listener = changed -> notifications.incrementAndGet();
        var previous = templates.onReload(listener);
        previous.close();
        try (var current = templates.onReload(listener)) {
            previous.close();
            templates.save(new FoliaMenuTemplate("new", "新模板", Map.of()), null)
                    .toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(1, notifications.get());
            assertThrows(IllegalStateException.class, () -> templates.onReload(listener));
        }
    }

    @Test
    void removingAnotherListenerDuringPublicationSkipsTheRetiredCallback() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var retired = new AtomicReference<AutoCloseable>();
        var calls = new AtomicInteger();
        try (var first = templates.onReload(changed -> {
            try {
                retired.get().close();
            } catch (Exception failure) {
                throw new AssertionError(failure);
            }
        }); var second = templates.onReload(changed -> calls.incrementAndGet())) {
            retired.set(second);
            templates.save(new FoliaMenuTemplate("close", "注销", Map.of()), null)
                    .toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(0, calls.get());
        }
    }

    @Test
    void rejectsFeedbackAcrossTwoTemplatesAndAllowsLaterIndependentEdits() throws Exception {
        templates.initialize(plugin);
        templates.ready().toCompletableFuture().get(3, TimeUnit.SECONDS);
        var first = new FoliaMenuTemplate("first", "初版", Map.of());
        var next = new FoliaMenuTemplate("first", "独立修改", Map.of());
        var second = new FoliaMenuTemplate("second", "关联模板", Map.of());
        var feedback = new CompletableFuture<Void>();
        var calls = new AtomicInteger();
        try (var subscription = templates.onReload(changed -> {
            if (calls.incrementAndGet() == 1) {
                templates.save(second, null).exceptionally(failure -> {
                    feedback.completeExceptionally(failure);
                    return null;
                });
            } else if (changed.contains(second.id())) {
                templates.save(next, first).whenComplete((ignored, failure) -> {
                    if (failure != null) {
                        feedback.completeExceptionally(failure);
                    } else {
                        feedback.complete(null);
                    }
                });
            }
        })) {
            templates.save(first, null).toCompletableFuture().get(3, TimeUnit.SECONDS);
            var failure = assertThrows(ExecutionException.class, () -> feedback.get(3, TimeUnit.SECONDS));
            assertInstanceOf(IllegalStateException.class, failure.getCause());
            assertEquals(2, calls.get());
            assertEquals(first, templates.find(first.id()).orElseThrow());
        }
        templates.save(next, first).toCompletableFuture().get(3, TimeUnit.SECONDS);
        assertEquals(next, templates.find(first.id()).orElseThrow());
    }
}
