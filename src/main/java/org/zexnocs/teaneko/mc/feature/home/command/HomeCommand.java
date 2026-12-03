package org.zexnocs.teaneko.mc.feature.home.command;

import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaKnownPlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;
import org.zexnocs.teaneko.mc.feature.home.HomeService;
import org.zexnocs.teaneko.mc.feature.home.command.completion.HomeNameCompletionProvider;
import org.zexnocs.teaneko.mc.feature.home.utils.HomeCommandUtils;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.CompletionStage;

/**
 * 通过单一 {@code /home} 入口异步管理和传送玩家的家。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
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
        description = "管理并传送到玩家的家。",
        usage = "/home；/home <tp|set|remove|list> [参数]",
        permission = "teaneko.home.use",
        permissionDescription = "允许使用玩家家相关指令。"
)
public final class HomeCommand {
    private static final String PLAYER_USAGE =
            "/home；/home tp [名称]；/home set [名称]；/home remove [名称]；/home list";
    private final HomeService homeService;
    private final FoliaExecutionService executionService;
    private final FoliaCommandUtils commandUtils;

    /**
     * 创建 Home 指令。
     *
     * @param homeService Home 持久化服务
     * @param executionService Folia 执行域服务
     * @param commandUtils 指令错误反馈服务
     */
    public HomeCommand(HomeService homeService, FoliaExecutionService executionService,
                       FoliaCommandUtils commandUtils) {
        this.homeService = homeService;
        this.executionService = executionService;
        this.commandUtils = commandUtils;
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
                    "其他名称的家必须使用 /home tp <名称> 传送。用法：" + PLAYER_USAGE
            );
        }
        return requirePlayer(context)
                .map(player -> teleportExistingHome(
                        context, player, HomeCommandUtils.DEFAULT_HOME_NAME, true
                ))
                .orElseGet(() -> context.actor().sendMessage("该指令只能由玩家执行。"));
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
            return context.actor().sendMessage("用法：/home tp [名称]");
        }
        Optional<String> homeName = validateName(rawHomeName);
        if (homeName.isEmpty()) {
            return invalidNameMessage(context, rawHomeName);
        }
        return requirePlayer(context)
                .map(player -> teleportExistingHome(context, player, homeName.get(), false))
                .orElseGet(() -> context.actor().sendMessage("该指令只能由玩家执行。"));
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
            return context.actor().sendMessage("用法：/home set [名称]");
        }
        Optional<FoliaOnlinePlayerRef> player = requirePlayer(context);
        Optional<String> homeName = validateName(rawHomeName);
        FoliaLocationSnapshot location = context.locationSnapshot();
        if (player.isEmpty()) {
            return context.actor().sendMessage("该指令只能由玩家执行。");
        }
        if (homeName.isEmpty()) {
            return invalidNameMessage(context, rawHomeName);
        }
        if (location == null) {
            return context.actor().sendMessage("当前世界不可用，无法设置家。");
        }
        return homeService.saveHome(
                        player.get().uuid(), homeName.get(), location.worldName(),
                        location.x(), location.y(), location.z(), location.yaw(), location.pitch()
                )
                .thenCompose(result -> context.actor().sendMessage(
                        buildSaveResultMessage(homeName.get(), result)
                ))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "保存玩家家位置失败", exception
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
            return context.actor().sendMessage("用法：/home remove [名称]");
        }
        Optional<FoliaOnlinePlayerRef> player = requirePlayer(context);
        Optional<String> homeName = validateName(rawHomeName);
        if (player.isEmpty()) {
            return context.actor().sendMessage("该指令只能由玩家执行。");
        }
        if (homeName.isEmpty()) {
            return invalidNameMessage(context, rawHomeName);
        }
        return homeService.deleteHome(player.get().uuid(), homeName.get())
                .thenCompose(deleted -> context.actor().sendMessage(
                        deleted
                                ? "已删除家 \"" + homeName.get() + "\"。"
                                : "不存在名为 \"" + homeName.get() + "\" 的家。"
                ))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "删除玩家家位置失败", exception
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
            return context.actor().sendMessage("用法：/home list");
        }
        Optional<FoliaOnlinePlayerRef> player = requirePlayer(context);
        if (player.isEmpty()) {
            return context.actor().sendMessage("该指令只能由玩家执行。");
        }
        return homeService.findAllHomes(player.get().uuid())
                .thenCompose(homes -> {
                    if (homes.isEmpty()) {
                        return context.actor().sendMessage(
                                "你还没有设置家，请先使用 /home set [名称]。"
                        );
                    }
                    return homeService.getHomeLimit(player.get().uuid())
                            .thenCompose(limit -> context.actor().sendMessage(
                                    buildHomeList(homes, limit)
                            ));
                })
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "查询玩家家列表失败", exception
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
            permissionDescription = "允许修改玩家家数量上限。",
            permissionDefault = TeaNekoMCCommand.PermissionDefault.OP
    )
    public CompletionStage<Void> setHomeNumber(
            CommandData<FoliaCommandContext> commandData,
            FoliaKnownPlayerRef targetPlayer,
            @CommandComplete({"0", "1", "3", "5", "10"}) int maxHomes,
            List<String> remainingArgs) {
        FoliaCommandContext context = commandData.getRawData();
        if (!remainingArgs.isEmpty()) {
            return context.actor().sendMessage("用法：/home set-num <玩家名或 UUID> <数量>");
        }
        if (maxHomes < 0) {
            return context.actor().sendMessage("家数量必须是大于或等于零的整数。");
        }
        return homeService.setHomeLimit(targetPlayer.uuid(), maxHomes)
                .thenCompose(ignored -> context.actor().sendMessage(
                        "已将 " + targetPlayer.name() + " 的家数量上限设置为 " + maxHomes
                                + "；已有的超额家不会被删除。"
                ))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "修改玩家家数量上限失败", exception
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
                                        ? "不存在默认家 \"home\"。用法：" + PLAYER_USAGE
                                        : "不存在名为 \"" + homeName + "\" 的家。"
                        )))
                .exceptionallyCompose(exception -> commandUtils.reportFailure(
                        context, "查询玩家家位置失败", exception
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
                                ? "已传送到家 \"" + home.homeName() + "\"。"
                                : "传送未完成，请确认当前位置允许传送。"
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
                        ? "家名称不能为空。"
                        : "家名称不能超过 " + HomeCommandUtils.MAX_HOME_NAME_LENGTH + " 个字符。"
        );
    }

    private String buildSaveResultMessage(String homeName, HomeService.SaveResult result) {
        return switch (result.status()) {
            case CREATED -> "已设置家 \"" + homeName + "\"。";
            case UPDATED -> "已更新家 \"" + homeName + "\"。";
            case LIMIT_REACHED -> "你最多只能设置 " + result.maxHomes()
                    + " 个家；更新已有家不受此限制。";
        };
    }

    private String buildHomeList(List<HomeService.HomeSnapshot> homes, int limit) {
        StringBuilder message = new StringBuilder("你的家（")
                .append(homes.size()).append('/').append(limit).append("）：");
        for (HomeService.HomeSnapshot home : homes) {
            message.append("\n- ").append(home.homeName()).append("：")
                    .append(home.worldName()).append(" (")
                    .append(formatCoordinate(home.x())).append(", ")
                    .append(formatCoordinate(home.y())).append(", ")
                    .append(formatCoordinate(home.z())).append(')');
        }
        return message.toString();
    }

    private String formatCoordinate(double coordinate) {
        return String.format(Locale.ROOT, "%.2f", coordinate).replaceAll("\\.?0+$", "");
    }
}
