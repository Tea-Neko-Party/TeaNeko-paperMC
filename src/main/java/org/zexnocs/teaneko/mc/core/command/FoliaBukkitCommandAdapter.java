package org.zexnocs.teaneko.mc.core.command;

import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandText;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.command.interfaces.IFoliaCommandDispatcher;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService.FoliaSenderReply;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/**
 * 将 Bukkit 指令回调转换为不携带 Bukkit 活对象的 Folia 指令上下文。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
public final class FoliaBukkitCommandAdapter implements CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final IFoliaCommandDispatcher dispatcher;
    private final org.zexnocs.teaneko.core.command.api.Command coreMetadata;
    private final TeaNekoMCCommand minecraftMetadata;
    private final FoliaCommandText display;
    private final Map<String, String> coreNamesByBukkitName;
    private final Map<String, TeaNekoMCSubCommand> minecraftSubCommands;
    private final IFoliaCommandCompletionService completionService;
    private final CommandMapData commandMapData;
    private final FoliaExecutionService executionService;
    private final FoliaPlayerDirectory playerDirectory;

    /**
     * 创建 Bukkit 回调到 Folia 安全指令上下文的适配器。
     *
     * @param plugin 当前 Folia 插件
     * @param dispatcher 本次绑定的指令分发入口
     * @param coreMetadata Core 指令元数据
     * @param minecraftMetadata Minecraft 指令元数据
     * @param display 本次绑定预先解析的文案
     * @param minecraftSubCommands 子指令权限元数据
     * @param completionService 自动补全服务
     * @param commandMapData Core 指令映射
     * @param executionService Folia 执行域服务
     * @param playerDirectory 玩家安全引用目录
     */
    public FoliaBukkitCommandAdapter(
            JavaPlugin plugin,
            IFoliaCommandDispatcher dispatcher,
            org.zexnocs.teaneko.core.command.api.Command coreMetadata,
            TeaNekoMCCommand minecraftMetadata,
            FoliaCommandText display,
            Map<String, TeaNekoMCSubCommand> minecraftSubCommands,
            IFoliaCommandCompletionService completionService,
            CommandMapData commandMapData,
            FoliaExecutionService executionService,
            FoliaPlayerDirectory playerDirectory) {
        this.plugin = plugin;
        this.dispatcher = dispatcher;
        this.coreMetadata = coreMetadata;
        this.minecraftMetadata = minecraftMetadata;
        this.display = display;
        this.minecraftSubCommands = minecraftSubCommands;
        this.completionService = completionService;
        this.commandMapData = commandMapData;
        this.executionService = executionService;
        this.playerDirectory = playerDirectory;
        this.coreNamesByBukkitName = buildCommandNameMap(coreMetadata.value());
    }

    /**
     * 在发送者所属执行域捕获快照，并启动全异步 Core 指令链。
     *
     * @param sender Bukkit 指令发送者
     * @param command Bukkit 指令对象
     * @param label Bukkit 指令标签
     * @param args Bukkit 指令参数
     * @return 已接管该指令时返回真
     */
    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String @NotNull [] args) {
        if (!dispatcher.isActive()) {
            return false;
        }
        var reply = sender instanceof Player ? null : executionService.openSenderReply(sender);
        try {
            var context = createContext(sender, label, args, reply);
            CompletionStage<Void> result;
            if (!context.hasPermission(minecraftMetadata.permission()) || !hasSubCommandPermission(context, args)) {
                result = context.reply("command.denied");
            } else {
                result = dispatcher.dispatch(context).exceptionallyCompose(exception -> {
                    if (!dispatcher.isActive()) {
                        return CompletableFuture.completedStage(null);
                    }
                    plugin.getLogger().log(Level.SEVERE, "异步执行指令失败：/" + label,
                            TaskFuture.unwrapException(exception));
                    return context.reply("command.failed");
                });
            }
            if (reply != null) {
                result.whenComplete((ignored, failure) -> reply.close());
            }
            return true;
        } catch (RuntimeException | Error failure) {
            if (reply != null) {
                reply.close();
            }
            throw failure;
        }
    }

    /**
     * 在当前发送者执行域使用预先编译的不可变元数据生成补全。
     *
     * @param sender Bukkit 指令发送者
     * @param command Bukkit 指令对象
     * @param alias Bukkit 指令别名
     * @param args Bukkit 指令参数
     * @return {@link List }<{@link String }>
     */
    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender,
                                                @NotNull Command command,
                                                @NotNull String alias,
                                                @NotNull String @NotNull [] args) {
        if (!dispatcher.isActive()) {
            return List.of();
        }
        try (var reply = sender instanceof Player ? null : executionService.openSenderReply(sender)) {
            return completionService.complete(createContext(sender, alias, args, reply), commandMapData);
        }
    }

    /**
     * 检查当前发送者是否拥有子指令权限。
     *
     * @param context 当前指令上下文
     * @param args 当前指令参数
     * @return boolean
     */
    private boolean hasSubCommandPermission(FoliaCommandContext context, String[] args) {
        if (args.length == 0) {
            return true;
        }
        TeaNekoMCSubCommand metadata = minecraftSubCommands.get(
                args[0].toLowerCase(Locale.ROOT)
        );
        return metadata == null || context.hasPermission(metadata.permission());
    }

    /**
     * 构造 {@link FoliaCommandContext }，在当前发送者所属执行域捕获快照，并生成不可变的指令上下文。
     *
     * @param sender Bukkit 指令发送者
     * @param label Bukkit 指令标签
     * @param args Bukkit 指令参数
     * @param reply 非玩家发送者在当前回调或指令期间的回复句柄
     * @return {@link FoliaCommandContext }
     */
    private FoliaCommandContext createContext(CommandSender sender, String label, String[] args,
                                              @Nullable FoliaSenderReply reply) {
        String normalizedLabel = FoliaCommandUtils.normalizeCommandName(label);
        String coreName = coreNamesByBukkitName.getOrDefault(
                normalizedLabel, coreMetadata.value()[0]
        );
        if (sender instanceof Player player && !Bukkit.isOwnedByCurrentRegion(player)) {
            throw new IllegalStateException("玩家指令回调不在玩家所属 Folia 区域。");
        }
        Set<String> permissions = capturePermissions(sender);
        FoliaLocationSnapshot location = null;
        FoliaCommandActor actor;
        List<String> visibleOnlineNames;
        List<String> onlineNames = playerDirectory.onlinePlayerNames();
        if (sender instanceof Player player) {
            FoliaOnlinePlayerRef reference = playerDirectory.referenceOf(player);
            location = FoliaLocationSnapshot.capture(player.getLocation());
            visibleOnlineNames = playerDirectory.visibleOnlinePlayerNames(player);
            actor = new FoliaCommandActor(
                    reference.uuid(), reference.name(), FoliaCommandActor.ActorType.PLAYER,
                    reference,
                    message -> executionService.runForPlayer(
                            reference, target -> target.sendMessage(message)
                    )
            );
        } else {
            visibleOnlineNames = onlineNames;
            FoliaCommandActor.ActorType type = sender instanceof ConsoleCommandSender
                    ? FoliaCommandActor.ActorType.CONSOLE
                    : FoliaCommandActor.ActorType.OTHER;
            actor = new FoliaCommandActor(
                    null, sender.getName(), type, null,
                    Objects.requireNonNull(reply)::sendMessage
            );
        }
        return new FoliaCommandContext(
                actor,
                location,
                coreName,
                normalizedLabel,
                args,
                coreMetadata,
                minecraftMetadata,
                "mc@" + plugin.getServer().getName(),
                resolvePermission(sender),
                permissions,
                visibleOnlineNames,
                onlineNames,
                plugin.getPluginMeta().getVersion(),
                display
        );
    }

    /**
     * 捕捉当前发送者拥有的指令权限，并返回不可变集合。
     *
     * @param sender Bukkit 指令发送者
     * @return {@link Set }<{@link String }>
     */
    private Set<String> capturePermissions(CommandSender sender) {
        Set<String> granted = new HashSet<>();
        // 如果拥有本指令权限，则添加到集合中
        if (!minecraftMetadata.permission().isBlank()
                && sender.hasPermission(minecraftMetadata.permission())) {
            granted.add(minecraftMetadata.permission());
        }
        // 如果拥有子指令权限，则添加到集合中
        for (TeaNekoMCSubCommand metadata : minecraftSubCommands.values()) {
            if (!metadata.permission().isBlank() && sender.hasPermission(metadata.permission())) {
                granted.add(metadata.permission());
            }
        }
        return Set.copyOf(granted);
    }

    /**
     * 解析当前发送者的 Core 权限等级，控制指令执行链的权限分支。
     *
     * @param sender Bukkit 指令发送者
     * @return {@link CommandPermission }
     */
    private CommandPermission resolvePermission(CommandSender sender) {
        if (sender instanceof ConsoleCommandSender) {
            return CommandPermission.DEFAULT;
        }
        if (!minecraftMetadata.permission().isBlank()
                && sender.hasPermission(minecraftMetadata.permission())) {
            return CommandPermission.DEFAULT;
        }
        return sender.isOp() ? CommandPermission.ADMIN : CommandPermission.MEMBER;
    }

    /**
     * 构建 Bukkit 指令名到 Core 指令名的映射表，并返回不可变 Map。
     *
     * @param coreNames Core 指令名数组
     * @return {@link Map }<{@link String }, {@link String }>
     */
    private Map<String, String> buildCommandNameMap(String[] coreNames) {
        Map<String, String> names = new LinkedHashMap<>();
        for (String coreName : coreNames) {
            names.put(FoliaCommandUtils.normalizeCommandName(coreName), coreName);
        }
        return Map.copyOf(names);
    }
}
