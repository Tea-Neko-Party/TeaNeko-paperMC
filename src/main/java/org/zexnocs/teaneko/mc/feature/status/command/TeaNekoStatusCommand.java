package org.zexnocs.teaneko.mc.feature.status.command;

import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;

/**
 * 提供 TeaNeko MC 插件状态查询指令。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 */
@Command(
        value = "/teaneko",
        permission = CommandPermission.ALL,
        scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class
)
@TeaNekoMCCommand(
        description = "i18n:commands:command.teaneko.description",
        usage = "i18n:commands:command.teaneko.usage",
        permission = "teaneko.command.status",
        permissionDescription = "i18n:commands:command.teaneko.permission"
)
public final class TeaNekoStatusCommand {
    /**
     * 返回插件版本与 Core 就绪状态。
     *
     * @param commandData Core 指令数据
     * @param args 指令参数
     * @return 发送状态或用法提示的完成阶段
     */
    @DefaultCommand
    public CompletionStage<Void> showStatus(
            CommandData<FoliaCommandContext> commandData, List<String> args) {
        FoliaCommandContext context = commandData.getRawData();
        if (!args.isEmpty()) {
            return context.sendUsage();
        }
        return context.reply("command.teaneko.ready", Map.of("version", context.pluginVersion()));
    }
}
