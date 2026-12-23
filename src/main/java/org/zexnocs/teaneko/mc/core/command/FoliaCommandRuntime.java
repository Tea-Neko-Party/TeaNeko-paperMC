package org.zexnocs.teaneko.mc.core.command;

import org.zexnocs.teaneko.core.actuator.task.result.ScopedStage;
import org.zexnocs.teaneko.core.actuator.task.result.StageScope;
import org.zexnocs.teaneko.core.command.interfaces.ICommandDispatcher;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.interfaces.IFoliaCommandDispatcher;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 一轮指令绑定独享的分发入口。只持有转换与执行依赖，注销后旧适配器不能访问下一轮。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
final class FoliaCommandRuntime implements IFoliaCommandDispatcher, AutoCloseable {
    private final ICommandDispatcher dispatcher;
    private final FoliaCommandConverter converter;
    private final StageScope pending = new StageScope();
    private volatile boolean active;

    FoliaCommandRuntime(ICommandDispatcher dispatcher, FoliaCommandConverter converter) {
        this.dispatcher = dispatcher;
        this.converter = converter;
    }

    /** 全部绑定成功后由注册者一次启用。 */
    void activate() {
        active = true;
    }

    @Override
    public boolean isActive() {
        return active;
    }

    /** 调用 Core 期间绑定也可能被释放。归属于旧绑定的迟到结果在登记时撤回。 */
    @Override
    public CompletionStage<Void> dispatch(FoliaCommandContext context) {
        if (!active) {
            return CompletableFuture.failedStage(new IllegalStateException("指令绑定已经失效。"));
        }
        var result = dispatcher.dispatch(converter.__parse(context), new FoliaCommandErrorHandler(context),
                new FoliaHelpSubCommandHandler(context));
        return ScopedStage.from(pending.track(result));
    }

    /** 先停止接收，再结束本轮尚未完成的分发。 */
    @Override
    public void close() {
        active = false;
        pending.close();
    }
}
