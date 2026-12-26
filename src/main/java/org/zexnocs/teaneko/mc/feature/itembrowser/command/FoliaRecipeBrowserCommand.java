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
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
@Command(value = "/recipes", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-recipe-browser-command")
@TeaNekoMCCommand(description = "i18n:commands:command.recipes.description",
        usage = "i18n:commands:command.recipes.usage",
        permission = FoliaItemBrowser.RECIPE_PERMISSION,
        permissionDescription = "i18n:commands:command.recipes.permission")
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
        var context = data.getRawData();
        var actor = context.actor();
        if (!args.isEmpty()) {
            return context.sendUsage();
        }
        var player = actor.player();
        if (player.isEmpty()) {
            return context.reply("command.recipes.player_only");
        }
        return browser.openRecipes(player.get()).exceptionallyCompose(failure -> {
            var cause = TaskFuture.unwrapException(failure);
            if (cause instanceof SecurityException) {
                return context.reply("command.recipes.denied");
            }
            return CompletableFuture.failedStage(cause);
        });
    }
}
