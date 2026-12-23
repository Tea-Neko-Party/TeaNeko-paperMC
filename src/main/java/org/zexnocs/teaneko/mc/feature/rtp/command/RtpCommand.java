package org.zexnocs.teaneko.mc.feature.rtp.command;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.feature.rtp.RtpService;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 玩家在当前世界内发起随机传送的指令入口。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
@Command(value = "/rtp", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-rtp-command")
@TeaNekoMCCommand(description = "在当前世界的指定范围内随机传送。", usage = "/rtp",
        permission = RtpService.PERMISSION, permissionDescription = "允许使用随机传送。")
public final class RtpCommand {
    private final RtpService service;

    /** @param service 随机传送服务 */
    public RtpCommand(RtpService service) {
        this.service = service;
    }

    /**
     * @param data 指令数据
     * @param extra 多余的参数
     * @return 传送及玩家反馈的完成阶段
     */
    @DefaultCommand
    public CompletionStage<Void> execute(CommandData<FoliaCommandContext> data, List<String> extra) {
        var context = data.getRawData();
        var actor = context.actor();
        if (!extra.isEmpty()) {
            return actor.sendMessage("用法：/rtp");
        }
        var player = actor.player();
        if (player.isEmpty() || context.locationSnapshot() == null) {
            return actor.sendMessage("该指令只能由玩家在世界内执行。");
        }
        return actor.replyAfter(service.randomTeleport(player.get(), context.locationSnapshot()));
    }
}
