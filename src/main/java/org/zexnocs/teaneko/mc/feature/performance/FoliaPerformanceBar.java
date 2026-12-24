package org.zexnocs.teaneko.mc.feature.performance;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.bossbar.FoliaBossBar;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.performance.FoliaPerformanceService;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Future;

/**
 * 将全局区域性能快照格式化一次，按玩家存档中的选择展示状态条。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
@TeaNekoInitializer(dependsOn = FoliaPerformanceService.class)
public final class FoliaPerformanceBar implements ITeaNekoInitializer {
    public static final String PERMISSION = "teaneko.tpsbar.use";
    private static final NamespacedKey VISIBLE = new NamespacedKey("teaneko", "performance/tpsbar_visible");
    private final FoliaPerformanceService performance;
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final ILogger logger;
    private volatile @Nullable Display display;

    /**
     * @param performance 全局性能快照来源
     * @param execution 文案加载和玩家实体调度服务
     * @param players 当前在线玩家目录
     * @param logger 记录文案或展示错误
     */
    public FoliaPerformanceBar(FoliaPerformanceService performance, FoliaExecutionService execution,
                               FoliaPlayerDirectory players, ILogger logger) {
        this.performance = performance;
        this.execution = execution;
        this.players = players;
        this.logger = logger;
    }

    /**
     * 异步加载本轮独立的语言表，从文案就绪后的第一份快照开始展示。
     *
     * @throws IllegalStateException 已经启动或性能采样服务不可用
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        if (display != null) {
            throw new IllegalStateException("性能条已经启动。");
        }
        var directory = plugin.getDataFolder().toPath();
        var language = execution.supplyAsync(() -> FoliaMessages.load(directory, "performance"))
                .toCompletableFuture();
        language.whenComplete((messages, failure) -> {
            if (failure != null && !(failure instanceof CancellationException)) {
                logger.warn("性能监控", "加载性能条文案失败，本次启动不展示性能条。", failure);
            }
        });
        var bar = new FoliaBossBar(execution, players, logger, FoliaPerformanceBar::visible);
        try {
            var subscription = performance.onSample(sample -> {
                if (language.state() != Future.State.SUCCESS) {
                    return;
                }
                // 进度与标题共用显示精度，避免不可见的 TPS 波动触发全服投递。
                var tps = BigDecimal.valueOf(sample.tps()).setScale(2, RoundingMode.HALF_UP);
                var title = language.resultNow().format("performance.global", Map.of(
                        "mspt", BigDecimal.valueOf(sample.mspt()).setScale(2, RoundingMode.HALF_UP).toPlainString(),
                        "tps", tps.toPlainString()));
                bar.update(Component.text(title), (float) Math.clamp(tps.doubleValue() / 20, 0, 1),
                        sample.mspt() > 50 ? BossBar.Color.RED : BossBar.Color.GREEN);
            });
            display = new Display(bar, language, subscription);
        } catch (RuntimeException | Error failure) {
            language.cancel(false);
            bar.close();
            throw failure;
        }
    }

    /** 未设置的玩家沿用默认展示，仅在玩家实体域读取原生存档。 */
    private static boolean visible(Player player) {
        return player.getPersistentDataContainer().getOrDefault(VISIBLE, PersistentDataType.BOOLEAN, true);
    }

    /** 各次指令只借用进入时的展示会话。 */
    private Display requireDisplay() {
        var current = display;
        if (current == null) {
            throw new IllegalStateException("性能条尚未启动或已关闭。");
        }
        return current;
    }

    /**
     * @param key 不带参数的指令提示键
     * @return 与标题共用的语言表就绪后取得的提示
     * @throws IllegalStateException 性能条尚未启动或已关闭
     */
    public CompletionStage<String> message(String key) {
        return ScopedStage.from(requireDisplay().language).thenApply(messages -> messages.text(key));
    }

    /**
     * 在同一次实体回调中复核权限、反转存档选择并刷新当前连接。连续操作按实体域执行顺序生效。
     *
     * @param ref 指令发送者本次登录的引用
     * @return 切换结果或权限拒绝的反馈文字
     * @throws IllegalStateException 性能条尚未就绪
     */
    public CompletionStage<String> toggle(FoliaOnlinePlayerRef ref) {
        var current = requireDisplay();
        var work = new StageScope();
        // 指令可以撤销自己的实体操作，不能撤销所有玩家共用的语言加载任务。
        var ready = work.track(ScopedStage.observe(current.language));
        var result = ScopedStage.from(ready).thenCompose(messages -> {
            var change = execution.supplyForPlayer(ref, player -> {
                if (display != current || work.isClosed()) {
                    throw new CancellationException("性能条切换已失效。");
                }
                if (!player.hasPermission(PERMISSION)) {
                    return messages.text("performance.denied");
                }
                boolean enabled = !visible(player);
                player.getPersistentDataContainer().set(VISIBLE, PersistentDataType.BOOLEAN, enabled);
                current.bar.refreshVisibility(player);
                return messages.text(enabled ? "performance.enabled" : "performance.disabled");
            });
            return work.track(change);
        });
        return ScopedStage.from(work.bind(result));
    }

    /** 只撤销展示订阅并隐藏状态条，其他消费者仍可使用采样服务。 */
    @Override
    public void close() throws Exception {
        var current = display;
        display = null;
        if (current != null) {
            current.close();
        }
    }

    /**
     * 一轮展示独占的状态条、语言表和订阅，旧指令不得修改重启后的选择。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Display(FoliaBossBar bar, CompletableFuture<FoliaMessages> language, AutoCloseable subscription)
            implements AutoCloseable {
        /** 结束未完成的文案加载，撤回订阅，即使注销失败也释放状态条。 */
        @Override
        public void close() throws Exception {
            try (bar; subscription) {
                language.cancel(false);
            }
        }
    }
}
