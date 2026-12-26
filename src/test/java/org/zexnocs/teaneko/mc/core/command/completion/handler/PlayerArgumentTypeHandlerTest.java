package org.zexnocs.teaneko.mc.core.command.completion.handler;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaKnownPlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证在线玩家与历史玩家安全引用的解析和可见性补全。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 */
class PlayerArgumentTypeHandlerTest {
    private FoliaPlayerDirectory directory;
    private FoliaCommandContext context;
    private FoliaOnlinePlayerRef onlinePlayer;
    private FoliaKnownPlayerRef knownPlayer;

    /**
     * 创建玩家目录和不可变指令上下文替身。
     */
    @BeforeEach
    void setUp() {
        directory = mock(FoliaPlayerDirectory.class);
        onlinePlayer = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Online");
        knownPlayer = new FoliaKnownPlayerRef(UUID.randomUUID(), "Known");
        when(directory.findOnline("Online")).thenReturn(Optional.of(onlinePlayer));
        when(directory.findKnown("Known")).thenReturn(Optional.of(knownPlayer));
        when(directory.knownPlayerNames()).thenReturn(List.of("Hidden", "Known", "Online"));

        Command command = PlayerTestCommand.class.getAnnotation(Command.class);
        FoliaCommandActor actor = new FoliaCommandActor(
                UUID.randomUUID(),
                "Sender",
                FoliaCommandActor.ActorType.PLAYER,
                new FoliaOnlinePlayerRef(UUID.randomUUID(), "Sender"),
                message -> CompletableFuture.completedFuture(null)
        );
        context = new FoliaCommandContext(
                actor,
                null,
                command.value()[0],
                "players",
                new String[0],
                command,
                PlayerTestCommand.class.getAnnotation(TeaNekoMCCommand.class),
                "mc@测试服务器",
                CommandPermission.ALL,
                Set.of(),
                List.of("Online"),
                List.of("Hidden", "Online"),
                "MC-1.0.0",
                FoliaCommandFixture.display(PlayerTestCommand.class)
        );
    }

    /**
     * 验证在线玩家类型解析为安全引用，并只补全入口时可见的玩家。
     *
     * @throws Exception 反射查找测试方法失败时抛出
     */
    @Test
    void shouldParseAndCompleteVisibleOnlinePlayers() throws Exception {
        OnlinePlayerArgumentTypeHandler handler =
                new OnlinePlayerArgumentTypeHandler(directory);
        assertSame(onlinePlayer, handler.parse("Online", commandData()).orElseThrow());
        assertEquals(List.of("Online"), handler.complete(completionContext(0)));
    }

    /**
     * 验证历史玩家解析为安全引用，并隐藏当前不可见的在线玩家。
     *
     * @throws Exception 反射查找测试方法失败时抛出
     */
    @Test
    void shouldParseAndCompleteKnownPlayers() throws Exception {
        KnownPlayerArgumentTypeHandler handler =
                new KnownPlayerArgumentTypeHandler(directory);
        assertSame(knownPlayer, handler.parse("Known", commandData()).orElseThrow());
        assertEquals(
                List.of("Known", "Online"),
                handler.complete(completionContext(1)).stream().sorted().toList()
        );
    }

    /**
     * 创建具有 Folia 安全上下文的 Core 指令数据。
     *
     * @return Core 指令数据
     */
    private CommandData<FoliaCommandContext> commandData() {
        return CommandData.<FoliaCommandContext>builder()
                .body("/players")
                .args(new String[0])
                .scope(CommandScope.OTHER)
                .permission(CommandPermission.ALL)
                .senderId("test")
                .scopeId("test")
                .rawData(context)
                .build();
    }

    /**
     * 创建指定安全引用参数的补全上下文。
     *
     * @param parameterIndex 参数索引
     * @return 补全上下文
     * @throws Exception 反射查找测试方法失败时抛出
     */
    private FoliaCommandCompletionContext completionContext(int parameterIndex)
            throws Exception {
        Method method = PlayerTestCommand.class.getDeclaredMethod(
                "targets",
                FoliaOnlinePlayerRef.class,
                FoliaKnownPlayerRef.class
        );
        return new FoliaCommandCompletionContext(
                context,
                new PlayerTestCommand(),
                method,
                method.getParameters()[parameterIndex],
                parameterIndex,
                "",
                "",
                List.of()
        );
    }

    /**
     * 为安全玩家参数测试提供最小指令元数据。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    @Command(
            value = "/players",
            permission = CommandPermission.ALL,
            scope = CommandScope.ALL,
            supportedClients = FoliaCommandClient.class
    )
    @TeaNekoMCCommand
    private static final class PlayerTestCommand {
        private void targets(FoliaOnlinePlayerRef online, FoliaKnownPlayerRef known) {
        }
    }
}
