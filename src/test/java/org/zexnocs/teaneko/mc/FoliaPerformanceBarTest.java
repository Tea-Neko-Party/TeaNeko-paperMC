package org.zexnocs.teaneko.mc;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.IllegalPluginAccessException;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandConverter;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.performance.FoliaPerformanceService;
import org.zexnocs.teaneko.mc.feature.performance.FoliaPerformanceBar;
import org.zexnocs.teaneko.mc.feature.performance.command.FoliaTpsBarCommand;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 分别推进全局、异步和实体调度器，验证从全局性能采样到各连接状态条的完整路径。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.6.0
 * @version MC-1.9.0
 */
class FoliaPerformanceBarTest {
    private final JavaPlugin plugin = mock();
    private final Server server = mock();
    private final GlobalRegionScheduler global = mock();
    private final ScheduledTask timer = mock();
    private final ScheduledTask languageTask = mock();
    private final ILogger logger = mock();
    private final FoliaPlayerDirectory players = new FoliaPlayerDirectory();
    private final FoliaExecutionService execution = new FoliaExecutionService(players);
    private final FoliaPerformanceService performance = new FoliaPerformanceService(execution, logger);
    private final FoliaPerformanceBar display = new FoliaPerformanceBar(performance, execution, players, logger);
    private final FoliaTpsBarCommand command = new FoliaTpsBarCommand(display);
    private final Map<UUID, Map<NamespacedKey, Boolean>> saves = new HashMap<>();
    private final List<String> messages = new ArrayList<>();
    private final Queue<Runnable> loads = new ArrayDeque<>();
    private final Queue<Runnable> firstTasks = new ArrayDeque<>();
    private final Queue<Runnable> secondTasks = new ArrayDeque<>();
    private Player first;
    private Player second;
    private Runnable tick;
    @TempDir
    Path directory;

    @BeforeEach
    void start() {
        var async = mock(AsyncScheduler.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(server.getPluginManager()).thenReturn(mock(PluginManager.class));
        when(server.getOfflinePlayers()).thenReturn(new OfflinePlayer[0]);
        when(server.getAsyncScheduler()).thenReturn(async);
        when(server.getGlobalRegionScheduler()).thenReturn(global);
        when(global.runAtFixedRate(eq(plugin), any(), eq(20L), eq(20L))).thenAnswer(invocation -> {
            Consumer<ScheduledTask> callback = invocation.getArgument(1);
            tick = () -> callback.accept(timer);
            return timer;
        });
        when(async.runNow(eq(plugin), any())).thenAnswer(invocation -> {
            Consumer<ScheduledTask> callback = invocation.getArgument(1);
            loads.add(() -> callback.accept(languageTask));
            return languageTask;
        });
        first = player(UUID.randomUUID(), "Neko", firstTasks);
        second = player(UUID.randomUUID(), "Tea", secondTasks);
        doReturn(List.of(first, second)).when(server).getOnlinePlayers();
        when(server.getAverageTickTime()).thenReturn(12.345);
        when(server.getTPS()).thenReturn(new double[]{19.5, 18, 17});
        players.initialize(plugin);
        execution.initialize(plugin);
        performance.initialize(plugin);
    }

    @AfterEach
    void stop() throws Exception {
        try {
            display.close();
            performance.close();
        } finally {
            execution.close();
            players.close();
        }
    }

    @Test
    void oneSampleFeedsAllReadersAndPlayerBarsInTheirOwnDomains() throws Exception {
        assertTrue(performance.latest().isEmpty());
        display.initialize(plugin);
        loads.remove().run();
        var received = new ArrayList<FoliaPerformanceService.Sample>();
        try (var subscription = performance.onSample(received::add)) {
            tick.run();
            assertSame(received.getFirst(), performance.latest().orElseThrow());
            assertEquals(12.345, received.getFirst().mspt());
            assertEquals(19.5, received.getFirst().tps());
            verify(global).runAtFixedRate(eq(plugin), any(), eq(20L), eq(20L));
            verify(server).getAverageTickTime();
            verify(server).getTPS();
            verify(first, never()).showBossBar(any());
            firstTasks.remove().run();
            verify(second, never()).showBossBar(any());
            secondTasks.remove().run();
        }
        var a = shown(first);
        var b = shown(second);
        assertNotSame(a, b);
        assertEquals(Component.text("全局区域  |  MSPT (5秒) 12.35  |  TPS (1分钟) 19.50"), a.name());
        assertEquals(a.name(), b.name());
        assertEquals(BossBar.Color.GREEN, a.color());
        assertEquals(0.975f, a.progress());

        tick.run();
        assertEquals(1, received.size());
        assertTrue(firstTasks.isEmpty());
        assertTrue(secondTasks.isEmpty());
        when(server.getAverageTickTime()).thenReturn(55.0);
        when(server.getTPS()).thenReturn(new double[]{15, 18, 17});
        tick.run();
        firstTasks.remove().run();
        assertEquals(BossBar.Color.RED, a.color());
        assertEquals(0.75f, a.progress());
        assertEquals(BossBar.Color.GREEN, b.color());
        secondTasks.remove().run();
        assertEquals(a.name(), b.name());
        verify(first).showBossBar(any());
        verify(second).showBossBar(any());

        display.close();
        display.close();
        verify(first, never()).hideBossBar(any());
        firstTasks.remove().run();
        secondTasks.remove().run();
        verify(first).hideBossBar(same(a));
        verify(second).hideBossBar(same(b));
        when(server.getAverageTickTime()).thenReturn(10.0);
        tick.run();
        assertEquals(10.0, performance.latest().orElseThrow().mspt());
        assertTrue(firstTasks.isEmpty());
        assertTrue(secondTasks.isEmpty());
        verifyNoInteractions(logger);
    }

    @Test
    void progressUsesTheDisplayedTpsAndKeepsRawSamplesForSubscribers() {
        display.initialize(plugin);
        loads.remove().run();
        when(server.getTPS()).thenReturn(new double[]{19.9998652}, new double[]{19.9997712},
                new double[]{19.994}, new double[]{19.994});
        tick.run();
        firstTasks.remove().run();
        secondTasks.remove().run();
        var bar = shown(first);
        assertEquals(1f, bar.progress());
        tick.run();
        assertEquals(19.9997712, performance.latest().orElseThrow().tps());
        assertTrue(firstTasks.isEmpty());
        assertTrue(secondTasks.isEmpty());
        tick.run();
        firstTasks.remove().run();
        secondTasks.remove().run();
        assertEquals(19.99f / 20, bar.progress(), 0.0000001f);
        assertEquals(Component.text("全局区域  |  MSPT (5秒) 12.35  |  TPS (1分钟) 19.99"), bar.name());
        when(server.getAverageTickTime()).thenReturn(50.001);
        tick.run();
        firstTasks.remove().run();
        assertEquals(BossBar.Color.RED, bar.color());
        verifyNoInteractions(logger);
    }

    @Test
    void slowRegionUsesLatestSampleAndReconnectionCannotInheritPendingWork() throws Exception {
        var language = directory.resolve("i18n/zh_cn/performance.json");
        Files.createDirectories(language.getParent());
        Files.writeString(language, """
                {"performance.global":"{tps} TPS / {mspt} MSPT"}
                """);
        display.initialize(plugin);
        tick.run();
        assertTrue(firstTasks.isEmpty());
        loads.remove().run();
        tick.run();
        when(server.getTPS()).thenReturn(new double[]{20.1, 18, 17});
        tick.run();
        assertEquals(1, firstTasks.size());
        assertEquals(1, secondTasks.size());
        secondTasks.remove().run();
        var bar = shown(second);
        assertEquals(Component.text("20.10 TPS / 12.35 MSPT"), bar.name());
        assertEquals(1f, bar.progress());

        var replacementTasks = new ArrayDeque<Runnable>();
        var replacement = reconnect(first, replacementTasks);
        tick.run();
        firstTasks.remove().run();
        verify(first, never()).showBossBar(any());
        verify(replacement, never()).showBossBar(any());
        replacementTasks.remove().run();
        assertEquals(bar.name(), shown(replacement).name());
        verifyNoInteractions(logger);
    }

    @Test
    void togglePersistsAcrossConnectionsAndDisplayRestartsWithoutAffectingOthers() throws Exception {
        display.initialize(plugin);
        loads.remove().run();
        tick.run();
        firstTasks.remove().run();
        secondTasks.remove().run();
        var original = shown(first);
        var other = shown(second);

        var off = execute(first);
        assertFalse(off.isDone());
        assertTrue(saves.get(first.getUniqueId()).isEmpty());
        firstTasks.remove().run();
        off.get(1, TimeUnit.SECONDS);
        verify(first).hideBossBar(same(original));
        verify(second, never()).hideBossBar(any());
        assertEquals("已关闭 MSPT 和 TPS 显示。", messages.getLast());
        var key = new NamespacedKey("teaneko", "performance/tpsbar_visible");
        assertEquals(false, saves.get(first.getUniqueId()).get(key));
        assertTrue(saves.get(second.getUniqueId()).isEmpty());
        when(server.getTPS()).thenReturn(new double[]{16, 18, 17});
        tick.run();
        assertTrue(firstTasks.isEmpty());
        secondTasks.remove().run();
        assertEquals(0.8f, other.progress());

        display.close();
        secondTasks.remove().run();
        var replacement = reconnect(first, firstTasks);
        display.initialize(plugin);
        loads.remove().run();
        tick.run();
        firstTasks.remove().run();
        verify(replacement, never()).showBossBar(any());
        var on = execute(replacement);
        firstTasks.remove().run();
        on.get(1, TimeUnit.SECONDS);
        assertEquals(true, saves.get(first.getUniqueId()).get(key));
        assertEquals("已开启 MSPT 和 TPS 显示。", messages.getLast());
        assertEquals(0.8f, shown(replacement).progress());
        verifyNoInteractions(logger);
    }

    @Test
    void pendingSampleCannotReshowDisabledBarAndRapidTogglesUseThePreviousChoice() throws Exception {
        display.initialize(plugin);
        loads.remove().run();
        var off = execute(first);
        tick.run();
        firstTasks.remove().run();
        off.get(1, TimeUnit.SECONDS);
        firstTasks.remove().run();
        verify(first, never()).showBossBar(any());
        var enable = execute(first);
        var disable = execute(first);
        firstTasks.remove().run();
        firstTasks.remove().run();
        enable.get(1, TimeUnit.SECONDS);
        disable.get(1, TimeUnit.SECONDS);
        var bar = shown(first);
        verify(first).hideBossBar(same(bar));
        assertEquals(List.of("已关闭 MSPT 和 TPS 显示。", "已开启 MSPT 和 TPS 显示。", "已关闭 MSPT 和 TPS 显示。"), messages);
        tick.run();
        assertTrue(firstTasks.isEmpty());
    }

    @Test
    void invalidInputPermissionLossAndCancellationDoNotChangePlayerData() throws Exception {
        display.initialize(plugin);
        loads.remove().run();
        execute(null).get(1, TimeUnit.SECONDS);
        execute(first, "Neko").get(1, TimeUnit.SECONDS);
        assertTrue(firstTasks.isEmpty());
        var denied = execute(first);
        when(first.hasPermission(FoliaPerformanceBar.PERMISSION)).thenReturn(false);
        firstTasks.remove().run();
        denied.get(1, TimeUnit.SECONDS);
        assertEquals(List.of("只有游戏内的玩家可以切换性能条。", "输入 /tpsbar 切换 MSPT 和 TPS 显示。", "你没有切换性能条的权限。"), messages);
        when(first.hasPermission(FoliaPerformanceBar.PERMISSION)).thenReturn(true);
        var cancelled = execute(first);
        assertTrue(cancelled.cancel(false));
        firstTasks.remove().run();
        assertTrue(saves.get(first.getUniqueId()).isEmpty());
        assertEquals(3, messages.size());
    }

    @Test
    void commandCanWaitForLanguageWithoutOwningTheSharedLoad() throws Exception {
        display.initialize(plugin);
        var cancelled = execute(first);
        var active = execute(second);
        assertTrue(cancelled.cancel(false));
        assertFalse(active.isDone());
        assertTrue(secondTasks.isEmpty());
        loads.remove().run();
        assertTrue(firstTasks.isEmpty());
        secondTasks.remove().run();
        active.get(1, TimeUnit.SECONDS);
        assertEquals(List.of("已关闭 MSPT 和 TPS 显示。"), messages);
        tick.run();
        firstTasks.remove().run();
        secondTasks.remove().run();
        verify(first).showBossBar(any());
        verify(second, never()).showBossBar(any());
    }

    @Test
    void failedSubscriptionReleasesThePendingLanguageLoad() throws Exception {
        performance.close();
        assertThrows(IllegalStateException.class, () -> display.initialize(plugin));
        verify(languageTask).cancel();
        loads.remove().run();
        verifyNoInteractions(logger);
    }

    @Test
    void disabledPluginHandsOffOnlyVisibleBarsBeforeItsOwnSchedulersClose() throws Exception {
        display.initialize(plugin);
        loads.remove().run();
        tick.run();
        firstTasks.remove().run();
        secondTasks.remove().run();
        var bar = shown(first);
        var hidden = execute(second);
        secondTasks.remove().run();
        hidden.get(1, TimeUnit.SECONDS);

        when(plugin.isEnabled()).thenReturn(false);
        display.close();
        display.close();
        performance.close();
        execution.close();
        players.close();
        verify(first, never()).hideBossBar(any());
        assertTrue(secondTasks.isEmpty());
        assertEquals(1, firstTasks.size());
        firstTasks.remove().run();
        verify(first).hideBossBar(same(bar));
        var hiddenBar = shown(second);
        verify(second).hideBossBar(same(hiddenBar));
        verifyNoInteractions(logger);
    }

    @Test
    void retiredOrReplacedConnectionFinishesCleanupWithoutTouchingAnotherPlayer() throws Exception {
        var previous = players.referenceOf(first);
        var replacement = reconnect(first, firstTasks);
        var current = players.referenceOf(replacement);
        when(plugin.isEnabled()).thenReturn(false);
        execution.retireBossBar(previous, () -> fail("不应读取旧连接的状态条。"))
                .toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(firstTasks.isEmpty());

        var pending = execution.retireBossBar(current, () -> fail("退休后不应再访问状态条。"));
        ((TestPlayer) replacement).taskScheduler.retired = true;
        firstTasks.remove().run();
        pending.toCompletableFuture().get(1, TimeUnit.SECONDS);
        execution.retireBossBar(current, () -> fail("已退休的实体不能再排队。"))
                .toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertTrue(firstTasks.isEmpty());
        verify(replacement, never()).hideBossBar(any());
    }

    @Test
    void disabledViewRemovalReportsTheOriginalFailureOnlyOnce() {
        when(plugin.isEnabled()).thenReturn(false);
        var failure = new IllegalStateException("撤回失败");
        var pending = execution.retirePlayerView(players.referenceOf(first), player -> {
            assertSame(first, player);
            throw failure;
        });
        firstTasks.remove().run();
        var result = assertThrows(ExecutionException.class, () -> pending.toCompletableFuture().get(1, TimeUnit.SECONDS));
        assertSame(failure, result.getCause());
        assertTrue(firstTasks.isEmpty());
    }

    @Test
    void serverStopDoesNotSubmitAnyNewEntityTasks() throws Exception {
        display.initialize(plugin);
        loads.remove().run();
        tick.run();
        firstTasks.remove().run();
        secondTasks.remove().run();
        shown(first);
        when(server.isStopping()).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(false);
        display.close();
        performance.close();
        execution.close();
        assertTrue(firstTasks.isEmpty());
        assertTrue(secondTasks.isEmpty());
        verifyNoInteractions(logger);
    }

    @Test
    void shutdownDiscardsPendingUpdatesAndRetiresTheSingleTimer() throws Exception {
        display.initialize(plugin);
        loads.remove().run();
        tick.run();
        display.close();
        performance.close();
        performance.close();
        firstTasks.forEach(Runnable::run);
        secondTasks.forEach(Runnable::run);
        verify(first, never()).showBossBar(any());
        verify(second, never()).showBossBar(any());
        verify(timer).cancel();
        tick.run();
        verify(server).getTPS();
        assertTrue(performance.latest().isEmpty());
        assertThrows(IllegalStateException.class, () -> performance.onSample(sample -> fail()));
    }

    /** 从同一玩家存档恢复新容器，连接引用和实体调度队列独立。 */
    private Player reconnect(Player previous, Queue<Runnable> tasks) throws Exception {
        var registered = ArgumentCaptor.forClass(Listener.class);
        verify(server.getPluginManager()).registerEvents(registered.capture(), same(plugin));
        var quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(previous);
        FoliaPlayerLifecycleTest.deliver(registered.getAllValues(), quit);
        var replacement = player(previous.getUniqueId(), previous.getName(), tasks);
        var join = mock(PlayerJoinEvent.class);
        when(join.getPlayer()).thenReturn(replacement);
        FoliaPlayerLifecycleTest.deliver(registered.getAllValues(), join);
        return replacement;
    }

    /** 通过真实指令转换和发送者回执检查参数、实体操作和消息的完成阶段。 */
    private CompletableFuture<Void> execute(@Nullable Player sender, String... args) {
        var ref = sender == null ? null : players.referenceOf(sender);
        var actor = new FoliaCommandActor(ref == null ? null : ref.uuid(), ref == null ? "控制台" : ref.name(),
                ref == null ? FoliaCommandActor.ActorType.CONSOLE : FoliaCommandActor.ActorType.PLAYER,
                ref, message -> {
                    messages.add(message);
                    return CompletableFuture.completedFuture(null);
                });
        var context = new FoliaCommandContext(actor, null, "/tpsbar", "tpsbar", args,
                FoliaTpsBarCommand.class.getAnnotation(Command.class),
                FoliaTpsBarCommand.class.getAnnotation(TeaNekoMCCommand.class), "mc@测试", CommandPermission.ALL,
                Set.of("teaneko.tpsbar.use"), List.of(), List.of(), "MC-1.7.0",
                FoliaCommandFixture.display(FoliaTpsBarCommand.class));
        return command.execute(new FoliaCommandConverter().__parse(context), List.of(args)).toCompletableFuture();
    }

    /** 模拟每个连接独立排队的实体回调和玩家存档中的布尔字段。 */
    private Player player(UUID id, String name, Queue<Runnable> tasks) {
        var player = mock(TestPlayer.class, withSettings().useConstructor(tasks));
        EntityScheduler scheduler = mock();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.hasPermission(FoliaPerformanceBar.PERMISSION)).thenReturn(true);
        var saved = new HashMap<>(saves.getOrDefault(id, Map.of()));
        saves.put(id, saved);
        PersistentDataContainer data = mock();
        when(data.getOrDefault(any(), eq(PersistentDataType.BOOLEAN), anyBoolean())).thenAnswer(call ->
                saved.getOrDefault(call.getArgument(0, NamespacedKey.class), call.getArgument(2, Boolean.class)));
        doAnswer(call -> {
            saved.put(call.getArgument(0), call.getArgument(2));
            return null;
        }).when(data).set(any(), eq(PersistentDataType.BOOLEAN), anyBoolean());
        when(player.getPersistentDataContainer()).thenReturn(data);
        when(player.getScheduler()).thenReturn(scheduler);
        when(server.isOwnedByCurrentRegion(player)).thenReturn(true);
        when(scheduler.runDelayed(eq(plugin), any(), any(), eq(1L))).thenAnswer(invocation -> {
            if (!plugin.isEnabled()) {
                throw new IllegalPluginAccessException("插件停用后不能登记任务。");
            }
            Consumer<ScheduledTask> callback = invocation.getArgument(1);
            var task = mock(ScheduledTask.class);
            tasks.add(() -> callback.accept(task));
            return task;
        });
        return player;
    }

    /**
     * 模拟 Folia 服务端玩家公开的实体调度器，与停用后拒绝任务的插件调度器共用实体队列。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    public abstract static class TestPlayer implements Player {
        public final TestEntityScheduler taskScheduler;

        protected TestPlayer(Queue<Runnable> tasks) {
            taskScheduler = new TestEntityScheduler(tasks);
        }
    }

    /**
     * 按真实实体的退休时机区分拒绝提交、排队后退休和正常执行。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    public static final class TestEntityScheduler {
        private final Queue<Runnable> tasks;
        private boolean retired;

        private TestEntityScheduler(Queue<Runnable> tasks) {
            this.tasks = tasks;
        }

        /**
         * @param action 下个实体刻执行的操作
         * @param onRetire 排队期间实体退休时的回调
         * @param ticks 调度延迟
         * @return 实体仍接受操作时为真
         */
        public boolean schedule(Consumer<Object> action, Consumer<Object> onRetire, long ticks) {
            assertEquals(1L, ticks);
            if (retired) {
                return false;
            }
            tasks.add(() -> (retired ? onRetire : action).accept(this));
            return true;
        }
    }

    private static BossBar shown(Player player) {
        var captured = ArgumentCaptor.forClass(BossBar.class);
        verify(player).showBossBar(captured.capture());
        return captured.getValue();
    }
}
