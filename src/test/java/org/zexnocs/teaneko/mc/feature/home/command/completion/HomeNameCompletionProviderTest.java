package org.zexnocs.teaneko.mc.feature.home.command.completion;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.home.HomeService;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/**
 * 验证 Home 名称补全只读取内存快照，并在关闭时清理缓存。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 */
class HomeNameCompletionProviderTest {
    /**
     * 验证补全回调不触发数据库预加载。
     *
     * @throws Exception 反射查找测试方法失败时抛出
     */
    @Test
    void shouldOnlyReadCachedHomeNamesDuringCompletion() throws Exception {
        HomeService homeService = mock(HomeService.class);
        HomeNameCompletionProvider provider = new HomeNameCompletionProvider(
                homeService,
                mock(ILogger.class)
        );
        UUID playerUuid = UUID.randomUUID();
        when(homeService.findCachedHomeNames(playerUuid))
                .thenReturn(List.of("mine", "village"));

        assertEquals(
                List.of("home", "mine", "village"),
                provider.complete(createContext(playerUuid))
        );
        verify(homeService).findCachedHomeNames(playerUuid);

        provider.close();
        verify(homeService).clearCachedHomeNames();
    }

    /**
     * 创建 Home 提供器需要的最小安全补全上下文。
     *
     * @param playerUuid 玩家 UUID
     * @return Folia 补全上下文
     * @throws Exception 反射查找测试方法失败时抛出
     */
    private FoliaCommandCompletionContext createContext(UUID playerUuid) throws Exception {
        Command command = TestCommand.class.getAnnotation(Command.class);
        FoliaCommandActor actor = new FoliaCommandActor(
                playerUuid,
                "TestPlayer",
                FoliaCommandActor.ActorType.PLAYER,
                new FoliaOnlinePlayerRef(playerUuid, "TestPlayer"),
                message -> CompletableFuture.completedFuture(null)
        );
        FoliaCommandContext commandContext = new FoliaCommandContext(
                actor,
                null,
                command.value()[0],
                "test-home",
                new String[]{""},
                command,
                TestCommand.class.getAnnotation(TeaNekoMCCommand.class),
                "mc@测试服务器",
                CommandPermission.ALL,
                Set.of(),
                List.of(),
                List.of(),
                "MC-1.0.0",
                FoliaCommandFixture.display(TestCommand.class)
        );
        Method method = TestCommand.class.getDeclaredMethod(
                "execute",
                CommandData.class,
                String.class
        );
        return new FoliaCommandCompletionContext(
                commandContext,
                new TestCommand(),
                method,
                method.getParameters()[1],
                1,
                "",
                "",
                List.of()
        );
    }

    /**
     * 为 Home 提供器测试提供最小指令元数据。
     *
     * @author zExNocs
     * @date 2026/12/03
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    @Command(
            value = "/test-home",
            permission = CommandPermission.ALL,
            scope = CommandScope.ALL,
            supportedClients = FoliaCommandClient.class
    )
    @TeaNekoMCCommand
    private static final class TestCommand {
        private void execute(CommandData<FoliaCommandContext> commandData, String homeName) {
        }
    }
}
