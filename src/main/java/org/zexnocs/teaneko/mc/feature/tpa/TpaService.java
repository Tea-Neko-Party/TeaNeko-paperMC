package org.zexnocs.teaneko.mc.feature.tpa;

import com.google.common.cache.CacheBuilder;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentMap;

import static org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils.commandButton;

/**
 * 保存单次登录期间收到的传送请求。接收方只有一个待确认请求，处理时原子取走，避免重复执行。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@TeaNekoInitializer(priority = 150, dependsOn = {FoliaExecutionService.class, FoliaPlayerDirectory.class})
public final class TpaService implements ITeaNekoInitializer {
    public static final String PERMISSION = "teaneko.tpa.use";
    private static final Duration LIFETIME = Duration.ofSeconds(60);
    private final FoliaExecutionService execution;
    private final FoliaPlayerDirectory players;
    private final FoliaMessages messages;
    private final RegistrationSlot<Inbox> runtime = new RegistrationSlot<>("玩家传送请求", Inbox::close);

    /**
     * @param execution 玩家消息和传送执行域
     * @param players 在线玩家目录
     * @param dataDirectory 插件数据目录，用于启动时加载文案覆盖
     */
    public TpaService(FoliaExecutionService execution, FoliaPlayerDirectory players,
                       @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.execution = execution;
        this.players = players;
        this.messages = FoliaMessages.load(Path.of(dataDirectory), "tpa");
    }

    /** 每轮启用使用独立的请求表。 */
    @Override
    public void initialize(JavaPlugin plugin) {
        runtime.register(() -> new Inbox(LIFETIME));
    }

    /**
     * 在接收方实体执行域确认其仍能响应请求，登记成功后才显示提示。
     *
     * @param sender 发起玩家
     * @param receiver 确认请求的玩家
     * @param here 为真时邀请接收方过来，否则申请前往接收方身边
     * @return 给发起方的发送结果
     */
    public CompletionStage<String> request(FoliaOnlinePlayerRef sender, FoliaOnlinePlayerRef receiver, boolean here) {
        if (sender.uuid().equals(receiver.uuid())) {
            return CompletableFuture.completedFuture(messages.text("tpa.self"));
        }
        var inbox = runtime.current();
        if (inbox == null) {
            return CompletableFuture.completedFuture(messages.text("tpa.unavailable"));
        }
        var work = new StageScope();
        var delivery = execution.supplyForPlayer(receiver, player -> {
            if (work.isClosed() || runtime.current() != inbox || !players.isOnline(sender)) {
                return messages.text("tpa.cancelled");
            }
            if (!player.hasPermission(PERMISSION)) {
                return messages.text("tpa.blocked");
            }
            var previous = inbox.requests.get(receiver);
            if (previous != null && !players.isOnline(previous.sender())) {
                inbox.requests.remove(receiver, previous);
            }
            var request = new Request(UUID.randomUUID(), sender, here);
            if (inbox.requests.putIfAbsent(receiver, request) != null) {
                return messages.text("tpa.busy");
            }
            try {
                var description = messages.format(here ? "tpa.here.received" : "tpa.request.received",
                        Map.of("sender", sender.name(), "seconds", LIFETIME.toSeconds()));
                var subject = Map.of("sender", sender.name());
                var acceptHint = messages.format(here ? "tpa.here.hint" : "tpa.request.hint", subject);
                player.sendMessage(Component.text(description)
                        .appendNewline()
                        .append(commandButton(messages.text("tpa.accept.label"), NamedTextColor.GREEN,
                                "/tpa accept " + request.id(), acceptHint))
                        .append(Component.text("    "))
                        .append(commandButton(messages.text("tpa.deny.label"), NamedTextColor.RED,
                                "/tpa deny " + request.id(), messages.format("tpa.deny.hint", subject))));
            } catch (RuntimeException failure) {
                inbox.requests.remove(receiver, request);
                throw failure;
            }
            return messages.format(here ? "tpa.here.sent" : "tpa.request.sent",
                    Map.of("receiver", receiver.name(), "seconds", LIFETIME.toSeconds()));
        });
        var response = inbox.track(work, delivery).exceptionallyCompose(failure ->
                offlineOrFail(failure, messages.text("tpa.receiver_offline")));
        return ScopedStage.from(work.bind(response));
    }

    /**
     * 处理未指定请求标识的原有指令，使用接收者当前的唯一请求。
     *
     * @param receiver 作出决定的玩家
     * @param accept 是否接受
     * @return 给接收方的处理结果
     */
    public CompletionStage<String> respond(FoliaOnlinePlayerRef receiver, boolean accept) {
        return respond(receiver, accept, null);
    }

    /**
     * 点击历史消息时必须匹配该次请求。比较后按值原子移除，避免过期或并发点击误删后来的邀请。
     * 接受时在目的玩家的实体域读取当前位置，再由移动方发起异步传送。
     *
     * @param receiver 作出决定的玩家及其当前登录身份
     * @param accept 是否接受
     * @param requestId 按钮绑定的请求标识，未指定时处理当前请求
     * @return 给接收方的处理结果
     */
    public CompletionStage<String> respond(FoliaOnlinePlayerRef receiver, boolean accept, @Nullable UUID requestId) {
        var inbox = runtime.current();
        if (inbox == null) {
            return CompletableFuture.completedFuture(messages.text("tpa.unavailable"));
        }
        var request = inbox.requests.get(receiver);
        if (request == null || (requestId != null && !requestId.equals(request.id()))
                || !inbox.requests.remove(receiver, request)) {
            return CompletableFuture.completedFuture(messages.text("tpa.expired"));
        }
        var sender = request.sender();
        if (!players.isOnline(sender) || !players.isOnline(receiver)) {
            return CompletableFuture.completedFuture(messages.text("tpa.sender_offline"));
        }
        var work = new StageScope();
        if (!accept) {
            var refusal = notifySender(inbox, work, sender,
                    messages.format("tpa.denied.sender", Map.of("receiver", receiver.name())),
                    messages.format("tpa.denied.receiver", Map.of("sender", sender.name())));
            return ScopedStage.from(work.bind(refusal));
        }
        var moving = request.here() ? receiver : sender;
        var destination = request.here() ? sender : receiver;
        var location = execution.supplyForPlayer(destination, player -> {
            if (!player.hasPermission(PERMISSION)) {
                return Optional.<FoliaLocationSnapshot>empty();
            }
            return Optional.of(FoliaLocationSnapshot.capture(player.getLocation()));
        });
        var response = inbox.track(work, location).thenCompose(target -> {
            if (work.isClosed() || runtime.current() != inbox || target.isEmpty() || !players.isOnline(destination)) {
                return CompletableFuture.completedFuture(false);
            }
            var transfer = execution.teleportPlayer(moving, target.get(), player -> !work.isClosed()
                    && runtime.current() == inbox && players.isOnline(destination) && player.hasPermission(PERMISSION));
            return inbox.track(work, transfer);
        }).thenCompose(success -> {
            String message = success
                    ? messages.format("tpa.success", Map.of("moving", moving.name(), "destination", destination.name()))
                    : messages.text("tpa.failed");
            return notifySender(inbox, work, sender, message, message);
        }).exceptionallyCompose(failure ->
                offlineOrFail(failure, messages.text("tpa.disconnected")));
        return ScopedStage.from(work.bind(response));
    }

    /** 即使发起方在收到答复前离线，接收方仍应得到确定的执行结果。 */
    private CompletionStage<String> notifySender(Inbox inbox, StageScope work, FoliaOnlinePlayerRef sender,
                                                  String message, String response) {
        if (work.isClosed() || runtime.current() != inbox || !players.isOnline(sender)) {
            return CompletableFuture.completedFuture(response);
        }
        var receipt = execution.runForPlayer(sender, player -> player.sendMessage(message));
        return inbox.track(work, receipt)
                .thenApply(ignored -> response)
                .exceptionallyCompose(failure -> offlineOrFail(failure, response));
    }

    /** 仅将实体退役等取消映射为玩家可读的结果，其他异常交给指令层统一记录。 */
    private static CompletionStage<String> offlineOrFail(Throwable failure, String response) {
        var cause = TaskFuture.unwrapException(failure);
        return cause instanceof CancellationException
                ? CompletableFuture.completedFuture(response) : CompletableFuture.failedFuture(cause);
    }

    /** 关闭时撤回尚未执行的调度并释放未响应的请求。 */
    @Override
    public void close() {
        runtime.close();
    }

    /**
     * 唯一标识区分同一玩家重复发出的邀请，目的位置在确认时读取。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.0.0
     * @version MC-1.1.0
     */
    private record Request(UUID id, FoliaOnlinePlayerRef sender, boolean here) {
    }

    /**
     * 按接收方的登录引用索引，重连后无法确认旧请求，读取和重复发送不会延长有效期。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.0.0
     * @version MC-1.1.0
     */
    private static final class Inbox implements AutoCloseable {
        private final StageScope tasks = new StageScope();
        private final ConcurrentMap<FoliaOnlinePlayerRef, Request> requests;

        private Inbox(Duration lifetime) {
            requests = CacheBuilder.newBuilder().expireAfterWrite(lifetime)
                    .<FoliaOnlinePlayerRef, Request>build().asMap();
        }

        /** 指令撤回和插件关闭均能取消尚未执行的实体调度。 */
        private <T> ScopedStage<T> track(StageScope work, CompletionStage<T> stage) {
            return ScopedStage.from(work.track(tasks.track(stage)));
        }

        /** 释放本轮持有的任务和请求。 */
        @Override
        public void close() {
            tasks.close();
            requests.clear();
        }
    }
}
