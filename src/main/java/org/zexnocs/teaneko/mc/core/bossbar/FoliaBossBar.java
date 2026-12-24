package org.zexnocs.teaneko.mc.core.bossbar;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * 一条可按玩家选择是否显示的周期公告。全局区域维护连接集合，各实体域只操作自己的状态条。
 * 持有者负责定期刷新并在结束时关闭，不同实例可同时展示。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.6.0
 * @version MC-1.7.0
 */
public final class FoliaBossBar implements AutoCloseable {
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final ILogger logger;
    private final Predicate<Player> visibility;
    private final Map<FoliaOnlinePlayerRef, Viewer> viewers = new ConcurrentHashMap<>();
    private volatile @Nullable Frame latest;
    private boolean closed;

    /**
     * @param execution 玩家实体调度服务
     * @param players 提供当前连接快照的目录
     * @param logger 记录状态条投递错误
     */
    public FoliaBossBar(FoliaExecutionService execution, FoliaPlayerDirectory players, ILogger logger) {
        this(execution, players, logger, player -> true);
    }

    /**
     * @param execution 玩家实体调度服务
     * @param players 提供当前连接快照的目录
     * @param logger 记录状态条投递错误
     * @param visibility 首次投递和显式刷新时在实体域读取的可见性规则，不得保存玩家对象
     */
    public FoliaBossBar(FoliaExecutionService execution, FoliaPlayerDirectory players, ILogger logger,
                        Predicate<Player> visibility) {
        this.execution = execution;
        this.players = players;
        this.logger = logger;
        this.visibility = visibility;
    }

    /**
     * 在全局区域刷新。每个连接最多排队一次，实体回调开始时读取最新内容。
     *
     * @param title 本轮标题
     * @param progress 填充比例，范围为 0 到 1
     * @param color 条形颜色
     * @throws IllegalArgumentException 进度超出范围或不是有限数值
     */
    public void update(Component title, float progress, BossBar.Color color) {
        if (closed) {
            return;
        }
        if (!Float.isFinite(progress) || progress < 0 || progress > 1) {
            throw new IllegalArgumentException("BossBar 进度必须在 0 到 1 之间。");
        }
        var frame = new Frame(Objects.requireNonNull(title, "标题不能为空。"), progress,
                Objects.requireNonNull(color, "颜色不能为空。"));
        latest = frame;
        var online = players.onlinePlayers();
        viewers.keySet().retainAll(online);
        for (var ref : online) {
            var viewer = viewers.computeIfAbsent(ref, key -> new Viewer());
            if (viewer.pending || viewer.hidden || frame.equals(viewer.shown)) {
                continue;
            }
            viewer.pending = true;
            execution.runForPlayer(ref, player -> {
                var next = latest;
                if (next == null || viewer.hidden) {
                    return;
                }
                if (viewer.bar == null && !visibility.test(player)) {
                    viewer.hidden = true;
                    return;
                }
                viewer.render(player, next);
            }).whenComplete((ignored, failure) -> {
                viewer.pending = false;
                if (failure != null && latest != null && players.isOnline(ref)) {
                    logger.warn("BossBar", "更新玩家状态条失败。", failure);
                }
            });
        }
    }

    /**
     * 在玩家实体域重新读取显示规则，立即隐藏或恢复最近一次内容。
     * 尚未收到首帧的连接会在首次投递时读取规则。
     *
     * @param player 当前连接的玩家
     * @throws CancellationException 玩家连接已失效
     */
    public void refreshVisibility(Player player) {
        var viewer = viewers.get(players.referenceOf(player));
        if (viewer == null) {
            return;
        }
        if (!visibility.test(player)) {
            viewer.hide(player);
            return;
        }
        // 先恢复全局域的清理责任，再读取内容。并发关闭时要么收到隐藏任务，要么读到空帧。
        viewer.hidden = false;
        var frame = latest;
        if (frame != null) {
            viewer.render(player, frame);
        }
    }

    /** 在全局区域停止刷新并向仍在线的原连接提交隐藏操作。 */
    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        latest = null;
        // 移交后玩家目录和展示服务都可能已经关闭，回执只保留日志接口。
        var log = logger;
        viewers.forEach((ref, viewer) -> {
            if (!viewer.hidden && players.isOnline(ref)) {
                execution.retireBossBar(ref, () -> viewer.bar).whenComplete((ignored, failure) -> {
                    if (failure != null && !(failure instanceof CancellationException)) {
                        log.warn("BossBar", "隐藏玩家状态条失败。", failure);
                    }
                });
            }
        });
        viewers.clear();
    }

    /**
     * 一次刷新发布的不可变内容，供各实体域读取。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private record Frame(Component title, float progress, BossBar.Color color) {
    }

    /**
     * 仅实体域读写可变状态条。全局区域读取可见性和最近的显示结果，独占周期任务的提交权。
     *
     * @author zExNocs
     * @date 2026/12/24
     * @since MC-1.6.0
     * @version MC-1.7.0
     */
    private static final class Viewer {
        private @Nullable BossBar bar;
        private volatile @Nullable Frame shown;
        private volatile boolean hidden;
        private volatile boolean pending;

        /** 每次恢复显示时创建新条，后续刷新只改动已显示的实例。 */
        private void render(Player player, Frame frame) {
            if (bar == null) {
                var created = BossBar.bossBar(frame.title, frame.progress, frame.color, BossBar.Overlay.PROGRESS);
                player.showBossBar(created);
                bar = created;
            } else {
                bar.name(frame.title).progress(frame.progress).color(frame.color);
            }
            shown = frame;
        }

        /** 清空已显示内容后停止派发，恢复显示时即使数值没变也能重新展示。 */
        private void hide(Player player) {
            if (bar != null) {
                player.hideBossBar(bar);
                bar = null;
                shown = null;
            }
            hidden = true;
        }
    }
}
