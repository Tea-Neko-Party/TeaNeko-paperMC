package org.zexnocs.teaneko.mc.feature.performance.command;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.feature.performance.FoliaPerformanceBar;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 允许玩家切换自己屏幕上的全局区域性能条。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.6.0
 * @version MC-1.9.0
 */
@Command(value = "/tpsbar", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-tpsbar-command")
@TeaNekoMCCommand(description = "i18n:commands:command.tpsbar.description",
        usage = "i18n:commands:command.tpsbar.usage",
        permission = FoliaPerformanceBar.PERMISSION,
        permissionDescription = "i18n:commands:command.tpsbar.permission")
public final class FoliaTpsBarCommand {
    private final FoliaPerformanceBar bar;

    /** @param bar 性能条与个人显示设置 */
    public FoliaTpsBarCommand(FoliaPerformanceBar bar) {
        this.bar = bar;
    }

    /**
     * @param data 本次指令的发送者快照
     * @param extra 多余的参数
     * @return 设置修改与指令反馈的完成阶段
     */
    @DefaultCommand
    public CompletionStage<Void> execute(CommandData<FoliaCommandContext> data, List<String> extra) {
        var actor = data.getRawData().actor();
        if (!extra.isEmpty()) {
            return actor.replyAfter(bar.message("performance.usage"));
        }
        var player = actor.player();
        if (player.isEmpty()) {
            return actor.replyAfter(bar.message("performance.player_only"));
        }
        return actor.replyAfter(bar.toggle(player.get()));
    }
}
