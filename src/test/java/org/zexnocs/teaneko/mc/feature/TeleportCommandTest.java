package org.zexnocs.teaneko.mc.feature;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.CommandArgumentProcessor;
import org.zexnocs.teaneko.core.command.CommandArgumentTypeHandlerRegistry;
import org.zexnocs.teaneko.core.command.CommandScanner;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.framework.pair.IndependentPair;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandConverter;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandFixture;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.FoliaCommandCompletionCandidateResolver;
import org.zexnocs.teaneko.mc.core.command.completion.FoliaCommandCompletionDefinitionCompiler;
import org.zexnocs.teaneko.mc.core.command.completion.FoliaCommandCompletionProviderRegistry;
import org.zexnocs.teaneko.mc.core.command.completion.FoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.command.completion.handler.OnlinePlayerArgumentTypeHandler;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;
import org.zexnocs.teaneko.mc.feature.rtp.RtpService;
import org.zexnocs.teaneko.mc.feature.rtp.command.RtpCommand;
import org.zexnocs.teaneko.mc.feature.tpa.TpaService;
import org.zexnocs.teaneko.mc.feature.tpa.command.TpaCommand;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 使用生产指令扫描器和在线玩家参数处理器验证两个传送入口的参数、补全、权限及反馈。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class TeleportCommandTest {
    private final FoliaOnlinePlayerRef alice = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Alice", UUID.randomUUID());
    private final FoliaOnlinePlayerRef bob = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Bob", UUID.randomUUID());
    private final FoliaLocationSnapshot position = new FoliaLocationSnapshot("生存", 55, 66, 77, 0, 0);
    private final FoliaCommandConverter converter = new FoliaCommandConverter();
    private final TpaService tpa = mock();
    private final TpaCommand command = new TpaCommand(tpa);
    private final List<String> messages = new ArrayList<>();

    private FoliaCommandContext context(Class<?> type, boolean player, Set<String> permissions, String... args) {
        var metadata = type.getAnnotation(Command.class);
        var actor = new FoliaCommandActor(player ? alice.uuid() : null, player ? alice.name() : "控制台",
                player ? FoliaCommandActor.ActorType.PLAYER : FoliaCommandActor.ActorType.CONSOLE,
                player ? alice : null, text -> {
                    messages.add(text);
                    return CompletableFuture.completedFuture(null);
                });
        String name = metadata.value()[0];
        return new FoliaCommandContext(actor, player ? position : null, name, name.substring(1), args, metadata,
                type.getAnnotation(TeaNekoMCCommand.class), "mc@测试", CommandPermission.ALL, permissions,
                List.of("Bob"), List.of("Bob", "Hidden"), "MC-1.0.0",
                FoliaCommandFixture.display(type));
    }

    @Test
    void registeredTpaCompletesSubcommandsAndOnlineArgumentsAndRejectsOfflineNames() throws Exception {
        IBeanScanner beans = mock();
        var declaration = TpaCommand.class.getAnnotation(Command.class);
        when(beans.getBeansWithAnnotation(Command.class)).thenReturn(Map.of(
                "tpa", IndependentPair.of(declaration, command)));
        doReturn(TpaCommand.class).when(beans).getBeanClass(command);
        var scanner = new CommandScanner(beans);
        scanner.init();
        var mapping = scanner.getPrefixCommand("/tpa");
        assertNotNull(mapping);
        assertEquals(Set.of("accept", "deny", "here"), mapping.getSubCommands().keySet());
        FoliaPlayerDirectory players = mock();
        when(players.findOnline("Bob")).thenReturn(Optional.of(bob));
        var handlers = new CommandArgumentTypeHandlerRegistry(List.of(new OnlinePlayerArgumentTypeHandler(players)));
        ILogger logger = mock();
        var arguments = new CommandArgumentProcessor(logger, handlers);
        var providers = new FoliaCommandCompletionProviderRegistry(beans);
        var completion = new FoliaCommandCompletionService(
                new FoliaCommandCompletionDefinitionCompiler(handlers, providers),
                new FoliaCommandCompletionCandidateResolver(arguments, converter, logger));
        var granted = Set.of("teaneko.tpa.use");
        try {
            completion.prepareCommand(mapping, Map.of());
            assertEquals(List.of("accept", "Bob", "deny", "here"),
                    completion.complete(context(TpaCommand.class, true, granted, ""), mapping));
            assertEquals(List.of("Bob"),
                    completion.complete(context(TpaCommand.class, true, granted, "here", "b"), mapping));
            assertTrue(completion.complete(context(TpaCommand.class, true, Set.of(), ""), mapping).isEmpty());
            var data = converter.__parse(context(TpaCommand.class, true, granted, "Bob"));
            var plan = mapping.getArgumentPlans().get(mapping.getDefaultCommandMethod());
            assertArrayEquals(new Object[]{data, bob, List.of()}, arguments.process(plan, data.getArgs(), data));
            assertNull(arguments.process(plan, new String[]{"离线玩家"}, data));
        } finally {
            completion.clear();
        }
    }

    @Test
    void commandDirectionsAndDecisionsArePassedThroughAndFeedbackIsAwaited() throws Exception {
        var granted = Set.of("teaneko.tpa.use");
        var delivery = new CompletableFuture<String>();
        when(tpa.request(alice, bob, false)).thenReturn(delivery);
        when(tpa.request(alice, bob, true)).thenReturn(CompletableFuture.completedFuture("邀请"));
        when(tpa.respond(alice, true)).thenReturn(CompletableFuture.completedFuture("接受"));
        when(tpa.respond(alice, false)).thenReturn(CompletableFuture.completedFuture("拒绝"));
        var data = converter.__parse(context(TpaCommand.class, true, granted, "Bob"));
        var pending = command.request(data, bob, List.of()).toCompletableFuture();
        assertFalse(pending.isDone());
        delivery.complete("请求");
        pending.get(1, TimeUnit.SECONDS);
        command.here(converter.__parse(context(TpaCommand.class, true, granted, "here", "Bob")), bob, List.of())
                .toCompletableFuture().get(1, TimeUnit.SECONDS);
        for (String decision : List.of("accept", "deny")) {
            command.respond(converter.__parse(context(TpaCommand.class, true, granted, decision)), List.of())
                    .toCompletableFuture().get(1, TimeUnit.SECONDS);
        }
        assertEquals(List.of("请求", "邀请", "接受", "拒绝"), messages);
    }

    @Test
    void chatDecisionsBindTheRequestIdentifierWithoutFallingBackToTheLatestInvitation() throws Exception {
        var granted = Set.of("teaneko.tpa.use");
        var id = UUID.randomUUID();
        for (var choice : List.of("accept", "deny")) {
            boolean accept = choice.equals("accept");
            when(tpa.respond(alice, accept, id)).thenReturn(CompletableFuture.completedFuture(choice));
            var data = converter.__parse(context(TpaCommand.class, true, granted, choice, id.toString()));
            command.respond(data, List.of(id.toString())).toCompletableFuture().get(1, TimeUnit.SECONDS);
            verify(tpa).respond(alice, accept, id);
        }
        assertEquals(List.of("accept", "deny"), messages);
        verifyNoMoreInteractions(tpa);
    }

    @Test
    void cancellingTheCommandWithdrawsItsOutstandingOperation() {
        var pending = new CompletableFuture<String>();
        when(tpa.request(alice, bob, false)).thenReturn(pending);
        var data = converter.__parse(context(TpaCommand.class, true, Set.of("teaneko.tpa.use"), "Bob"));
        var result = command.request(data, bob, List.of()).toCompletableFuture();
        assertTrue(result.cancel(false));
        assertTrue(pending.isCancelled());
        assertTrue(messages.isEmpty());
    }

    @Test
    void rejectsConsoleHiddenPlayersAndExtraArgumentsBeforeSubmittingWork() throws Exception {
        RtpService rtp = mock();
        var random = new RtpCommand(rtp);
        var granted = Set.of("teaneko.tpa.use", "teaneko.rtp.use");
        var console = converter.__parse(context(TpaCommand.class, false, granted, "Bob"));
        command.request(console, bob, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        var data = converter.__parse(context(TpaCommand.class, true, granted, "Hidden"));
        command.request(data, new FoliaOnlinePlayerRef(UUID.randomUUID(), "Hidden"), List.of())
                .toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.here(data, bob, List.of("多余参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        command.respond(data, List.of("多余参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        random.execute(converter.__parse(context(RtpCommand.class, false, granted)), List.of())
                .toCompletableFuture().get(1, TimeUnit.SECONDS);
        var player = converter.__parse(context(RtpCommand.class, true, granted));
        random.execute(player, List.of("多余参数")).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals(6, messages.size());
        verifyNoInteractions(tpa, rtp);
        when(rtp.randomTeleport(alice, position)).thenReturn(CompletableFuture.completedFuture("传送完成"));
        random.execute(player, List.of()).toCompletableFuture().get(1, TimeUnit.SECONDS);
        assertEquals("传送完成", messages.getLast());
    }
}
