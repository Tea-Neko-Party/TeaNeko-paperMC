package org.zexnocs.teaneko.mc.feature.menueditor.command;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.core.command.CommandArgumentProcessor;
import org.zexnocs.teaneko.core.command.CommandArgumentTypeHandlerRegistry;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplate;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateItem;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;
import org.zexnocs.teaneko.mc.feature.menueditor.FoliaMenuEditorService;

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
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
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
                CommandPermission.ALL, Set.of(FoliaMenuEditorService.PERMISSION), List.of(), List.of(), "MC-1.0.0",
                FoliaCommandFixture.display(FoliaMenuTemplateCommand.class));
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
    void helpShowsTheConfiguredDefaultRowsAndWaitsForEachLine() throws Exception {
        await(command.help(data, List.of()));
        assertEquals(3, messages.size());
        assertTrue(messages.getFirst().contains("默认" + FoliaMenu.DEFAULT_ROWS));
        assertTrue(messages.get(1).contains("MiniMessage"));
        assertTrue(messages.getLast().contains("草稿"));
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
    void previewRestoresTheTemplateWithoutReplacingAnEditingDraft() throws Exception {
        var template = new FoliaMenuTemplate("example", "<gold>预览", 2,
                Map.of(17, new FoliaMenuTemplateItem("AQID", null, null)));
        when(templates.find("example")).thenReturn(Optional.of(template));
        when(menus.open(eq(reference), any())).thenReturn(CompletableFuture.completedStage(null));
        var item = mock(ItemStack.class);
        when(item.serializeAsBytes()).thenReturn(new byte[]{1, 2, 3});
        try (var items = mockStatic(ItemStack.class)) {
            items.when(() -> ItemStack.deserializeBytes(new byte[]{1, 2, 3})).thenReturn(item);
            await(invoke("view", "example"));
        }
        var preview = ArgumentCaptor.forClass(FoliaMenu.class);
        verify(menus).open(eq(reference), preview.capture());
        assertEquals(Component.text("预览", NamedTextColor.GOLD), preview.getValue().title());
        assertEquals(18, preview.getValue().size());
        assertEquals(Set.of(17), preview.getValue().buttons().keySet());
        verifyNoInteractions(editor);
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
    void previewDistinguishesInvalidAndMissingIdsWithoutDisplayingRawFailures() throws Exception {
        when(templates.find("bad!")).thenThrow(new IllegalArgumentException("内部细节"));
        when(templates.find("gone")).thenReturn(Optional.empty());
        await(invoke("view", "bad!"));
        assertTrue(messages.getLast().contains("模板 ID"));
        assertFalse(messages.getLast().contains("内部细节"));
        await(invoke("view", "gone"));
        assertEquals("菜单模板操作未完成：找不到菜单模板：gone", messages.getLast());
        verifyNoInteractions(menus);
    }

    @Test
    void onlyEditorApprovedReasonsReachTheSender() throws Exception {
        var rejection = new IllegalStateException("服务器内部说明");
        when(editor.save(reference)).thenReturn(CompletableFuture.failedStage(rejection));
        when(editor.feedback(rejection)).thenReturn("请重新打开草稿。");
        await(invoke("save"));
        assertEquals("菜单模板操作未完成：请重新打开草稿。", messages.getLast());
        var unknown = new IllegalArgumentException("内部路径或数据库错误");
        when(editor.save(reference)).thenReturn(CompletableFuture.failedStage(unknown));
        await(invoke("save"));
        verify(editor).feedback(unknown);
        assertEquals("菜单模板操作失败，请查看服务端日志；未保存的草稿仍可继续编辑。", messages.getLast());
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
