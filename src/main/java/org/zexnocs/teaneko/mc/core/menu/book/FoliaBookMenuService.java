package org.zexnocs.teaneko.mc.core.menu.book;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.inventory.Book;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuListener;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 管理有期限的书本确认，返回的阶段在确认、替换、取消、离线或过期时结束。
 * 服务仅保存身份与结果；原生点击回调也只捕获身份，不持有玩家或书本会话。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(priority = 500, dependsOn = FoliaExecutionService.class)
public final class FoliaBookMenuService extends FoliaMenuListener {
    private final FoliaExecutionService execution;
    private final ConcurrentMap<UUID, Session> sessions = new ConcurrentHashMap<>();
    private @Nullable ScheduledThreadPoolExecutor expiry;

    /** @param execution 玩家实体域服务 */
    public FoliaBookMenuService(FoliaExecutionService execution) {
        this.execution = Objects.requireNonNull(execution, "书本菜单执行域服务不能为空。");
    }

    /** 创建只处理确认期限的受管理虚拟线程。 */
    @Override
    protected void prepareSessions(JavaPlugin plugin) {
        expiry = new ScheduledThreadPoolExecutor(
                1, Thread.ofVirtual().name("teaneko-book-expiry-", 0).factory());
        expiry.setRemoveOnCancelPolicy(true);
    }

    /**
     * 打开书本并等待一次确认。关闭客户端书本不会取消确认权，调用方可显式取消或等待期限。
     * 业务通过返回阶段继续组合，不能依赖确认时客户端仍在显示同一本书。
     *
     * @param player 玩家身份
     * @param menu 书本定义
     * @return 确认结果；替换、取消、离线、过期或打开失败时异常结束
     */
    public CompletionStage<FoliaBookSubmit> open(FoliaOnlinePlayerRef player, FoliaBookMenu menu) {
        Objects.requireNonNull(player, "书本菜单玩家不能为空。");
        Objects.requireNonNull(menu, "书本菜单定义不能为空。");
        var session = new Session(player, menu.lifetime().toNanos());
        Session previous;
        synchronized (this) {
            var timer = expiry;
            if (!accepting() || timer == null) {
                return CompletableFuture.failedStage(new IllegalStateException("书本菜单服务尚未启动或正在关闭。"));
            }
            previous = sessions.put(player.uuid(), session);
            var timeout = timer.schedule(
                    () -> finish(session, new TimeoutException("书本确认已经过期。")),
                    menu.lifetime().toNanos(), TimeUnit.NANOSECONDS);
            session.result.whenComplete((ignored, failure) -> {
                timeout.cancel(false);
                session.work.close();
                sessions.remove(player.uuid(), session);
            });
        }
        if (previous != null) {
            previous.result.completeExceptionally(new CancellationException("书本确认已被新请求替换。"));
        }
        try {
            var scheduled = execution.runForPlayer(player, borrowed -> {
                if (!accepting() || sessions.get(player.uuid()) != session || session.result.isDone()) {
                    throw new CancellationException("书本打开请求已经失效。");
                }
                var pages = new ArrayList<>(menu.pages());
                Component confirmation = menu.confirmLabel().clickEvent(confirmation(player.uuid(), session.id, menu));
                pages.add(confirmation);
                borrowed.openBook(Book.book(menu.title(), menu.author(), pages));
            });
            session.work.track(scheduled).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    finish(session, failure);
                }
            });
        } catch (RuntimeException exception) {
            finish(session, exception);
        }
        return ScopedStage.readOnly(session.result);
    }

    /**
     * 使当前书本确认权立即失效，不关闭其他窗口，也不假定客户端书本能够被服务端关闭。
     *
     * @param player 玩家身份
     */
    public void cancel(FoliaOnlinePlayerRef player) {
        Session session = sessions.remove(Objects.requireNonNull(player, "书本菜单玩家不能为空。").uuid());
        if (session != null) {
            session.result.completeExceptionally(new CancellationException("书本确认已经取消。"));
        }
    }

    /** @param event 玩家退出事件 */
    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Session session = sessions.remove(event.getPlayer().getUniqueId());
        if (session != null) {
            session.result.completeExceptionally(new CancellationException("书本确认玩家已经离线。"));
        }
    }

    /** 结束所有确认阶段并取消期限任务。 */
    @Override
    protected void closeSessions() {
        for (Session session : sessions.values()) {
            session.result.completeExceptionally(new CancellationException("书本菜单服务已经关闭。"));
        }
        sessions.clear();
        if (expiry != null) {
            expiry.shutdownNow();
            expiry = null;
        }
    }

    /** 平台保留原生回调直到期限结束，旧回调不能强引用已卸载的菜单服务。 */
    private ClickEvent<?> confirmation(UUID owner, UUID sessionId, FoliaBookMenu menu) {
        var target = new WeakReference<>(this);
        return ClickEvent.callback(audience -> {
            var service = target.get();
            if (service != null) {
                service.confirm(owner, sessionId, audience);
            }
        }, ClickCallback.Options.builder().lifetime(menu.lifetime()).uses(ClickCallback.UNLIMITED_USES).build());
    }

    /** 在回调入口只捕获玩家身份，再进入 Entity 校验会话并发布结果。 */
    private void confirm(UUID owner, UUID sessionId, Audience audience) {
        Session session = sessions.get(owner);
        if (!accepting() || session == null || !session.id.equals(sessionId) || session.result.isDone()
                || !(audience instanceof Player player) || !owner.equals(player.getUniqueId())
                || !session.submitted.compareAndSet(false, true)) {
            return;
        }
        try {
            var scheduled = execution.runForPlayer(session.player, borrowed -> {
                if (accepting() && sessions.get(owner) == session && !session.result.isDone()) {
                    if (System.nanoTime() - session.started >= session.lifetimeNanos) {
                        finish(session, new TimeoutException("书本确认已经过期。"));
                    } else {
                        session.result.complete(new FoliaBookSubmit(session.player, session.id));
                    }
                }
            });
            session.work.track(scheduled).whenComplete((ignored, failure) -> {
                if (failure != null) {
                    finish(session, failure);
                }
            });
        } catch (RuntimeException exception) {
            finish(session, exception);
        }
    }

    /** 完成失败路径并清理索引，已发布的其他会话不受影响。 */
    private void finish(Session session, Throwable failure) {
        session.result.completeExceptionally(failure);
        sessions.remove(session.player.uuid(), session);
    }

    /**
     * 不包含 Bukkit 活对象的确认状态。
     *
     * @author zExNocs
     * @date 2026/12/21
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Session {
        private final UUID id = UUID.randomUUID();
        private final FoliaOnlinePlayerRef player;
        private final CompletableFuture<FoliaBookSubmit> result = new CompletableFuture<>();
        private final StageScope work = new StageScope();
        private final AtomicBoolean submitted = new AtomicBoolean();
        private final long started = System.nanoTime();
        private final long lifetimeNanos;

        private Session(FoliaOnlinePlayerRef player, long lifetimeNanos) {
            this.player = player;
            this.lifetimeNanos = lifetimeNanos;
        }
    }
}
