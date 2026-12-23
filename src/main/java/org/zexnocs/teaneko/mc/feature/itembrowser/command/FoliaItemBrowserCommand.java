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
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
@Command(value = "/itembrowser", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-item-browser-command")
@TeaNekoMCCommand(description = "按分类浏览已注册的模型物品。", usage = "/itembrowser",
        permission = FoliaItemBrowser.PERMISSION, permissionDescription = "允许打开并浏览模型物品目录。",
        permissionDefault = TeaNekoMCCommand.PermissionDefault.OP,
        actions = @TeaNekoMCCommand.ActionPermission(value = FoliaItemBrowser.GIVE_PERMISSION,
                description = "允许在管理员模型预览中左键领取物品。"))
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
        var actor = data.getRawData().actor();
        if (!args.isEmpty()) {
            return actor.sendMessage("用法：/itembrowser");
        }
        var player = actor.player();
        if (player.isEmpty()) {
            return actor.sendMessage("请由游戏内管理员打开物品浏览菜单。");
        }
        return browser.open(player.get()).exceptionallyCompose(failure -> {
            Throwable cause = TaskFuture.unwrapException(failure);
            if (cause instanceof SecurityException) {
                return actor.sendMessage("你没有浏览模型物品的权限。");
            }
            return CompletableFuture.failedStage(cause);
        });
    }
}
