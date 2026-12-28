package org.zexnocs.teaneko.mc.feature.npc.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.DefaultValue;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.npc.FoliaNpcFailure;
import org.zexnocs.teaneko.mc.core.npc.FoliaNpcService;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcRecord;
import org.zexnocs.teaneko.mc.core.npc.api.FoliaNpcStatus;
import org.zexnocs.teaneko.mc.feature.npc.command.completion.NpcCompletionProvider;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;

/**
 * 仅供游戏内管理员操作的角色目录。存档成功与真身是否到场分别显示，
 * 删除链接由本次连接的确认码构造，外置语言无权指定执行内容。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
@Command(value = "/tnnpc", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-npc-command")
@TeaNekoMCCommand(description = "i18n:commands:command.tnnpc.description",
        usage = "i18n:commands:command.tnnpc.usage", permission = FoliaNpcService.ADMIN,
        permissionDescription = "i18n:commands:command.tnnpc.permission",
        permissionDefault = TeaNekoMCCommand.PermissionDefault.OP)
public final class NpcCommand {
    private static final int PAGE_SIZE = 8;
    private final FoliaNpcService npcs;
    private final FoliaExecutionService execution;

    /**
     * @param npcs 角色目录与实例操作
     * @param execution 原管理员连接的实体执行域
     */
    public NpcCommand(FoliaNpcService npcs, FoliaExecutionService execution) {
        this.npcs = npcs;
        this.execution = execution;
    }

    /** @return 管理员帮助消息的送达阶段 */
    @DefaultCommand
    public CompletionStage<Void> help(CommandData<FoliaCommandContext> data, List<String> extra) {
        return execute(data, extra, (operator, text) -> data.getRawData().actor().sendMessage(String.join("\n",
                text.text("npc.help.create"), text.text("npc.help.inspect"),
                text.text("npc.help.change"), text.text("npc.help.remove"))));
    }

    /**
     * @param name 唯一短名
     * @param type 声明键
     * @return 创建和反馈完成阶段
     */
    @SubCommand("create")
    public CompletionStage<Void> create(CommandData<FoliaCommandContext> data, String name,
                                         @CommandComplete(providers = NpcCompletionProvider.class) String type,
                                         List<String> extra) {
        return execute(data, extra, (operator, text) -> {
            var key = name.toLowerCase(Locale.ROOT);
            return npcs.create(operator, key, type).thenCompose(ignored -> data.getRawData().actor()
                    .sendMessage(text.format("npc.created", Map.of("name", key))));
        });
    }

    /**
     * @param page 从一开始的页码
     * @return 目录快照的当前页
     */
    @SubCommand("list")
    public CompletionStage<Void> list(CommandData<FoliaCommandContext> data, @DefaultValue("1") int page,
                                      List<String> extra) {
        return execute(data, extra, (operator, text) -> {
            var sender = data.getRawData().actor();
            var rows = npcs.list();
            if (rows.isEmpty()) {
                return sender.sendMessage(text.text("npc.empty"));
            }
            int pages = Math.ceilDiv(rows.size(), PAGE_SIZE);
            if (page < 1 || page > pages) {
                return sender.sendMessage(text.format("npc.page", Map.of("pages", pages)));
            }
            var lines = new ArrayList<String>();
            lines.add(text.format("npc.list", Map.of("page", page, "pages", pages, "count", rows.size())));
            int from = (page - 1) * PAGE_SIZE;
            for (var row : rows.subList(from, Math.min(from + PAGE_SIZE, rows.size()))) {
                lines.add(text.format("npc.entry", Map.of("name", row.record().name(),
                        "type", row.record().type(), "state", state(text, row))));
            }
            return sender.sendMessage(String.join("\n", lines));
        });
    }

    /**
     * @param name 管理短名
     * @return 持久意图和当前实际状态的反馈阶段
     */
    @SubCommand("info")
    public CompletionStage<Void> info(CommandData<FoliaCommandContext> data,
                                      @CommandComplete(providers = NpcCompletionProvider.class) String name,
                                      List<String> extra) {
        return execute(data, extra, (operator, text) -> {
            var info = npcs.info(name.toLowerCase(Locale.ROOT));
            var row = info.record();
            var none = text.text("npc.none");
            return data.getRawData().actor().sendMessage(String.join("\n",
                    text.format("npc.identity", Map.of("name", row.name(), "id", row.id(), "revision", row.revision())),
                    text.format("npc.appearance", Map.of("type", row.type(), "look", lookName(text, row.look()),
                            "enabled", text.text(row.enabled() ? "npc.enabled" : "npc.disabled"))),
                    text.format("npc.anchor", Map.of("position", position(text, row.anchor()))),
                    text.format("npc.current", Map.of("position", info.current() == null
                            ? none : position(text, info.current()))),
                    text.format("npc.motion", Map.of("mode", text.text("npc.mode." + row.mode().name()
                                    .toLowerCase(Locale.ROOT)), "owner", row.owner() == null ? none : row.owner(),
                            "state", state(text, info)))));
        });
    }

    /**
     * @param name 管理短名
     * @param preference 玩家人形或同源模型
     * @return 外观偏好存档和反馈阶段
     */
    @SubCommand("look")
    public CompletionStage<Void> look(CommandData<FoliaCommandContext> data,
                                      @CommandComplete(providers = NpcCompletionProvider.class) String name,
                                      @CommandComplete({"player", "model"}) String preference, List<String> extra) {
        return execute(data, extra, (operator, text) -> {
            var key = name.toLowerCase(Locale.ROOT);
            var look = switch (preference.toLowerCase(Locale.ROOT)) {
                case "player" -> FoliaNpcRecord.Look.PLAYER;
                case "model" -> FoliaNpcRecord.Look.MODEL;
                default -> null;
            };
            if (look == null) {
                return data.getRawData().sendUsage();
            }
            return npcs.look(operator, key, look).thenCompose(ignored -> data.getRawData().actor()
                    .sendMessage(text.format("npc.look", Map.of("name", key, "look", lookName(text, look)))));
        });
    }

    /**
     * @param name 管理短名
     * @param owner 由在线玩家解析器绑定的当前登录
     * @return 主人和跟随意图的保存及反馈阶段
     */
    @SubCommand("follow")
    public CompletionStage<Void> follow(CommandData<FoliaCommandContext> data,
                                        @CommandComplete(providers = NpcCompletionProvider.class) String name,
                                        FoliaOnlinePlayerRef owner, List<String> extra) {
        return execute(data, extra, (operator, text) -> {
            var key = name.toLowerCase(Locale.ROOT);
            return npcs.follow(operator, key, owner).thenCompose(ignored -> data.getRawData().actor()
                    .sendMessage(text.format("npc.follow", Map.of("name", key, "player", owner.name()))));
        });
    }

    /**
     * @param name 管理短名
     * @return 实际停步、重设锚点与反馈阶段
     */
    @SubCommand("stay")
    public CompletionStage<Void> stay(CommandData<FoliaCommandContext> data,
                                      @CommandComplete(providers = NpcCompletionProvider.class) String name,
                                      List<String> extra) {
        return execute(data, extra, (operator, text) -> {
            var key = name.toLowerCase(Locale.ROOT);
            return npcs.stay(operator, key).thenCompose(ignored -> data.getRawData().actor()
                    .sendMessage(text.format("npc.stay", Map.of("name", key))));
        });
    }

    /**
     * @param name 管理短名
     * @param code 为空时签发确认卡片，否则使用一次确认
     * @return 卡片发送或实际移除的完成阶段
     */
    @SubCommand("remove")
    public CompletionStage<Void> remove(CommandData<FoliaCommandContext> data,
                                        @CommandComplete(providers = NpcCompletionProvider.class) String name,
                                        @DefaultValue("") String code, List<String> extra) {
        return execute(data, extra, (operator, text) -> {
            var key = name.toLowerCase(Locale.ROOT);
            if (code.isEmpty()) {
                return execution.runForPlayer(operator, player -> {
                    if (!player.hasPermission(FoliaNpcService.ADMIN)) {
                        throw new SecurityException("NPC 管理权限已撤销。");
                    }
                    var issued = npcs.confirmRemoval(operator, key);
                    var prompt = text.format("npc.confirm", Map.of("name", key, "code", issued));
                    player.sendMessage(Component.text(prompt, NamedTextColor.RED)
                            .clickEvent(ClickEvent.runCommand("/tnnpc remove " + key + " " + issued)));
                });
            }
            return npcs.remove(operator, key, code).thenCompose(ignored -> data.getRawData().actor()
                    .sendMessage(text.format("npc.removed", Map.of("name", key))));
        });
    }

    /** 入口和队首分别核验权限。只有确定的可操作拒绝在这里转为玩家反馈。 */
    private CompletionStage<Void> execute(CommandData<FoliaCommandContext> data, List<String> extra,
                                          BiFunction<FoliaOnlinePlayerRef, FoliaMessages, CompletionStage<Void>> action) {
        var context = data.getRawData();
        var operator = context.actor().player().orElse(null);
        if (operator == null) {
            return context.reply("command.player_only");
        }
        if (!extra.isEmpty()) {
            return context.sendUsage();
        }
        var text = npcs.messages();
        return execution.supplyForPlayer(operator, player -> {
            if (!player.hasPermission(FoliaNpcService.ADMIN)) {
                return context.reply("command.denied");
            }
            return action.apply(operator, text);
        }).thenCompose(stage -> stage).exceptionallyCompose(failure -> {
            var cause = TaskFuture.unwrapException(failure);
            if (cause instanceof FoliaNpcFailure refusal) {
                return context.actor().sendMessage(text.format(refusal.key(), refusal.arguments()));
            }
            if (cause instanceof SecurityException) {
                return context.reply("command.denied");
            }
            return CompletableFuture.failedStage(cause);
        });
    }

    private static String state(FoliaMessages text, FoliaNpcStatus status) {
        return text.text("npc.state." + status.state().name().toLowerCase(Locale.ROOT));
    }

    private static String lookName(FoliaMessages text, FoliaNpcRecord.Look look) {
        return text.text("npc.look." + look.name().toLowerCase(Locale.ROOT));
    }

    private static String position(FoliaMessages text, FoliaNpcRecord.Anchor point) {
        return text.format("npc.position", Map.of("world", point.worldId(), "x", Math.round(point.x() * 100) / 100.0,
                "y", Math.round(point.y() * 100) / 100.0, "z", Math.round(point.z() * 100) / 100.0,
                "yaw", Math.round(point.yaw())));
    }
}
