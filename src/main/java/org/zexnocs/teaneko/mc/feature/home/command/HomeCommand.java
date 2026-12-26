package org.zexnocs.teaneko.mc.feature.home.command;

import org.springframework.beans.factory.annotation.Value;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaKnownPlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;
import org.zexnocs.teaneko.mc.feature.home.HomeService;
import org.zexnocs.teaneko.mc.feature.home.command.completion.HomeNameCompletionProvider;
import org.zexnocs.teaneko.mc.feature.home.utils.HomeCommandUtils;

import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

/**
 * 通过单一 {@code /home} 入口异步管理和传送玩家的家。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 * @see HomeService
 */
@Command(
        value = "/home",
        permission = CommandPermission.ALL,
        scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class,
        taskNamespace = "mc-home-command"
)
@TeaNekoMCCommand(
        description = "i18n:commands:command.home.description",
        usage = "i18n:commands:command.home.usage",
        permission = HomeService.PERMISSION,
        permissionDescription = "i18n:commands:command.home.permission"
)
public final class HomeCommand {
    private final HomeService homeService;
    private final FoliaExecutionService executionService;
    private final FoliaCommandUtils commandUtils;
    private final FoliaMessages messages;

    /**
     * 创建 Home 指令。
     *
     * @param homeService Home 持久化服务
     * @param executionService Folia 执行域服务
     * @param commandUtils 指令错误反馈服务
     * @param dataDirectory 插件数据目录，用于启动时加载文案覆盖
     */
    public HomeCommand(HomeService homeService, FoliaExecutionService executionService,
                       FoliaCommandUtils commandUtils, @Value("${teaneko.mc.data-directory}") String dataDirectory) {
        this.homeService = homeService;
        this.executionService = executionService;
        this.commandUtils = commandUtils;
        this.messages = FoliaMessages.load(Path.of(dataDirectory), "home");
    }

    /**
     * 尝试传送到固定名称 {@code home}，额外参数不会被解释为 Home 名称。
     *
     * @param commandData Folia 指令数据
     * @param unmatchedArgs 未匹配的额外参数
     * @return 指令完成阶段
     */
    @DefaultCommand
    public CompletionStage<Void> teleportDefaultHome(
            CommandData<FoliaCommandContext> commandData,
            List<String> unmatchedArgs) {
        FoliaCommandContext context = commandData.getRawData();
        if (!unmatchedArgs.isEmpty()) {
            return context.actor().sendMessage(
                    messages.format("home.named", Map.of("usage", messages.text("home.usage")))
            );
        }
        return requirePlayer(context)
                .map(player -> teleportExistingHome(
                        context, player, HomeCommandUtils.DEFAULT_HOME_NAME, true
                ))
                .orElseGet(() -> context.reply("command.player_only"));
    }

    /**
     * 传送到指定 Home，名称省略时使用 {@code home}。
     *
     * @param commandData Folia 指令数据
     * @param rawHomeName 原始 Home 名称
     * @param remainingArgs 未消费参数
     * @return 指令完成阶段
     */
    @SubCommand("tp")
    public CompletionStage<Void> teleportHome(
            CommandData<FoliaCommandContext> commandData,
            @CommandComplete(providers = HomeNameCompletionProvider.class)
            @DefaultValue(HomeCommandUtils.DEFAULT_HOME_NAME) String rawHomeName,
            List<String> remainingArgs) {
        FoliaCommandContext context = commandData.getRawData();
        if (!remainingArgs.isEmpty()) {
            return context.actor().sendMessage(messages.text("home.tp.usage"));
        }
        Optional<String> homeName = validateName(rawHomeName);
        if (homeName.isEmpty()) {
            return invalidNameMessage(context, rawHomeName);
        }
        return requirePlayer(context)
                .map(player -> teleportExistingHome(context, player, homeName.get(), false))
                .orElseGet(() -> context.reply("command.player_only"));
    }

    /**
     * 使用指令入口捕获的位置快照创建或更新 Home。
     *
     * @param commandData Folia 指令数据
     * @param rawHomeName 原始 Home 名称
     * @param remainingArgs 未消费参数
     * @return 指令完成阶段
     */
    @SubCommand("set")
    public CompletionStage<Void> setHome(
            CommandData<FoliaCommandContext> commandData,
            @CommandComplete(providers = HomeNameCompletionProvider.class)
            @DefaultValue(HomeCommandUtils.DEFAULT_HOME_NAME) String rawHomeName,
            List<String> remainingArgs) {
        FoliaCommandContext context = commandData.getRawData();
        if (!remainingArgs.isEmpty()) {
            return context.actor().sendMessage(messages.text("home.set.usage"));
        }
        Optional<FoliaOnlinePlayerRef> player = requirePlayer(context);
        Optional<String> homeName = validateName(rawHomeName);
        FoliaLocationSnapshot location = context.locationSnapshot();
        if (player.isEmpty()) {
            return context.reply("command.player_only");
        }
        if (homeName.isEmpty()) {
            return invalidNameMessage(context, rawHomeName);
        }
        if (location == null) {
            return context.actor().sendMessage(messages.text("home.world_unavailable"));
        }
        return homeService.saveHome(
                        player.get().uuid(), homeName.get(), location.worldName(),
                        location.x(), location.y(), location.z(), location.yaw(), location.pitch()
                )
                .thenCompose(result -> context.actor().sendMessage(
                        buildSaveResultMessage(homeName.get(), result)
                ))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "保存玩家家位置失败", messages.text("home.error.save"), exception
                ));
    }

    /**
     * 删除指定 Home，名称省略时删除 {@code home}。
     *
     * @param commandData Folia 指令数据
     * @param rawHomeName 原始 Home 名称
     * @param remainingArgs 未消费参数
     * @return 指令完成阶段
     */
    @SubCommand("remove")
    public CompletionStage<Void> removeHome(
            CommandData<FoliaCommandContext> commandData,
            @CommandComplete(providers = HomeNameCompletionProvider.class)
            @DefaultValue(HomeCommandUtils.DEFAULT_HOME_NAME) String rawHomeName,
            List<String> remainingArgs) {
        FoliaCommandContext context = commandData.getRawData();
        if (!remainingArgs.isEmpty()) {
            return context.actor().sendMessage(messages.text("home.remove.usage"));
        }
        Optional<FoliaOnlinePlayerRef> player = requirePlayer(context);
        Optional<String> homeName = validateName(rawHomeName);
        if (player.isEmpty()) {
            return context.reply("command.player_only");
        }
        if (homeName.isEmpty()) {
            return invalidNameMessage(context, rawHomeName);
        }
        return homeService.deleteHome(player.get().uuid(), homeName.get())
                .thenCompose(deleted -> context.actor().sendMessage(
                        messages.format(deleted ? "home.removed" : "home.missing", Map.of("name", homeName.get()))
                ))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "删除玩家家位置失败", messages.text("home.error.remove"), exception
                ));
    }

    /**
     * 显示当前玩家的全部 Home 与数量上限。
     *
     * @param commandData Folia 指令数据
     * @param remainingArgs 未消费参数
     * @return 指令完成阶段
     */
    @SubCommand("list")
    public CompletionStage<Void> listHomes(
            CommandData<FoliaCommandContext> commandData,
            List<String> remainingArgs) {
        FoliaCommandContext context = commandData.getRawData();
        if (!remainingArgs.isEmpty()) {
            return context.actor().sendMessage(messages.text("home.list.usage"));
        }
        Optional<FoliaOnlinePlayerRef> player = requirePlayer(context);
        if (player.isEmpty()) {
            return context.reply("command.player_only");
        }
        return homeService.findAllHomes(player.get().uuid())
                .thenCompose(homes -> {
                    if (homes.isEmpty()) {
                        return context.actor().sendMessage(
                                messages.text("home.list.empty")
                        );
                    }
                    return homeService.getHomeLimit(player.get().uuid())
                            .thenCompose(limit -> context.actor().sendMessage(
                                    buildHomeList(homes, limit)
                            ));
                })
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "查询玩家家列表失败", messages.text("home.error.list"), exception
                ));
    }

    /**
     * 修改历史玩家的 Home 数量上限，不删除已经存在的超额 Home。
     *
     * @param commandData Folia 指令数据
     * @param targetPlayer 目标历史玩家安全引用
     * @param maxHomes 新数量上限
     * @param remainingArgs 未消费参数
     * @return 指令完成阶段
     */
    @SubCommand(value = "set-num", permission = CommandPermission.ADMIN)
    @TeaNekoMCSubCommand(
            permission = "teaneko.home.admin",
            permissionDescription = "i18n:commands:command.home.admin.permission",
            permissionDefault = TeaNekoMCCommand.PermissionDefault.OP
    )
    public CompletionStage<Void> setHomeNumber(
            CommandData<FoliaCommandContext> commandData,
            FoliaKnownPlayerRef targetPlayer,
            @CommandComplete({"0", "1", "3", "5", "10"}) int maxHomes,
            List<String> remainingArgs) {
        FoliaCommandContext context = commandData.getRawData();
        if (!remainingArgs.isEmpty()) {
            return context.actor().sendMessage(messages.text("home.limit.usage"));
        }
        if (maxHomes < 0) {
            return context.actor().sendMessage(messages.text("home.limit.invalid"));
        }
        return homeService.setHomeLimit(targetPlayer.uuid(), maxHomes)
                .thenCompose(ignored -> context.actor().sendMessage(
                        messages.format("home.limit.changed", Map.of("player", targetPlayer.name(), "limit", maxHomes))
                ))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "修改玩家家数量上限失败", messages.text("home.error.limit"), exception
                ));
    }

    private CompletionStage<Void> teleportExistingHome(
            FoliaCommandContext context,
            FoliaOnlinePlayerRef player,
            String homeName,
            boolean explainDefaultHomeMissing) {
        return homeService.findHome(player.uuid(), homeName)
                .thenCompose(home -> home
                        .map(snapshot -> teleport(context, player, snapshot))
                        .orElseGet(() -> context.actor().sendMessage(
                                explainDefaultHomeMissing
                                        ? messages.format("home.default_missing", Map.of(
                                                "name", homeName, "usage", messages.text("home.usage")))
                                        : messages.format("home.missing", Map.of("name", homeName))
                        )))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "查询玩家家位置失败", messages.text("home.error.lookup"), exception
                ));
    }

    private CompletionStage<Void> teleport(
            FoliaCommandContext context,
            FoliaOnlinePlayerRef player,
            HomeService.HomeSnapshot home) {
        FoliaLocationSnapshot destination = new FoliaLocationSnapshot(
                home.worldName(), home.x(), home.y(), home.z(), home.yaw(), home.pitch()
        );
        return executionService.teleportPlayer(player, destination)
                .thenCompose(success -> context.actor().sendMessage(
                        Boolean.TRUE.equals(success)
                                ? messages.format("home.teleported", Map.of("name", home.homeName()))
                                : messages.text("home.teleport_failed")
                ));
    }

    private Optional<FoliaOnlinePlayerRef> requirePlayer(FoliaCommandContext context) {
        return context.actor().player();
    }

    private Optional<String> validateName(String rawName) {
        return HomeCommandUtils.normalizeAndValidate(rawName);
    }

    private CompletionStage<Void> invalidNameMessage(
            FoliaCommandContext context, String rawName) {
        String normalized = HomeCommandUtils.normalizeHomeName(rawName);
        return context.actor().sendMessage(
                normalized.isBlank()
                        ? messages.text("home.name.empty")
                        : messages.format("home.name.too_long", Map.of("limit", HomeCommandUtils.MAX_HOME_NAME_LENGTH))
        );
    }

    private String buildSaveResultMessage(String homeName, HomeService.SaveResult result) {
        return switch (result.status()) {
            case CREATED -> messages.format("home.created", Map.of("name", homeName));
            case UPDATED -> messages.format("home.updated", Map.of("name", homeName));
            case LIMIT_REACHED -> messages.format("home.limit.reached", Map.of("limit", result.maxHomes()));
        };
    }

    private String buildHomeList(List<HomeService.HomeSnapshot> homes, int limit) {
        var message = new StringBuilder(messages.format("home.list.header",
                Map.of("count", homes.size(), "limit", limit)));
        for (var home : homes) {
            message.append('\n').append(messages.format("home.list.entry", Map.of(
                    "name", home.homeName(), "world", home.worldName(), "x", formatCoordinate(home.x()),
                    "y", formatCoordinate(home.y()), "z", formatCoordinate(home.z()))));
        }
        return message.toString();
    }

    private String formatCoordinate(double coordinate) {
        return String.format(Locale.ROOT, "%.2f", coordinate).replaceAll("\\.?0+$", "");
    }
}
