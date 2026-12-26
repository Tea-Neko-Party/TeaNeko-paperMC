package org.zexnocs.teaneko.mc.feature.tpa.command;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.tpa.TpaService;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionStage;

/**
 * 玩家传送请求的指令入口，使用平台在线玩家参数解析与可见名称补全。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@Command(value = "/tpa", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-tpa-command")
@TeaNekoMCCommand(description = "i18n:commands:command.tpa.description",
        usage = "i18n:commands:command.tpa.usage",
        permission = TpaService.PERMISSION,
        permissionDescription = "i18n:commands:command.tpa.permission")
public final class TpaCommand {
    private final TpaService service;

    /** @param service 玩家传送请求服务 */
    public TpaCommand(TpaService service) {
        this.service = service;
    }

    /**
     * 申请前往对方身边。
     *
     * @param data 指令数据
     * @param receiver 接收请求的在线玩家
     * @param extra 多余的参数
     * @return 请求和反馈阶段
     */
    @DefaultCommand
    public CompletionStage<Void> request(CommandData<FoliaCommandContext> data,
                                         FoliaOnlinePlayerRef receiver, List<String> extra) {
        return send(data.getRawData(), receiver, extra, false);
    }

    /**
     * 邀请对方传送到自己身边。
     *
     * @param data 指令数据
     * @param receiver 接收邀请的在线玩家
     * @param extra 多余的参数
     * @return 邀请和反馈阶段
     */
    @SubCommand("here")
    public CompletionStage<Void> here(CommandData<FoliaCommandContext> data,
                                      FoliaOnlinePlayerRef receiver, List<String> extra) {
        return send(data.getRawData(), receiver, extra, true);
    }

    /** 手输名称或 UUID 时也遵循补全所使用的可见范围。 */
    private CompletionStage<Void> send(FoliaCommandContext context, FoliaOnlinePlayerRef receiver,
                                        List<String> extra, boolean here) {
        var actor = context.actor();
        if (!extra.isEmpty()) {
            return context.reply(here ? "command.tpa.here.usage" : "command.tpa.request.usage");
        }
        var sender = actor.player();
        if (sender.isEmpty()) {
            return context.reply("command.player_only");
        }
        if (!context.visibleOnlinePlayerNames().contains(receiver.name())) {
            return context.reply("command.tpa.not_found");
        }
        return actor.replyAfter(service.request(sender.get(), receiver, here));
    }

    /**
     * 聊天按钮携带请求标识，保留无参数的接受与拒绝指令。
     *
     * @param data 指令数据
     * @param extra 按钮附带的单次请求标识
     * @return 请求处理和反馈阶段
     */
    @SubCommand({"accept", "deny"})
    public CompletionStage<Void> respond(CommandData<FoliaCommandContext> data, List<String> extra) {
        var context = data.getRawData();
        var actor = context.actor();
        var receiver = actor.player();
        if (receiver.isEmpty()) {
            return context.reply("command.player_only");
        }
        boolean accept = "accept".equalsIgnoreCase(context.args()[0]);
        if (extra.isEmpty()) {
            return actor.replyAfter(service.respond(receiver.get(), accept));
        }
        if (extra.size() != 1) {
            return context.reply("command.tpa.invalid_arguments");
        }
        UUID requestId;
        try {
            requestId = UUID.fromString(extra.getFirst());
        } catch (IllegalArgumentException invalid) {
            return context.reply("command.tpa.invalid_id");
        }
        return actor.replyAfter(service.respond(receiver.get(), accept, requestId));
    }
}
