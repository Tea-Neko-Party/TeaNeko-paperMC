package org.zexnocs.teaneko.core.command.event;

import lombok.Getter;
import lombok.Setter;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandErrorHandler;
import org.zexnocs.teaneko.core.command.interfaces.IHelpSubCommandHandler;

import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;

/**
 * 指令校验前的分发事件。同步监听器可以替换反馈和帮助处理器，或取消整个指令。
 * 取消时可以通过 {@link #setCompletionStage} 交回反馈阶段，没有额外反馈时立即结束。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.3.1
 * @version MC-1.0.0
 */
public class CommandDispatchEvent extends AbstractCommandEvent {
    private final Function<CommandDispatchEvent, CompletionStage<Void>> continuation;

    @Getter
    @Setter
    private @Nullable ICommandErrorHandler errorHandler;

    @Getter
    @Setter
    private @Nullable IHelpSubCommandHandler helpSubCommandHandler;

    /**
     * @param continuation 通知结束后使用本次事件继续匹配的操作
     * @param data 指令上下文
     * @param errorHandler 初始反馈处理器
     * @param helpSubCommandHandler 初始帮助处理器
     */
    public CommandDispatchEvent(Function<CommandDispatchEvent, CompletionStage<Void>> continuation,
                                @NonNull CommandData<?> data,
                                @NonNull ICommandErrorHandler errorHandler,
                                @NonNull IHelpSubCommandHandler helpSubCommandHandler) {
        super(data);
        this.continuation = Objects.requireNonNull(continuation, "指令分发的后续操作不能为空。");
        this.errorHandler = errorHandler;
        this.helpSubCommandHandler = helpSubCommandHandler;
    }

    /**
     * 同步监听器取消指令并接管反馈时，原调用方仍需等待该阶段。
     * 未取消的事件在通知结束后以真实分发结果为准。
     *
     * @param completionStage 指令处理或取消反馈的完成阶段
     */
    public void setCompletionStage(CompletionStage<Void> completionStage) {
        follow(completionStage);
    }

    /** 仅由事件服务在同步监听器均已返回且事件未取消时调用。 */
    @Override
    CompletionStage<Void> continueCommand() {
        return continuation.apply(this);
    }
}
