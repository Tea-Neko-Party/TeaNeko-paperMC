package org.zexnocs.teaneko.mc.core.command;

import lombok.RequiredArgsConstructor;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.command.CommandScanner;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.interfaces.ICommandDispatcher;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandText;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.command.interfaces.IFoliaCommandService;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandIntrospectionUtils;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;
import org.zexnocs.teaneko.mc.core.initializer.api.TeaNekoInitializer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 从 Core 已发布的指令快照绑定 Minecraft 指令及补全回调。
 * <p>
 * Core 继续负责注解扫描、参数转换、作用域、权限、事件和异步执行；
 * 本服务负责 Folia 生命周期接入与 Bukkit 回调适配。注册过程会先完成全部验证，
 * 再统一绑定执行器，并在失败或关闭时恢复原绑定。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 * @see CommandScanner
 * @see TeaNekoMCCommand
 */
@RequiredArgsConstructor
@TeaNekoInitializer(required = true, priority = 100, dependsOn = {
        FoliaExecutionService.class, FoliaPlayerDirectory.class
})
public final class FoliaCommandService implements IFoliaCommandService, ITeaNekoInitializer {
    private final CommandScanner commandScanner;
    private final ICommandDispatcher commandDispatcher;
    private final FoliaCommandConverter commandConverter;
    private final IFoliaCommandCompletionService completionService;
    private final FoliaExecutionService executionService;
    private final FoliaPlayerDirectory playerDirectory;
    private final ILogger iLogger;

    private List<CommandBinding> activeBindings = List.of();
    private volatile @Nullable FoliaCommandRuntime runtime;
    private boolean changing;

    /**
     * 遍历 Spring 中同时带有 Core 与 Minecraft 指令注解的 Bean，并绑定生成的 plugin.yml 指令。
     *
     * @param plugin Folia 插件实例
     * @throws IllegalStateException 重复注册、注解无效或 plugin.yml 尚未重新生成时抛出
     */
    @Override
    public void registerAll(JavaPlugin plugin) {
        var next = new FoliaCommandRuntime(commandDispatcher, commandConverter);
        synchronized (this) {
            if (runtime != null || changing) {
                throw new IllegalStateException("Folia 指令已注册或正在切换绑定。");
            }
            changing = true;
            runtime = next;
        }
        var bound = new ArrayList<CommandBinding>();
        try {
            var messages = FoliaMessages.load(plugin.getDataFolder().toPath(), "commands");
            var prepared = prepareBindings(plugin, next, messages);
            for (var binding : prepared) {
                if (runtime != next) {
                    throw new IllegalStateException("指令注册已被关闭流程中止。");
                }
                bound.add(binding);
                var display = binding.installed();
                binding.command().setDescription(display.description());
                binding.command().setUsage(display.usage());
                // Folia 在调用执行器前就会检查主权限，拒绝提示必须随绑定一同安装。
                binding.command().permissionMessage(display.denial());
                display.permissions().forEach(Permission::setDescription);
                binding.command().setExecutor(binding.adapter());
                binding.command().setTabCompleter(binding.adapter());
            }
            synchronized (this) {
                if (runtime != next) {
                    throw new IllegalStateException("指令注册已被关闭流程中止。");
                }
                activeBindings = prepared;
                next.activate();
                changing = false;
            }
        } catch (RuntimeException | Error failure) {
            try {
                next.close();
                rollbackBindings(bound);
                completionService.clear();
            } finally {
                synchronized (this) {
                    runtime = null;
                    changing = false;
                }
            }
            throw failure;
        }
        iLogger.info(getClass().getName(), "已从 Spring Boot 自动注册 " + bound.size() + " 个 Minecraft 指令。");
    }

    @Override
    public boolean isActive() {
        var current = runtime;
        return current != null && current.isActive();
    }

    /** 外部调用使用当前绑定，Bukkit 适配器则始终使用创建它时的分发入口。 */
    @Override
    public CompletionStage<Void> dispatch(FoliaCommandContext context) {
        var current = runtime;
        if (current == null) {
            return CompletableFuture.failedStage(new IllegalStateException("Folia 指令服务尚未启动或正在关闭。"));
        }
        return current.dispatch(context);
    }

    /**
     * 验证 Minecraft 指令注解对应的 Core 声明可被 Folia 安全注册。
     *
     * @param commandClass 指令 Bean 类型
     * @param coreMetadata Core 指令元数据
     */
    private void validateCommand(Class<?> commandClass, Command coreMetadata) {
        if (coreMetadata.mode() != Command.CommandMode.PREFIX) {
            throw new IllegalStateException("Minecraft 指令不支持 Core 正则模式："
                    + commandClass.getName());
        }
        if (coreMetadata.value().length == 0
                || FoliaCommandUtils.normalizeCommandName(coreMetadata.value()[0]).isBlank()) {
            throw new IllegalStateException("Minecraft 指令缺少有效的主名称："
                    + commandClass.getName());
        }
        if (!FoliaCommandIntrospectionUtils.supportsFoliaClient(coreMetadata.supportedClients())) {
            throw new IllegalStateException("Minecraft 指令未声明支持 Folia 客户端："
                    + commandClass.getName());
        }
        if (!FoliaCommandIntrospectionUtils.hasFoliaCompatibleMethod(commandClass)) {
            throw new IllegalStateException("Minecraft 指令没有兼容 FoliaCommandContext 的执行方法："
                    + commandClass.getName());
        }
    }

    /**
     * 从同一轮指令扫描结果验证待注册指令，生成尚未写入 Bukkit 的绑定计划。
     *
     * @param plugin Folia 插件实例
     * @param target 本次注册独享的分发入口
     * @param messages 注册前读入的指令语言快照
     * @return 已验证的指令绑定计划
     */
    private List<CommandBinding> prepareBindings(JavaPlugin plugin, FoliaCommandRuntime target,
                                                  FoliaMessages messages) {
        var denial = Component.text(messages.text("command.denied"));
        // 只认本插件描述中的权限对象，不从全局注册表借用同名权限。共享节点只绑定、恢复一次。
        var owned = new HashMap<String, Permission>();
        for (var permission : plugin.getPluginMeta().getPermissions()) {
            owned.put(permission.getName(), permission);
        }
        List<CommandBinding> bindings = new ArrayList<>();
        Set<String> primaryNames = new HashSet<>();
        for (var commandMapData : commandScanner.getCommands()) {
            Command coreMetadata = commandMapData.getCommandAnnotation();
            Class<?> commandClass = commandMapData.getCommandType();
            TeaNekoMCCommand minecraftMetadata = commandClass
                    .getAnnotation(TeaNekoMCCommand.class);
            // 如果没有 Minecraft 注解，则跳过该 Bean，避免注册非 Minecraft 指令。
            if (minecraftMetadata == null) {
                continue;
            }
            validateCommand(commandClass, coreMetadata);

            // 规范化主指令名称，确保在 Bukkit 中唯一注册。
            String primaryName = FoliaCommandUtils.normalizeCommandName(coreMetadata.value()[0]);
            if (!primaryNames.add(primaryName)) {
                throw new IllegalStateException("运行期发现重复的 Minecraft 主指令 /" + primaryName + "。");
            }
            PluginCommand pluginCommand = plugin.getCommand(primaryName);
            if (pluginCommand == null) {
                throw new IllegalStateException("plugin.yml 缺少自动扫描的指令 /" + primaryName
                        + "，请重新执行 processResources 或构建插件。");
            }

            var subCommandMetadata =
                    FoliaCommandIntrospectionUtils.getMinecraftSubCommandMetadata(commandClass);
            var display = FoliaCommandText.resolve(messages, minecraftMetadata, subCommandMetadata.values());
            var previousPermissions = new HashMap<Permission, String>();
            var installedPermissions = new HashMap<Permission, String>();
            for (var declaration : display.permissions()) {
                var permission = owned.remove(declaration.node());
                if (permission != null) {
                    previousPermissions.put(permission, permission.getDescription());
                    installedPermissions.put(permission, declaration.description());
                }
            }
            completionService.prepareCommand(commandMapData, subCommandMetadata);
            FoliaBukkitCommandAdapter adapter = new FoliaBukkitCommandAdapter(
                    plugin,
                    target,
                    coreMetadata,
                    minecraftMetadata,
                    display,
                    subCommandMetadata,
                    completionService,
                    commandMapData,
                    executionService,
                    playerDirectory
            );
            bindings.add(new CommandBinding(
                    pluginCommand,
                    adapter,
                    pluginCommand.getExecutor(),
                    pluginCommand.getTabCompleter(),
                    new Presentation(pluginCommand.getDescription(), pluginCommand.getUsage(),
                            pluginCommand.permissionMessage(), Map.copyOf(previousPermissions)),
                    new Presentation(display.description(), display.usage(primaryName), denial,
                            Map.copyOf(installedPermissions))
            ));
        }
        return List.copyOf(bindings);
    }

    /**
     * 按相反顺序恢复一组 Bukkit 指令原有的回调和展示信息。
     *
     * @param bindings 需要回滚的绑定
     */
    private void rollbackBindings(List<CommandBinding> bindings) {
        for (int index = bindings.size() - 1; index >= 0; index--) {
            CommandBinding binding = bindings.get(index);
            try {
                restoreBinding(binding);
            } catch (RuntimeException exception) {
                iLogger.error(
                        this.getClass().getName(),
                        "回滚 Minecraft 指令 /" + binding.command().getName() + " 失败。",
                        exception
                );
            }
        }
    }

    /**
     * 逐项比较本轮安装的回调和文案，避免覆盖其他组件的后续修改。
     *
     * @param binding 指令绑定
     */
    private void restoreBinding(CommandBinding binding) {
        var command = binding.command();
        var installed = binding.installed();
        var previous = binding.previous();
        if (command.getTabCompleter() == binding.adapter()) {
            command.setTabCompleter(binding.previousTabCompleter());
        }
        if (command.getExecutor() == binding.adapter()) {
            command.setExecutor(binding.previousExecutor());
        }
        if (Objects.equals(command.getDescription(), installed.description())) {
            command.setDescription(previous.description());
        }
        if (Objects.equals(command.getUsage(), installed.usage())) {
            command.setUsage(previous.usage());
        }
        if (Objects.equals(command.permissionMessage(), installed.denial())) {
            command.permissionMessage(previous.denial());
        }
        installed.permissions().forEach((permission, description) -> {
            if (description.equals(permission.getDescription())) {
                permission.setDescription(previous.permissions().get(permission));
            }
        });
    }

    /**
     * 初始化方法，用于在插件启动时进行必要的初始化操作。
     *
     * @param plugin 当前的 JavaPlugin 实例
     */
    @Override
    public void initialize(JavaPlugin plugin) {
        iLogger.info(this.getClass().getName(), "正在初始化 Folia 指令服务...");
        registerAll(plugin);
        iLogger.info(this.getClass().getName(), "已完成 Folia 指令服务的初始化。");
    }

    /**
     * 恢复本服务接管前的 Bukkit 指令绑定。
     */
    @Override
    public void close() {
        FoliaCommandRuntime previous;
        List<CommandBinding> bindings;
        synchronized (this) {
            previous = runtime;
            runtime = null;
            if (previous == null || changing) {
                // 注册尚未结束时，已写入的部分由注册流程持有并回滚。
                return;
            }
            changing = true;
            bindings = activeBindings;
            activeBindings = List.of();
        }
        try {
            previous.close();
            rollbackBindings(bindings);
            completionService.clear();
        } finally {
            synchronized (this) {
                changing = false;
            }
        }
        iLogger.info(getClass().getName(), "已释放 " + bindings.size() + " 个 Minecraft 指令绑定。");
    }

    /**
     * 保存 Bukkit 指令绑定及其被替换前的回调，用于失败回滚和插件关闭。
     *
     * @param command Bukkit 指令
     * @param adapter 当前服务创建的适配器
     * @param previousExecutor 原执行器
     * @param previousTabCompleter 原参数补全器
     * @param previous 接管前的展示信息
     * @param installed 本次绑定的展示信息
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.0.0
     * @version MC-1.9.0
     */
    private record CommandBinding(PluginCommand command,
                                  FoliaBukkitCommandAdapter adapter,
                                  CommandExecutor previousExecutor,
                                  @Nullable TabCompleter previousTabCompleter,
                                  Presentation previous,
                                  Presentation installed) {
    }

    /**
     * 仅由全局注册与关闭流程持有的展示字段，不进入指令异步链。
     *
     * @param description 指令简介
     * @param usage 用法提示
     * @param denial 主权限检查在调用执行器前发送的拒绝信息
     * @param permissions 本插件声明的权限对象和对应说明
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    private record Presentation(String description, String usage, @Nullable Component denial,
                                Map<Permission, String> permissions) {
    }
}
