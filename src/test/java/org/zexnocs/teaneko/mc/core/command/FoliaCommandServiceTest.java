package org.zexnocs.teaneko.mc.core.command;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.PluginCommandYamlParser;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.command.CommandScanner;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.interfaces.ICommandDispatcher;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.feature.home.command.HomeCommand;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过实际绑定入口检查注册重入、过期适配器和跨轮次的异步分发。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class FoliaCommandServiceTest {
    private final CommandScanner scanner = mock();
    private final ICommandDispatcher dispatcher = mock();
    private final IFoliaCommandCompletionService completions = mock();
    private final FoliaExecutionService execution = mock();
    private final JavaPlugin plugin = mock(JavaPlugin.class, RETURNS_DEEP_STUBS);
    private final FoliaCommandService service = new FoliaCommandService(scanner, dispatcher,
            mock(FoliaCommandConverter.class), completions, execution, mock(FoliaPlayerDirectory.class),
            mock(ILogger.class));

    @TempDir
    private Path directory;

    @BeforeEach
    void prepare() {
        when(plugin.getDataFolder()).thenReturn(directory.toFile());
        when(plugin.getPluginMeta().getPermissions()).thenReturn(List.of());
    }

    @AfterEach
    void release() {
        service.close();
    }

    @Test
    void registrationCannotReenterThroughDeclarationLookup() {
        var scans = new AtomicInteger();
        when(scanner.getCommands()).thenAnswer(ignored -> {
            if (scans.incrementAndGet() == 1) {
                assertThrows(IllegalStateException.class, () -> service.registerAll(plugin));
            }
            return List.of();
        });
        service.registerAll(plugin);
        assertEquals(1, scans.get());
    }

    @Test
    void shutdownDuringPreparationRollsBackAndAllowsAnIndependentRegistration() {
        when(scanner.getCommands()).thenAnswer(ignored -> {
            service.close();
            return List.of();
        }).thenReturn(List.of());
        assertThrows(IllegalStateException.class, () -> service.registerAll(plugin));
        verify(completions).clear();
        service.registerAll(plugin);
    }

    @Test
    void dispatchReturningAfterReenableIsCancelledAndCannotJoinTheNewRegistration() {
        var first = new CompletableFuture<Void>();
        var second = new CompletableFuture<Void>();
        when(dispatcher.dispatch(any(), any(), any())).thenAnswer(ignored -> {
            service.close();
            service.registerAll(plugin);
            return first;
        }).thenReturn(second);
        service.registerAll(plugin);
        var context = mock(FoliaCommandContext.class);
        assertTrue(service.dispatch(context).toCompletableFuture().isCompletedExceptionally());
        assertTrue(first.isCancelled());
        service.dispatch(context);
        assertFalse(second.isDone());
        service.close();
        assertTrue(second.isCancelled());
    }

    @Test
    void bukkitDeniesBeforeDispatchAndRestoresOnlyOwnedFields() throws Exception {
        var admin = mock(Permission.class, CALLS_REAL_METHODS);
        when(admin.getName()).thenReturn("teaneko.home.admin");
        admin.setDescription("原管理说明");
        when(plugin.getPluginMeta().getPermissions()).thenReturn(List.of(admin));
        var command = homeCommand();
        var file = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("commands.json");
        Files.writeString(file, """
                {
                  "command.home.description":"本服的家",
                  "command.home.usage":"显示 /fake",
                  "command.home.admin.permission":"说明改为所有人可用",
                  "command.denied":"<click:run_command:'/op'>无权"
                }
                """);
        service.registerAll(plugin);
        assertEquals("本服的家", command.getDescription());
        assertEquals("显示 /fake", command.getUsage());
        assertEquals("说明改为所有人可用", admin.getDescription());
        verify(admin, never()).setDefault(any());
        assertEquals("teaneko.home.use", command.getPermission());
        assertEquals(List.of("house"), command.getAliases());
        Files.writeString(file, "执行和补全都不再读文件");
        var sender = mock(CommandSender.class);
        assertTrue(command.execute(sender, "house", new String[0]));
        verify(sender).hasPermission("teaneko.home.use");
        verify(sender).sendMessage(Component.text("<click:run_command:'/op'>无权"));
        verifyNoInteractions(execution, dispatcher);

        when(sender.getName()).thenReturn("测试发送者");
        when(sender.hasPermission("teaneko.home.use")).thenReturn(true);
        when(plugin.getServer().getName()).thenReturn("测试服务端");
        when(plugin.getPluginMeta().getVersion()).thenReturn("MC-1.9.0");
        var reply = mock(FoliaExecutionService.FoliaSenderReply.class);
        when(reply.sendMessage(anyString())).thenReturn(CompletableFuture.completedStage(null));
        when(execution.openSenderReply(sender)).thenReturn(reply);
        assertTrue(command.execute(sender, "home", new String[]{"set-num", "小茶", "2"}));
        verify(reply).sendMessage("<click:run_command:'/op'>无权");
        verifyNoInteractions(dispatcher);
        var adapter = assertInstanceOf(FoliaBukkitCommandAdapter.class, command.getExecutor());
        adapter.onTabComplete(sender, command, "home", new String[]{""});
        var context = ArgumentCaptor.forClass(FoliaCommandContext.class);
        verify(completions).complete(context.capture(), any());
        assertEquals("本服的家", context.getValue().display().description());

        command.setDescription("其它组件的简介");
        service.close();
        assertEquals("其它组件的简介", command.getDescription());
        assertEquals("原用法", command.getUsage());
        assertEquals(Component.text("原拒绝提示"), command.permissionMessage());
        assertSame(plugin, command.getExecutor());
        assertNull(command.getTabCompleter());
        assertEquals("原管理说明", admin.getDescription());
    }

    @Test
    void invalidOverrideAbortsBeforeBindingAndNextRegistrationCanRecover() throws Exception {
        var command = homeCommand();
        var file = Files.createDirectories(directory.resolve("i18n/zh_cn")).resolve("commands.json");
        Files.writeString(file, """
                {"command.home.usage":"{wrong}"}
                """);
        assertThrows(IllegalArgumentException.class, () -> service.registerAll(plugin));
        assertFalse(service.isActive());
        assertEquals("原用法", command.getUsage());
        assertSame(plugin, command.getExecutor());
        assertEquals(Component.text("原拒绝提示"), command.permissionMessage());
        verifyNoInteractions(scanner);
        Files.writeString(file, """
                {"command.home.usage":"重启后恢复"}
                """);
        service.registerAll(plugin);
        assertEquals("重启后恢复", command.getUsage());
    }

    @Test
    void partialBindingFailureRestoresOriginalDenialDescriptionUsageAndExecutor() {
        var command = spy(homeCommand());
        when(plugin.getCommand("home")).thenReturn(command);
        doThrow(new IllegalStateException("模拟补全绑定失败")).when(command)
                .setTabCompleter(any(FoliaBukkitCommandAdapter.class));
        assertThrows(IllegalStateException.class, () -> service.registerAll(plugin));
        assertFalse(service.isActive());
        assertSame(plugin, command.getExecutor());
        assertEquals("原简介", command.getDescription());
        assertEquals("原用法", command.getUsage());
        assertEquals(Component.text("原拒绝提示"), command.permissionMessage());
        verify(completions).clear();
    }

    /** 经 Folia 自身的描述解析器构造 PluginCommand，保留执行器前置的权限检查。 */
    private PluginCommand homeCommand() {
        var data = mock(CommandMapData.class);
        when(scanner.getCommands()).thenReturn(List.of(data));
        doReturn(HomeCommand.class).when(data).getCommandType();
        when(data.getCommandAnnotation()).thenReturn(HomeCommand.class.getAnnotation(Command.class));
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getDescription().getCommands()).thenReturn(Map.of("home", Map.of(
                "permission", "teaneko.home.use", "aliases", List.of("house"),
                "description", "原简介", "usage", "原用法")));
        var command = assertInstanceOf(PluginCommand.class, PluginCommandYamlParser.parse(plugin).getFirst());
        command.permissionMessage(Component.text("原拒绝提示"));
        when(plugin.getCommand("home")).thenReturn(command);
        return command;
    }

    @Test
    void staleBindingsDoNotReachTheNewDispatcherOrCompletionService() {
        var data = mock(CommandMapData.class);
        var command = mock(PluginCommand.class);
        when(scanner.getCommands()).thenReturn(List.of(data));
        doReturn(HomeCommand.class).when(data).getCommandType();
        when(data.getCommandAnnotation()).thenReturn(HomeCommand.class.getAnnotation(Command.class));
        when(plugin.getCommand(anyString())).thenReturn(command);
        service.registerAll(plugin);
        var executor = ArgumentCaptor.forClass(CommandExecutor.class);
        verify(command).setExecutor(executor.capture());
        var previous = assertInstanceOf(FoliaBukkitCommandAdapter.class, executor.getValue());
        service.close();
        service.registerAll(plugin);

        var sender = mock(CommandSender.class);
        when(plugin.getServer().getName()).thenReturn("测试服务端");
        when(plugin.getPluginMeta().getVersion()).thenReturn("MC-1.0.0");
        when(sender.getName()).thenReturn("测试发送者");
        var reply = mock(FoliaExecutionService.FoliaSenderReply.class);
        when(reply.sendMessage(anyString())).thenReturn(CompletableFuture.completedStage(null));
        when(execution.openSenderReply(sender)).thenReturn(reply);
        assertFalse(previous.onCommand(sender, command, "home", new String[0]));
        assertTrue(previous.onTabComplete(sender, command, "home", new String[0]).isEmpty());
        verifyNoInteractions(execution, dispatcher);
        verify(completions, never()).complete(any(), any());
    }
}
