package org.zexnocs.teaneko.mc.feature.workshop.command;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.feature.workshop.WorkshopClaims;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 本人领取一件尚未送达的拆机返还物，不接受收件人、机型、件数或操作号。
 *
 * @author zExNocs
 * @date 2026/12/28
 * @since MC-1.12.0
 * @version MC-1.12.0
 */
@Command(value = "/nekoreturn", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-nekoreturn-command")
@TeaNekoMCCommand(description = "i18n:commands:command.nekoreturn.description",
        usage = "i18n:commands:command.nekoreturn.usage",
        permission = WorkshopClaims.PERMISSION,
        permissionDescription = "i18n:commands:command.nekoreturn.permission")
public final class WorkshopReturnCommand {
    private final WorkshopClaims claims;

    /** @param claims 工坊拆机返还服务 */
    public WorkshopReturnCommand(WorkshopClaims claims) {
        this.claims = claims;
    }

    /**
     * @param data 已验权的本次指令
     * @param extra 多余参数
     * @return 交付与本人反馈均已结束的阶段
     */
    @DefaultCommand
    public CompletionStage<Void> execute(CommandData<FoliaCommandContext> data, List<String> extra) {
        var context = data.getRawData();
        if (!extra.isEmpty()) {
            return context.sendUsage();
        }
        var actor = context.actor();
        var player = actor.player();
        if (player.isEmpty()) {
            return context.reply("command.player_only");
        }
        return actor.replyAfter(claims.claim(player.get()));
    }
}
