package org.zexnocs.teaneko.mc.core.menu.template;

import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 通过模板服务入口验证文件保存、编辑冲突、完整快照重载与资源关闭。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaMenuTemplateServiceTest {
    @TempDir
    Path directory;
    private ExecutorService worker;
    private FoliaExecutionService execution;
    private FoliaMenuTemplateService templates;
    private JavaPlugin plugin;

    @BeforeEach
    void setUp() {
        worker = Executors.newSingleThreadExecutor(Thread.ofVirtual().factory());
        execution = mock(FoliaExecutionService.class);
        doAnswer(call -> CompletableFuture.runAsync(call.getArgument(0), worker))
                .when(execution).runAsync(any());
        plugin = mock(JavaPlugin.class);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        Logger logger = Logger.getLogger("菜单模板文件测试");
        logger.setLevel(Level.OFF);
        when(plugin.getLogger()).thenReturn(logger);
        templates = new FoliaMenuTemplateService(execution);
    }

    @AfterEach
    void tearDown() {
        templates.close();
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
        assertThrows(ExecutionException.class,
                () -> templates.save(loser, original).toCompletableFuture().get(3, TimeUnit.SECONDS));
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
        doAnswer(call -> {
            scheduled.complete(call.getArgument(0));
            return new CompletableFuture<Void>();
        }).when(execution).runAsync(any());
        templates.initialize(plugin);
        var ready = templates.ready().toCompletableFuture();
        assertNotNull(scheduled.get(3, TimeUnit.SECONDS));
        assertFalse(ready.isDone());
        templates.close();
        assertTrue(ready.isCompletedExceptionally());
        assertThrows(IllegalStateException.class, templates::ids);
        assertFalse(Files.exists(directory.resolve("menus")));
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
}
