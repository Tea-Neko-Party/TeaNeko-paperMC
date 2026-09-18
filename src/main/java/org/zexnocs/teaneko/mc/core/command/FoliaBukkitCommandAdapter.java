package org.zexnocs.teaneko.mc.core.command;

import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.zexnocs.teaneko.core.command.CommandMapData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.mc.core.*;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.command.interfaces.IFoliaCommandService;
import org.zexnocs.teaneko.mc.utils.FoliaCommandUtils;

import java.util.*;
import java.util.logging.Level;

/**
 * 将 Bukkit 指令回调转换为不携带 Bukkit 活对象的 Folia 指令上下文。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class FoliaBukkitCommandAdapter implements CommandExecutor, TabCompleter {
    private final JavaPlugin plugin;
    private final IFoliaCommandService commandService;
    private final org.zexnocs.teaneko.core.command.api.Command coreMetadata;
    private final TeaNekoMCCommand minecraftMetadata;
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
     * @param commandService Folia 指令服务
     * @param coreMetadata Core 指令元数据
     * @param minecraftMetadata Minecraft 指令元数据
     * @param minecraftSubCommands 子指令权限元数据
     * @param completionService 自动补全服务
     * @param commandMapData Core 指令映射
     * @param executionService Folia 执行域服务
     * @param playerDirectory 玩家安全引用目录
     */
    public FoliaBukkitCommandAdapter(
            JavaPlugin plugin,
            IFoliaCommandService commandService,
            org.zexnocs.teaneko.core.command.api.Command coreMetadata,
            TeaNekoMCCommand minecraftMetadata,
            Map<String, TeaNekoMCSubCommand> minecraftSubCommands,
            IFoliaCommandCompletionService completionService,
            CommandMapData commandMapData,
            FoliaExecutionService executionService,
            FoliaPlayerDirectory playerDirectory) {
        this.plugin = plugin;
        this.commandService = commandService;
        this.coreMetadata = coreMetadata;
        this.minecraftMetadata = minecraftMetadata;
        this.minecraftSubCommands = minecraftSubCommands;
        this.completionService = completionService;
        this.commandMapData = commandMapData;
        this.executionService = executionService;
        this.playerDirectory = playerDirectory;
        this.coreNamesByBukkitName = buildCommandNameMap(coreMetadata.value());
    }

    /**
     * 在发送者所属执行域捕获快照，并启动全异步 Core 指令链。
     */
    @Override
    public boolean onCommand(@NotNull CommandSender sender, @NotNull Command command,
                             @NotNull String label, @NotNull String @NotNull [] args) {
        FoliaCommandContext context = createContext(sender, label, args);
        if (!context.hasPermission(minecraftMetadata.permission())
                || !hasSubCommandPermission(context, args)) {
            context.actor().sendMessage("你没有执行该指令的权限。");
            return true;
        }
        commandService.dispatch(context).whenComplete((ignored, exception) -> {
            if (exception != null) {
                plugin.getLogger().log(Level.SEVERE, "异步执行指令失败：/" + label, exception);
                context.actor().sendMessage("执行指令时发生异常，请稍后重试。");
            }
        });
        return true;
    }

    /**
     * 在当前发送者执行域使用预先编译的不可变元数据生成补全。
     */
    @Override
    public @NotNull List<String> onTabComplete(@NotNull CommandSender sender,
                                                @NotNull Command command,
                                                @NotNull String alias,
                                                @NotNull String @NotNull [] args) {
        return completionService.complete(createContext(sender, alias, args), commandMapData);
    }

    private boolean hasSubCommandPermission(FoliaCommandContext context, String[] args) {
        if (args.length == 0) {
            return true;
        }
        TeaNekoMCSubCommand metadata = minecraftSubCommands.get(
                args[0].toLowerCase(Locale.ROOT)
        );
        return metadata == null || context.hasPermission(metadata.permission());
    }

    private FoliaCommandContext createContext(CommandSender sender, String label, String[] args) {
        String normalizedLabel = FoliaCommandUtils.normalizeCommandName(label);
        String coreName = coreNamesByBukkitName.getOrDefault(
                normalizedLabel, coreMetadata.value()[0]
        );
        Set<String> permissions = capturePermissions(sender);
        FoliaLocationSnapshot location = null;
        FoliaCommandActor actor;
        List<String> visibleOnlineNames;
        List<String> onlineNames = playerDirectory.onlinePlayerNames();
        if (sender instanceof Player player) {
            if (!Bukkit.isOwnedByCurrentRegion(player)) {
                throw new IllegalStateException("玩家指令回调不在玩家所属 Folia 区域。");
            }
            FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(
                    player.getUniqueId(), player.getName()
            );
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
                    message -> executionService.runGlobal(() -> sender.sendMessage(message))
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
                plugin.getPluginMeta().getVersion()
        );
    }

    private Set<String> capturePermissions(CommandSender sender) {
        Set<String> granted = new HashSet<>();
        if (!minecraftMetadata.permission().isBlank()
                && sender.hasPermission(minecraftMetadata.permission())) {
            granted.add(minecraftMetadata.permission());
        }
        for (TeaNekoMCSubCommand metadata : minecraftSubCommands.values()) {
            if (!metadata.permission().isBlank() && sender.hasPermission(metadata.permission())) {
                granted.add(metadata.permission());
            }
        }
        return Set.copyOf(granted);
    }

    private CommandPermission resolvePermission(CommandSender sender) {
        if (sender instanceof ConsoleCommandSender) {
            return CommandPermission.DEBUG;
        }
        if (!minecraftMetadata.permission().isBlank()
                && sender.hasPermission(minecraftMetadata.permission())) {
            return CommandPermission.DEBUG;
        }
        return sender.isOp() ? CommandPermission.ADMIN : CommandPermission.MEMBER;
    }

    private Map<String, String> buildCommandNameMap(String[] coreNames) {
        Map<String, String> names = new LinkedHashMap<>();
        for (String coreName : coreNames) {
            names.put(FoliaCommandUtils.normalizeCommandName(coreName), coreName);
        }
        return Map.copyOf(names);
    }
}
