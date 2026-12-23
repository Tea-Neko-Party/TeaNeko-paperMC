package org.zexnocs.teaneko.mc.core.command.api;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * 表示一次指令的不可变发送者，并通过受控函数切回正确的 Folia 执行域发送消息。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
public final class FoliaCommandActor {
    private final @Nullable UUID uuid;
    private final String name;
    private final ActorType type;
    private final @Nullable FoliaOnlinePlayerRef playerRef;
    private final Function<String, CompletionStage<Void>> messenger;

    /**
     * 创建安全的指令发送者快照。
     *
     * @param uuid 玩家 UUID；非玩家发送者为 {@code null}
     * @param name 发送者名称
     * @param type 发送者类型
     * @param playerRef 在线玩家引用；非玩家发送者为 {@code null}
     * @param messenger 安全消息函数
     */
    public FoliaCommandActor(@Nullable UUID uuid, String name, ActorType type,
                             @Nullable FoliaOnlinePlayerRef playerRef,
                             Function<String, CompletionStage<Void>> messenger) {
        this.uuid = uuid;
        this.name = Objects.requireNonNull(name, "发送者名称不能为空。");
        this.type = Objects.requireNonNull(type, "发送者类型不能为空。");
        this.playerRef = playerRef;
        this.messenger = Objects.requireNonNull(messenger, "消息函数不能为空。");
    }

    /**
     * 获取玩家 UUID。
     *
     * @return 玩家发送者的 UUID；非玩家为空
     */
    public Optional<UUID> uuid() {
        return Optional.ofNullable(uuid);
    }

    /**
     * 获取入口时捕获的发送者名称。
     *
     * @return 发送者名称
     */
    public String name() {
        return name;
    }

    /**
     * 获取发送者类型。
     *
     * @return 发送者类型
     */
    public ActorType type() {
        return type;
    }

    /**
     * 获取在线玩家安全引用。
     *
     * @return 玩家发送者的安全引用；非玩家为空
     */
    public Optional<FoliaOnlinePlayerRef> player() {
        return Optional.ofNullable(playerRef);
    }

    /**
     * 在发送者所属执行域发送消息。非玩家回复句柄随指令结束释放，调用方需将反馈阶段接入返回值。
     *
     * @param message 中文反馈消息
     * @return 消息发送完成阶段
     */
    public CompletionStage<Void> sendMessage(String message) {
        return messenger.apply(Objects.requireNonNull(message, "消息不能为空。"));
    }

    /**
     * 将本次指令独占的业务操作和随后的消息回复绑定到同一取消范围。
     *
     * @param operation 可由当前指令取消、完成后产生反馈文字的操作
     * @return 操作和回复均已完成的阶段
     */
    public CompletionStage<Void> replyAfter(CompletionStage<String> operation) {
        var work = new StageScope();
        var reply = ScopedStage.from(work.track(operation)).thenCompose(message -> work.track(sendMessage(message)));
        return ScopedStage.from(work.bind(reply));
    }

    /**
     * 指令发送者类别。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public enum ActorType {
        PLAYER,
        CONSOLE,
        OTHER
    }
}
