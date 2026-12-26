package org.zexnocs.teaneko.mc.feature.breeding.command;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.feature.breeding.HybridReloadService;

import java.util.List;
import java.util.concurrent.CompletionStage;

import static org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand.PermissionDefault.OP;

/**
 * 管理员检查或热加载育种配置，控制台和玩家均由原指令执行域接收结果。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
@Command(value = "/hybrid", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-hybrid-command")
@TeaNekoMCCommand(usage = "/hybrid <check|reload|status>", permission = "teaneko.hybrid", permissionDefault = OP)
public final class HybridCommand {
    private final HybridReloadService rules;

    /** @param rules 本次启动的育种规则管理入口 */
    public HybridCommand(HybridReloadService rules) {
        this.rules = rules;
    }

    /** @return 指令说明发送阶段 */
    @DefaultCommand
    public CompletionStage<Void> help(CommandData<FoliaCommandContext> data, List<String> args) {
        return data.getRawData().actor().sendMessage(rules.usage());
    }

    /** @return 仅读取内存状态的反馈阶段 */
    @SubCommand("status")
    @TeaNekoMCSubCommand(permission = "teaneko.hybrid.status", permissionDefault = OP)
    public CompletionStage<Void> status(CommandData<FoliaCommandContext> data, List<String> args) {
        return data.getRawData().actor().sendMessage(args.isEmpty() ? rules.status() : rules.usage());
    }

    /** @return 只检查磁盘文件，不发布的反馈阶段 */
    @SubCommand("check")
    @TeaNekoMCSubCommand(permission = "teaneko.hybrid.check", permissionDefault = OP)
    public CompletionStage<Void> check(CommandData<FoliaCommandContext> data, List<String> args) {
        return args.isEmpty() ? data.getRawData().actor().replyAfter(rules.inspect(false)) : help(data, args);
    }

    /** @return 包含全局域发布和指令回复的完成阶段 */
    @SubCommand("reload")
    @TeaNekoMCSubCommand(permission = "teaneko.hybrid.reload", permissionDefault = OP)
    public CompletionStage<Void> reload(CommandData<FoliaCommandContext> data, List<String> args) {
        return args.isEmpty() ? data.getRawData().actor().replyAfter(rules.inspect(true)) : help(data, args);
    }
}
