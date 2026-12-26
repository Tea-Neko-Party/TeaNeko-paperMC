package org.zexnocs.teaneko.mc.core.command;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandText;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import org.zexnocs.teaneko.mc.feature.status.command.TeaNekoStatusCommand;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 用真实指令上下文验证帮助、参数错误、别名回退及状态指令共用注册时的文案。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
@TeaNekoMCCommand(description = "旧版说明")
class FoliaCommandTextTest {
    private final List<String> replies = new ArrayList<>();

    @Test
    void helpErrorsAndStatusUseTheSameSnapshotWithoutExecutingText(@TempDir Path root) throws Exception {
        var file = Files.createDirectories(root.resolve("i18n/zh_cn")).resolve("commands.json");
        Files.writeString(file, """
                {
                  "command.teaneko.description":"本服状态",
                  "command.teaneko.usage":"显示 /other",
                  "command.teaneko.ready":"版本 {version}",
                  "command.usage":"输入 {usage}",
                  "command.closed":"暂未开放",
                  "command.unknown":"没有这个用法，试试 {usage}",
                  "command.arguments":"{usage} 的参数不正确",
                  "command.denied":"权限不足",
                  "command.scope":"不适用"
                }
                """);
        var context = context(TeaNekoStatusCommand.class, FoliaMessages.load(root, "commands"));
        Files.writeString(file, "本次指令不能再次读取");
        var data = new FoliaCommandConverter().__parse(context);
        var status = new TeaNekoStatusCommand();
        var errors = new FoliaCommandErrorHandler(context);
        var help = new FoliaHelpSubCommandHandler(context);
        await(status.showStatus(data, List.of()));
        await(status.showStatus(data, List.of("参数")));
        await(help.handleSubHelp(data, mock(CommandMapData.class), new String[0]));
        await(errors.handleCommandClosed(data));
        await(errors.handleMethodNotFound(data));
        await(errors.handleArgsError(data));
        await(errors.handleNoPermission(data));
        await(errors.handleNotInScope(data));
        assertEquals(List.of("版本 MC-1.9.0", "输入 显示 /other", "本服状态", "输入 显示 /other",
                "暂未开放", "没有这个用法，试试 显示 /other", "显示 /other 的参数不正确", "权限不足", "不适用"), replies);
        assertEquals("/teaneko", data.getBody());
        assertEquals("teaneko.command.status", context.minecraftMetadata().permission());
    }

    @Test
    void legacyDescriptionAndActualAliasRemainAvailableWithoutDeclaredUsage() throws Exception {
        var context = context(getClass(), FoliaMessages.bundled("commands"));
        var data = new FoliaCommandConverter().__parse(context);
        await(new FoliaHelpSubCommandHandler(context).handleSubHelp(data, mock(CommandMapData.class), new String[0]));
        await(new FoliaCommandErrorHandler(context).handleArgsError(data));
        assertEquals(List.of("旧版说明", "用法：/alias", "指令参数不正确，用法：/alias"), replies);
    }

    @Test
    void unknownDeclarationCannotTriggerAnotherFileLookupOrEnterTheSnapshot() {
        var command = mock(TeaNekoMCCommand.class);
        when(command.permission()).thenReturn("");
        when(command.actions()).thenReturn(new TeaNekoMCCommand.ActionPermission[0]);
        var messages = FoliaMessages.bundled("commands");
        for (var reference : List.of("i18n:commands:unknown", "i18n:other:hidden", "i18n:commands:command.usage")) {
            when(command.description()).thenReturn(reference);
            assertThrows(IllegalArgumentException.class, () -> FoliaCommandText.resolve(messages, command, List.of()));
        }
    }

    private FoliaCommandContext context(Class<?> declaration, FoliaMessages messages) {
        var actor = new FoliaCommandActor(null, "控制台", FoliaCommandActor.ActorType.CONSOLE, null, text -> {
            replies.add(text);
            return CompletableFuture.completedStage(null);
        });
        var command = TeaNekoStatusCommand.class.getAnnotation(Command.class);
        var metadata = declaration.getAnnotation(TeaNekoMCCommand.class);
        return new FoliaCommandContext(actor, null, command.value()[0], "alias", new String[0], command, metadata,
                "mc@测试", CommandPermission.ALL, Set.of(), List.of(), List.of(), "MC-1.9.0",
                FoliaCommandText.resolve(messages, metadata, List.of()));
    }

    private static void await(CompletionStage<Void> stage) throws Exception {
        stage.toCompletableFuture().get(1, TimeUnit.SECONDS);
    }
}
