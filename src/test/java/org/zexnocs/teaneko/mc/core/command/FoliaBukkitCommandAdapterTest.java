package org.zexnocs.teaneko.mc.core.command;

import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandText;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.command.interfaces.IFoliaCommandDispatcher;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService.FoliaSenderReply;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

/**
 * 通过实际指令回调验证非玩家回复的借用范围，反馈阶段完成之前不能释放发送者。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class FoliaBukkitCommandAdapterTest {
    private final CommandSender sender = mock();
    private final FoliaSenderReply reply = mock();
    private final IFoliaCommandDispatcher commands = mock();
    private final CompletableFuture<Void> delivery = new CompletableFuture<>();
    private FoliaBukkitCommandAdapter adapter;

    @BeforeEach
    void prepare() {
        var plugin = mock(JavaPlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.getPluginMeta().getVersion()).thenReturn("MC-1.0.0");
        when(plugin.getServer().getName()).thenReturn("测试服务端");
        when(sender.getName()).thenReturn("测试发送者");
        when(commands.isActive()).thenReturn(true);
        Command core = mock();
        when(core.value()).thenReturn(new String[]{"/test"});
        TeaNekoMCCommand platform = mock();
        when(platform.permission()).thenReturn("test.use");
        FoliaExecutionService execution = mock();
        when(execution.openSenderReply(sender)).thenReturn(reply);
        when(reply.sendMessage(anyString())).thenReturn(delivery);
        adapter = new FoliaBukkitCommandAdapter(plugin, commands, core, platform,
                new FoliaCommandText(FoliaMessages.bundled("commands"), "", "", List.of()), Map.of(),
                mock(IFoliaCommandCompletionService.class), mock(CommandMapData.class),
                execution, mock(FoliaPlayerDirectory.class));
    }

    @Test
    void releasesAfterSuccessfulDispatch() {
        when(sender.hasPermission("test.use")).thenReturn(true);
        var dispatch = new CompletableFuture<Void>();
        when(commands.dispatch(any())).thenReturn(dispatch);
        adapter.onCommand(sender, mock(), "test", new String[0]);
        verify(reply, never()).close();
        dispatch.complete(null);
        verify(reply).close();
    }

    @Test
    void denialWaitsForFeedbackWithoutDispatching() {
        adapter.onCommand(sender, mock(), "test", new String[0]);
        verify(commands, never()).dispatch(any());
        verify(reply).sendMessage("你没有执行该指令的权限。");
        verify(reply, never()).close();
        delivery.complete(null);
        verify(reply).close();
    }

    @Test
    void failedFeedbackStillReleasesTheSender() {
        when(sender.hasPermission("test.use")).thenReturn(true);
        when(commands.dispatch(any())).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("指令失败")));
        adapter.onCommand(sender, mock(), "test", new String[0]);
        verify(reply).sendMessage("执行指令时发生异常，请稍后重试。");
        verify(reply, never()).close();
        delivery.cancel(false);
        verify(reply).close();
    }

    @Test
    void immediateFailureReleasesTheSender() {
        when(sender.hasPermission("test.use")).thenReturn(true);
        when(commands.dispatch(any())).thenThrow(new IllegalStateException("尚未就绪"));
        assertThrows(IllegalStateException.class, () -> adapter.onCommand(sender, mock(), "test", new String[0]));
        verify(reply).close();
    }
}
