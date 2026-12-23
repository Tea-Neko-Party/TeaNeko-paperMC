package org.zexnocs.teaneko.mc.core.command;

import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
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

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 通过实际绑定入口检查注册重入、过期适配器和跨轮次的异步分发。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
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
