package org.zexnocs.teaneko.mc.feature.breeding;

import org.bukkit.command.CommandSender;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.core.annotation.MergedAnnotations;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.FoliaBukkitCommandAdapter;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandText;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.command.interfaces.IFoliaCommandDispatcher;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandIntrospectionUtils;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.breeding.command.HybridCommand;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 用育种管理指令的真实声明走 Bukkit 权限入口，未同时授权主、子节点时禁止进入异步指令链。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.8.0
 * @version MC-1.9.0
 */
class HybridCommandTest {
    @ParameterizedTest
    @ValueSource(strings = {"check", "reload", "status"})
    void requiresBothOperatorPermissionsBeforeDispatch(String name) {
        var annotations = MergedAnnotations.from(HybridCommand.class);
        var core = annotations.get(Command.class).synthesize();
        var platform = annotations.get(TeaNekoMCCommand.class).synthesize();
        var children = FoliaCommandIntrospectionUtils.getMinecraftSubCommandMetadata(HybridCommand.class);
        assertArrayEquals(new String[]{"/hybrid"}, core.value());
        assertEquals("teaneko.hybrid", platform.permission());
        assertEquals(TeaNekoMCCommand.PermissionDefault.OP, platform.permissionDefault());
        assertEquals(Set.of("check", "reload", "status"), children.keySet());
        var child = children.get(name);
        assertEquals("teaneko.hybrid." + name, child.permission());
        assertEquals(TeaNekoMCCommand.PermissionDefault.OP, child.permissionDefault());

        var plugin = mock(JavaPlugin.class, RETURNS_DEEP_STUBS);
        when(plugin.getPluginMeta().getVersion()).thenReturn("MC-1.8.0");
        when(plugin.getServer().getName()).thenReturn("测试服务端");
        var dispatcher = mock(IFoliaCommandDispatcher.class);
        when(dispatcher.isActive()).thenReturn(true);
        when(dispatcher.dispatch(any())).thenReturn(CompletableFuture.completedFuture(null));
        var execution = mock(FoliaExecutionService.class);
        var adapter = new FoliaBukkitCommandAdapter(plugin, dispatcher, core, platform,
                FoliaCommandText.resolve(FoliaMessages.bundled("commands"), platform, children.values()), children,
                mock(IFoliaCommandCompletionService.class), mock(CommandMapData.class),
                execution, mock(FoliaPlayerDirectory.class));

        for (var grants : Set.of(Set.<String>of(), Set.of(platform.permission()), Set.of(child.permission()))) {
            var denied = mock(CommandSender.class);
            when(denied.getName()).thenReturn("权限不足");
            when(denied.hasPermission(anyString())).thenAnswer(call -> grants.contains(call.getArgument(0)));
            var reply = mock(FoliaExecutionService.FoliaSenderReply.class);
            when(execution.openSenderReply(denied)).thenReturn(reply);
            when(reply.sendMessage(anyString())).thenReturn(CompletableFuture.completedFuture(null));
            assertTrue(adapter.onCommand(denied, mock(), "hybrid", new String[]{name.toUpperCase(Locale.ROOT)}));
            verify(dispatcher, never()).dispatch(any());
            verify(reply).sendMessage(contains("没有执行该指令的权限"));
            verify(reply).close();
        }

        var allowed = mock(CommandSender.class);
        when(allowed.getName()).thenReturn("管理员");
        when(allowed.hasPermission(platform.permission())).thenReturn(true);
        when(allowed.hasPermission(child.permission())).thenReturn(true);
        var reply = mock(FoliaExecutionService.FoliaSenderReply.class);
        when(execution.openSenderReply(allowed)).thenReturn(reply);
        assertTrue(adapter.onCommand(allowed, mock(), "hybrid", new String[]{name}));
        verify(dispatcher).dispatch(argThat(context ->
                context.grantedPermissions().equals(Set.of(platform.permission(), child.permission()))));
        verify(reply).close();
    }
}
