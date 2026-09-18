package org.zexnocs.teaneko.mc.core.command;

import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 提供 TeaNeko MC 插件状态查询指令。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@Command(
        value = "/teaneko",
        permission = CommandPermission.ALL,
        scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class
)
@TeaNekoMCCommand(
        description = "显示 TeaNeko MC 插件状态。",
        usage = "/teaneko",
        permission = "teaneko.command.status",
        permissionDescription = "允许查看 TeaNeko MC 插件状态。"
)
public final class TeaNekoStatusCommand {
    /**
     * 返回插件版本与 Core 就绪状态。
     *
     * @param commandData Core 指令数据
     * @param args 指令参数
     */
    @DefaultCommand
    public CompletionStage<Void> showStatus(
            CommandData<FoliaCommandContext> commandData, List<String> args) {
        FoliaCommandContext context = commandData.getRawData();
        if (!args.isEmpty()) {
            return context.actor().sendMessage("用法：/teaneko");
        }
        return context.actor().sendMessage(
                "TeaNeko MC v" + context.pluginVersion() + " — Core 已就绪。"
        );
    }
}
