package org.zexnocs.teaneko.mc.feature.itembrowser.command;

import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.feature.itembrowser.FoliaItemBrowser;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 为游戏内管理员打开模型预览。浏览与领取分别授权，控制台只接收使用提示。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@Command(value = "/itembrowser", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-item-browser-command")
@TeaNekoMCCommand(description = "i18n:commands:command.itembrowser.description",
        usage = "i18n:commands:command.itembrowser.usage",
        permission = FoliaItemBrowser.PERMISSION,
        permissionDescription = "i18n:commands:command.itembrowser.permission",
        permissionDefault = TeaNekoMCCommand.PermissionDefault.OP,
        actions = @TeaNekoMCCommand.ActionPermission(value = FoliaItemBrowser.GIVE_PERMISSION,
                description = "i18n:commands:command.itembrowser.give.permission"))
public final class FoliaItemBrowserCommand {
    private final FoliaItemBrowser browser;

    /** @param browser 已注册模型物品的分类目录 */
    public FoliaItemBrowserCommand(FoliaItemBrowser browser) {
        this.browser = browser;
    }

    /**
     * @param data 已通过入口权限校验的指令上下文
     * @param args 未消费的指令参数
     * @return 窗口实际打开或提示发送完成的阶段
     */
    @DefaultCommand
    public CompletionStage<Void> open(CommandData<FoliaCommandContext> data, List<String> args) {
        var context = data.getRawData();
        var actor = context.actor();
        if (!args.isEmpty()) {
            return context.sendUsage();
        }
        var player = actor.player();
        if (player.isEmpty()) {
            return context.reply("command.itembrowser.player_only");
        }
        return browser.open(player.get()).exceptionallyCompose(failure -> {
            Throwable cause = TaskFuture.unwrapException(failure);
            if (cause instanceof SecurityException) {
                return context.reply("command.itembrowser.denied");
            }
            return CompletableFuture.failedStage(cause);
        });
    }
}
