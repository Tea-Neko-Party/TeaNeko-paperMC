package org.zexnocs.teaneko.mc.feature.home.command;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaKnownPlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.feature.home.HomeService;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

/**
 * 使用指令真实入口验证家名称、列表和上限的具名参数，以及存储异常对玩家的隔离。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class HomeCommandTest {
    private final HomeService homes = mock();
    private final FoliaOnlinePlayerRef player = new FoliaOnlinePlayerRef(UUID.randomUUID(), "小茶");
    private final List<String> messages = new ArrayList<>();
    private final FoliaCommandActor actor = new FoliaCommandActor(player.uuid(), player.name(),
            FoliaCommandActor.ActorType.PLAYER, player, message -> {
                messages.add(message);
                return CompletableFuture.completedFuture(null);
            });
    private final CommandData<FoliaCommandContext> data = FoliaCommandFixture.data(HomeCommand.class, actor);
    private HomeCommand command;

    @BeforeEach
    void prepare(@TempDir Path root) throws IOException {
        var file = Files.createDirectories(root.resolve("i18n/zh_cn")).resolve("home.json");
        Files.writeString(file, """
                {
                  "home.usage":"此处只是一段说明",
                  "home.default_missing":"{usage}，未设置 {name}",
                  "home.list.header":"上限 {limit}，已有 {count}",
                  "home.list.entry":"{world}/{z}/{y}/{x}：{name}",
                  "home.limit.changed":"{limit} → {player}",
                  "home.error.lookup":"未能读取，请稍后再试。"
                }
                """);
        command = new HomeCommand(homes, mock(FoliaExecutionService.class), new FoliaCommandUtils(), root.toString());
        Files.writeString(file, "指令执行期间不得重新读取");
    }

    @Test
    void homeNamesRemainLiteralAndCoordinateOrderCanBeChanged() throws Exception {
        var home = new HomeService.HomeSnapshot("$1{world}\\家", "世界", 20.5, 62, -3.25, 10, 12);
        when(homes.findAllHomes(player.uuid())).thenReturn(CompletableFuture.completedStage(List.of(home)));
        when(homes.getHomeLimit(player.uuid())).thenReturn(CompletableFuture.completedStage(3));
        command.listHomes(data, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(List.of("上限 3，已有 1\n世界/-3.25/62/20.5：$1{world}\\家"), messages);
    }

    @Test
    void defaultLookupUsesTheStoredNameAndProvidesOnlyPublicFailureText() throws Exception {
        when(homes.findHome(player.uuid(), "home")).thenReturn(CompletableFuture.completedStage(Optional.empty()))
                .thenReturn(CompletableFuture.failedStage(new IllegalStateException("内部存储细节")));
        command.teleportDefaultHome(data, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.teleportDefaultHome(data, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(List.of("此处只是一段说明，未设置 home", "未能读取，请稍后再试。"), messages);
    }

    @Test
    void changingTheLimitMessageCannotChangeItsRecipientOrValue() throws Exception {
        var target = new FoliaKnownPlayerRef(UUID.randomUUID(), "小猫");
        when(homes.setHomeLimit(target.uuid(), 8)).thenReturn(CompletableFuture.completedStage(null));
        command.setHomeNumber(data, target, 8, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        verify(homes).setHomeLimit(target.uuid(), 8);
        assertEquals(List.of("8 → 小猫"), messages);
    }
}
