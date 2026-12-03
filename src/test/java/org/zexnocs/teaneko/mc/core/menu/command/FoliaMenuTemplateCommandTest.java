package org.zexnocs.teaneko.mc.core.menu.command;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.CommandArgumentProcessor;
import org.zexnocs.teaneko.core.command.CommandArgumentTypeHandlerRegistry;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.editor.FoliaMenuEditorService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * 使用实际指令参数绑定验证默认值、自由文字和恢复入口，管理副作用须经过实时授权。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaMenuTemplateCommandTest {
    private final FoliaMenuEditorService editor = mock(FoliaMenuEditorService.class);
    private final FoliaMenuTemplateService templates = mock(FoliaMenuTemplateService.class);
    private final FoliaExecutionService execution = mock(FoliaExecutionService.class);
    private final FoliaMenuService menus = mock(FoliaMenuService.class);
    private final FoliaMenuTemplateCommand command = new FoliaMenuTemplateCommand(editor, templates, menus, execution);
    private final CommandArgumentProcessor processor = new CommandArgumentProcessor(
            mock(ILogger.class), new CommandArgumentTypeHandlerRegistry(List.of()));
    private final Player player = mock(Player.class);
    private final FoliaOnlinePlayerRef reference = new FoliaOnlinePlayerRef(UUID.randomUUID(), "管理员");
    private final ArrayDeque<Runnable> entityTasks = new ArrayDeque<>();
    private final List<String> messages = new ArrayList<>();
    private CommandData<FoliaCommandContext> data;

    @BeforeEach
    void prepare() {
        var actor = new FoliaCommandActor(reference.uuid(), reference.name(), FoliaCommandActor.ActorType.PLAYER,
                reference, message -> {
                    messages.add(message);
                    return CompletableFuture.completedFuture(null);
                });
        var context = new FoliaCommandContext(actor, null, "/menutemplate", "menutemplate", new String[0],
                FoliaMenuTemplateCommand.class.getAnnotation(Command.class),
                FoliaMenuTemplateCommand.class.getAnnotation(TeaNekoMCCommand.class), "test",
                CommandPermission.ALL, Set.of(FoliaMenuEditorService.PERMISSION), List.of(), List.of(), "MC-1.0.0");
        data = CommandData.<FoliaCommandContext>builder().rawData(context).build();
        when(player.hasPermission(FoliaMenuEditorService.PERMISSION)).thenReturn(true);
        when(templates.ready()).thenReturn(CompletableFuture.completedFuture(null));
        when(execution.supplyForPlayer(eq(reference), any())).thenAnswer(call -> {
            Function<Player, ?> action = call.getArgument(1);
            var result = new CompletableFuture<Object>();
            entityTasks.add(() -> {
                try {
                    result.complete(action.apply(player));
                } catch (Throwable failure) {
                    result.completeExceptionally(failure);
                }
            });
            return result;
        });
        when(editor.create(any(), anyString(), anyInt())).thenReturn(CompletableFuture.completedFuture(null));
        when(editor.setName(any(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(editor.setLore(any(), anyList())).thenReturn(CompletableFuture.completedFuture(null));
        when(editor.setTitle(any(), anyString())).thenReturn(CompletableFuture.completedFuture(null));
        when(editor.reopen(any())).thenReturn(CompletableFuture.completedFuture(null));
    }

    @Test
    void bindsDefaultRowsAndEntireTextWithoutDroppingExtraArguments() throws Exception {
        await(invoke("create", "example"));
        verify(editor).create(reference, "example", 6);
        await(invoke("name", "<gold>测试", "图标"));
        verify(editor).setName(reference, "<gold>测试 图标");
        await(invoke("lore", "第一", "行", "|", "第二行"));
        verify(editor).setLore(reference, List.of("第一 行", "第二行"));
        await(invoke("title", "<gold>管理", "菜单"));
        verify(editor).setTitle(reference, "<gold>管理 菜单");
        await(invoke("edit"));
        verify(editor).reopen(reference);
        clearInvocations(editor);
        await(invoke("create", "another", "2", "多余"));
        verifyNoInteractions(editor);
        assertTrue(messages.getLast().startsWith("用法："));
    }

    @Test
    void reloadRecoversEvenWhenFirstLoadFailedAndWaitsForActualReload() throws Exception {
        when(templates.ready()).thenReturn(CompletableFuture.failedFuture(new IllegalStateException("模板损坏。")));
        var reload = new CompletableFuture<Void>();
        when(templates.reload()).thenReturn(reload);
        var completed = invoke("reload").toCompletableFuture();
        drain();
        verify(templates, never()).ready();
        verify(templates).reload();
        assertFalse(completed.isDone());
        assertTrue(messages.isEmpty());
        reload.complete(null);
        completed.get(1, TimeUnit.SECONDS);
        assertTrue(messages.getLast().contains("已重载"));
    }

    @Test
    void revokedPermissionPreventsManagementDespiteAuthorizedEntrySnapshot() throws Exception {
        var completed = invoke("create", "example");
        when(player.hasPermission(FoliaMenuEditorService.PERMISSION)).thenReturn(false);
        await(completed);
        verifyNoInteractions(editor);
        assertTrue(messages.getLast().contains("管理权限"));
        await(invoke("reload"));
        verify(templates, never()).reload();
    }

    @Test
    void declarationDefaultsToOperatorsAndEveryCommandExposesCompletion() {
        var declaration = FoliaMenuTemplateCommand.class.getAnnotation(TeaNekoMCCommand.class);
        assertEquals(TeaNekoMCCommand.PermissionDefault.OP, declaration.permissionDefault());
        assertEquals(FoliaMenuEditorService.PERMISSION, declaration.permission());
        for (Method method : FoliaMenuTemplateCommand.class.getDeclaredMethods()) {
            if (method.isAnnotationPresent(SubCommand.class)) {
                assertTrue(CompletionStage.class.isAssignableFrom(method.getReturnType()), method.getName());
            }
        }
    }

    private CompletionStage<?> invoke(String subcommand, String... args) throws Exception {
        Method method = Arrays.stream(FoliaMenuTemplateCommand.class.getDeclaredMethods())
                .filter(candidate -> candidate.isAnnotationPresent(SubCommand.class))
                .filter(candidate -> List.of(candidate.getAnnotation(SubCommand.class).value()).contains(subcommand))
                .findFirst().orElseThrow();
        Object[] bound = processor.process(method, args, data);
        assertNotNull(bound, "指令参数应能通过实际绑定入口。");
        Object result = method.invoke(command, bound);
        assertInstanceOf(CompletionStage.class, result);
        return (CompletionStage<?>) result;
    }

    private void await(CompletionStage<?> stage) throws Exception {
        drain();
        stage.toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    private void drain() {
        int remaining = 100;
        while (!entityTasks.isEmpty()) {
            assertTrue(remaining-- > 0, "指令实体回调未能在有界次数内结束。");
            entityTasks.removeFirst().run();
        }
    }
}
