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
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
@Command(value = "/tpa", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-tpa-command")
@TeaNekoMCCommand(description = "申请前往在线玩家身边，或邀请对方传送过来。",
        usage = "/tpa <在线玩家>、/tpa here <在线玩家>，收到请求后点击接受或拒绝",
        permission = TpaService.PERMISSION, permissionDescription = "允许发起和处理玩家传送请求。")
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
            return actor.sendMessage(here ? "用法：/tpa here <在线玩家>" : "用法：/tpa <在线玩家>");
        }
        var sender = actor.player();
        if (sender.isEmpty()) {
            return actor.sendMessage("该指令只能由玩家执行。");
        }
        if (!context.visibleOnlinePlayerNames().contains(receiver.name())) {
            return actor.sendMessage("找不到该在线玩家。");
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
            return actor.sendMessage("该指令只能由玩家执行。");
        }
        boolean accept = "accept".equalsIgnoreCase(context.args()[0]);
        if (extra.isEmpty()) {
            return actor.replyAfter(service.respond(receiver.get(), accept));
        }
        if (extra.size() != 1) {
            return actor.sendMessage("传送请求参数无效，请点击请求消息中的按钮。");
        }
        UUID requestId;
        try {
            requestId = UUID.fromString(extra.getFirst());
        } catch (IllegalArgumentException invalid) {
            return actor.sendMessage("传送请求标识无效，请点击请求消息中的按钮。");
        }
        return actor.replyAfter(service.respond(receiver.get(), accept, requestId));
    }
}
