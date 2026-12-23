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
 * 向游戏内玩家开放只读配方图鉴，使用独立于模型管理的权限。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.1.0
 * @version MC-1.1.0
 */
@Command(value = "/recipes", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-recipe-browser-command")
@TeaNekoMCCommand(description = "按分类查看插件物品的合成方式和用途。", usage = "/recipes",
        permission = FoliaItemBrowser.RECIPE_PERMISSION, permissionDescription = "允许打开并浏览配方图鉴。")
public final class FoliaRecipeBrowserCommand {
    private final FoliaItemBrowser browser;

    /** @param browser 物品与配方目录 */
    public FoliaRecipeBrowserCommand(FoliaItemBrowser browser) {
        this.browser = browser;
    }

    /**
     * @param data 已完成权限校验的指令上下文
     * @param args 未消费的指令参数
     * @return 首屏打开或反馈消息发送完成的阶段
     */
    @DefaultCommand
    public CompletionStage<Void> open(CommandData<FoliaCommandContext> data, List<String> args) {
        var actor = data.getRawData().actor();
        if (!args.isEmpty()) {
            return actor.sendMessage("用法：/recipes");
        }
        var player = actor.player();
        if (player.isEmpty()) {
            return actor.sendMessage("请在游戏内打开配方图鉴。");
        }
        return browser.openRecipes(player.get()).exceptionallyCompose(failure -> {
            var cause = TaskFuture.unwrapException(failure);
            if (cause instanceof SecurityException) {
                return actor.sendMessage("你没有查看配方图鉴的权限。");
            }
            return CompletableFuture.failedStage(cause);
        });
    }
}
