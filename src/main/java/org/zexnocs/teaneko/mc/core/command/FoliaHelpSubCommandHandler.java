package org.zexnocs.teaneko.mc.core.command;

import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.interfaces.IHelpSubCommandHandler;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;

import java.util.concurrent.CompletionStage;

/**
 * 为 Folia 指令提供统一的 help 子指令反馈。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 * @see IHelpSubCommandHandler
 */
public final class FoliaHelpSubCommandHandler implements IHelpSubCommandHandler {
    private final FoliaCommandContext context;

    /**
     * 创建绑定到一次指令调用的帮助处理器。
     *
     * @param context Folia 指令上下文
     */
    public FoliaHelpSubCommandHandler(FoliaCommandContext context) {
        this.context = context;
    }

    /**
     * 显示注解中声明的指令说明与用法。
     *
     * @param commandData Core 指令数据
     * @param mapData 指令映射数据
     * @param args help 后的剩余参数
     */
    @Override
    public CompletionStage<Void> handleSubHelp(
            CommandData<?> commandData,
            CommandMapData mapData,
            String[] args) {
        String description = context.display().description();
        if (description.isBlank()) {
            return context.sendUsage();
        }
        return context.actor().sendMessage(description).thenCompose(ignored -> context.sendUsage());
    }
}
