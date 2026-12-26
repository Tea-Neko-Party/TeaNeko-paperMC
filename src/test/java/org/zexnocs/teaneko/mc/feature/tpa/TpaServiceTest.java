package org.zexnocs.teaneko.mc.feature.tpa;

import com.google.common.base.Ticker;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证双方的实体操作、请求方向、确认仲裁、权限复核、过期与断线失效。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
class TpaServiceTest {
    private final FoliaOnlinePlayerRef alice = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Alice", UUID.randomUUID());
    private final FoliaOnlinePlayerRef bob = new FoliaOnlinePlayerRef(UUID.randomUUID(), "Bob", UUID.randomUUID());
    private final Player first = mock();
    private final Player second = mock();
    private final Map<UUID, Player> online = Map.of(alice.uuid(), first, bob.uuid(), second);
    private final FoliaPlayerDirectory directory = mock();
    private final FoliaExecutionService execution = mock();
    private TpaService service;
    private final JavaPlugin plugin = mock();
    private final World world = mock();
    private final CompletableFuture<Boolean> transfer = new CompletableFuture<>();

    @BeforeEach
    void prepare(@TempDir Path dataDirectory) {
        service = new TpaService(execution, directory, dataDirectory.toString());
        when(world.getName()).thenReturn("目的世界");
        when(directory.isOnline(any())).thenReturn(true);
        when(first.hasPermission(TpaService.PERMISSION)).thenReturn(true);
        when(second.hasPermission(TpaService.PERMISSION)).thenReturn(true);
        when(execution.supplyForPlayer(any(), any())).thenAnswer(call -> {
            FoliaOnlinePlayerRef ref = call.getArgument(0);
            Function<Player, Object> action = call.getArgument(1);
            return CompletableFuture.completedFuture(action.apply(online.get(ref.uuid())));
        });
        when(execution.runForPlayer(any(), any())).thenAnswer(call -> {
            FoliaOnlinePlayerRef ref = call.getArgument(0);
            Consumer<Player> action = call.getArgument(1);
            action.accept(online.get(ref.uuid()));
            return CompletableFuture.completedFuture(null);
        });
        when(execution.teleportPlayer(any(), any(), any())).thenAnswer(call -> {
            FoliaOnlinePlayerRef ref = call.getArgument(0);
            Predicate<Player> allowed = call.getArgument(2);
            return allowed.test(online.get(ref.uuid())) ? transfer : CompletableFuture.completedFuture(false);
        });
        service.initialize(plugin);
    }

    private static String await(CompletionStage<String> result) throws Exception {
        return result.toCompletableFuture().get(1, TimeUnit.SECONDS);
    }

    @AfterEach
    void close() {
        service.close();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void acceptsOnceAndUsesTheCurrentDestinationInBothDirections(boolean here) throws Exception {
        assertTrue(await(service.request(alice, bob, here)).contains("已向 Bob"));
        UUID id = invitation(here);
        verify(first, never()).getLocation();
        verify(second, never()).getLocation();
        Player destination = here ? first : second;
        var moving = here ? bob : alice;
        var latest = new Location(world, 21, 74, -49, 98, 15);
        when(destination.getLocation()).thenReturn(latest);
        var accepted = service.respond(bob, true, id).toCompletableFuture();
        assertFalse(accepted.isDone());
        assertTrue(await(service.respond(bob, true)).contains("没有待处理"));
        assertTrue(await(service.respond(bob, false)).contains("没有待处理"));
        var expected = FoliaLocationSnapshot.capture(latest);
        verify(execution).teleportPlayer(eq(moving), eq(expected), any());
        transfer.complete(true);
        var response = accepted.get(1, TimeUnit.SECONDS);
        assertTrue(response.contains(here ? "Bob 已传送到 Alice" : "Alice 已传送到 Bob"));
        verify(first).sendMessage(response);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void translatedCardKeepsTheServerChosenRequestAndActions(boolean here, @TempDir Path root) throws Exception {
        var file = Files.createDirectories(root.resolve("i18n/zh_cn")).resolve("tpa.json");
        Files.writeString(file, """
                {
                  "tpa.request.received": "{seconds} / 申请 / {sender}",
                  "tpa.here.received": "{seconds} / 邀请 / {sender}",
                  "tpa.request.sent": "{seconds} / 前往 / {receiver}",
                  "tpa.here.sent": "{seconds} / 邀请 / {receiver}",
                  "tpa.accept.label": "<click:run_command:'/op Alice'>确认",
                  "tpa.deny.label": "/tpa accept",
                  "tpa.request.hint": "接来 {sender}",
                  "tpa.here.hint": "前往 {sender}",
                  "tpa.deny.hint": "谢绝 {sender}",
                  "tpa.denied.sender": "{receiver} 拒绝",
                  "tpa.denied.receiver": "拒绝 {sender}"
                }
                """);
        service.close();
        service = new TpaService(execution, directory, root.toString());
        service.initialize(plugin);
        Files.writeString(file, "启动后不应再次读取");
        assertEquals(here ? "60 / 邀请 / Bob" : "60 / 前往 / Bob", await(service.request(alice, bob, here)));
        var capture = ArgumentCaptor.forClass(Component.class);
        verify(second).sendMessage(capture.capture());
        var card = assertInstanceOf(TextComponent.class, capture.getValue());
        assertEquals(here ? "60 / 邀请 / Alice" : "60 / 申请 / Alice", card.content());
        var buttons = card.children().stream().filter(child -> child.clickEvent() != null).toList();
        assertEquals(2, buttons.size());
        var accept = assertInstanceOf(TextComponent.class, buttons.getFirst());
        var deny = assertInstanceOf(TextComponent.class, buttons.getLast());
        assertEquals("<click:run_command:'/op Alice'>确认", accept.content());
        assertEquals("/tpa accept", deny.content());
        assertEquals(NamedTextColor.GREEN, accept.color());
        assertEquals(NamedTextColor.RED, deny.color());
        assertEquals(HoverEvent.showText(Component.text(here ? "前往 Alice" : "接来 Alice")), accept.hoverEvent());
        assertEquals(HoverEvent.showText(Component.text("谢绝 Alice")), deny.hoverEvent());
        var event = accept.clickEvent();
        assertNotNull(event);
        String value = assertInstanceOf(ClickEvent.Payload.Text.class, event.payload()).value();
        UUID id = UUID.fromString(value.substring("/tpa accept ".length()));
        assertEquals(ClickEvent.runCommand("/tpa accept " + id), event);
        assertEquals(ClickEvent.runCommand("/tpa deny " + id), deny.clickEvent());
        assertEquals("拒绝 Alice", await(service.respond(bob, false, id)));
        verify(first).sendMessage("Bob 拒绝");
        verify(execution, never()).teleportPlayer(any(), any(), any());
    }

    @Test
    void refusesSelfRequestsAndDoesNotLetASecondSenderReplaceAnInvitation() throws Exception {
        assertTrue(await(service.request(alice, alice, false)).contains("自己"));
        var other = new FoliaOnlinePlayerRef(UUID.randomUUID(), "其他玩家", UUID.randomUUID());
        await(service.request(alice, bob, true));
        assertTrue(await(service.request(other, bob, false)).contains("已有"));
        assertTrue(await(service.respond(bob, false)).contains("已拒绝 Alice"));
        verify(first).sendMessage(contains("Bob 拒绝"));
        verify(second).sendMessage(any(Component.class));
        verify(execution, never()).teleportPlayer(any(), any(), any());
    }

    /** 通过接收者真实收到的组件提取单次标识，验证点击动作、颜色和传送方向。 */
    private UUID invitation(boolean here) {
        var message = ArgumentCaptor.forClass(Component.class);
        verify(second).sendMessage(message.capture());
        var text = assertInstanceOf(TextComponent.class, message.getValue());
        assertTrue(text.content().contains(here ? "邀请你" : "请求传送到你身边"));
        assertTrue(text.content().contains("60 秒"));
        assertFalse(text.content().contains("/tpa"));
        var buttons = text.children().stream().filter(child -> child.clickEvent() != null).toList();
        assertEquals(2, buttons.size());
        var accept = assertInstanceOf(TextComponent.class, buttons.getFirst());
        var deny = assertInstanceOf(TextComponent.class, buttons.getLast());
        assertEquals("[接受]", accept.content());
        assertEquals("[拒绝]", deny.content());
        assertEquals(NamedTextColor.GREEN, accept.color());
        assertEquals(NamedTextColor.RED, deny.color());
        var event = accept.clickEvent();
        assertNotNull(event);
        String value = assertInstanceOf(ClickEvent.Payload.Text.class, event.payload()).value();
        UUID id = UUID.fromString(value.substring("/tpa accept ".length()));
        assertEquals(ClickEvent.runCommand("/tpa accept " + id), event);
        assertEquals(ClickEvent.runCommand("/tpa deny " + id), deny.clickEvent());
        return id;
    }

    @Test
    void previousButtonsCannotAcceptOrDenyTheNextInvitationFromTheSamePlayer() throws Exception {
        await(service.request(alice, bob, false));
        var old = invitation(false);
        assertTrue(await(service.respond(bob, false, old)).contains("已拒绝"));
        await(service.request(alice, bob, false));
        assertTrue(await(service.respond(bob, true, old)).contains("已过期"));
        assertTrue(await(service.respond(bob, false, old)).contains("已过期"));
        assertTrue(await(service.respond(bob, false)).contains("已拒绝 Alice"));
        verify(execution, never()).teleportPlayer(any(), any(), any());
    }

    @Test
    void pendingRequestsExpireAtSixtySecondsWithoutRenewalByAnotherAttempt() throws Exception {
        service.close();
        Ticker clock = mock();
        try (var ticker = mockStatic(Ticker.class)) {
            ticker.when(Ticker::systemTicker).thenReturn(clock);
            service.initialize(plugin);
            await(service.request(alice, bob, false));
            when(clock.read()).thenReturn(TimeUnit.SECONDS.toNanos(59));
            assertTrue(await(service.request(alice, bob, true)).contains("已有"));
            when(clock.read()).thenReturn(TimeUnit.SECONDS.toNanos(60));
            assertTrue(await(service.respond(bob, true)).contains("已过期"));
            assertTrue(await(service.request(alice, bob, true)).contains("已向 Bob"));
            verify(execution, never()).teleportPlayer(any(), any(), any());
        }
    }

    @Test
    void neitherReconnectNorOldOfflineRequestsCanMoveAPlayer() throws Exception {
        await(service.request(alice, bob, false));
        var newBob = new FoliaOnlinePlayerRef(bob.uuid(), bob.name(), UUID.randomUUID());
        assertTrue(await(service.respond(newBob, true)).contains("没有待处理"));
        when(directory.isOnline(alice)).thenReturn(false);
        assertTrue(await(service.respond(bob, true)).contains("已离线"));
        var replacement = new FoliaOnlinePlayerRef(alice.uuid(), alice.name(), UUID.randomUUID());
        assertTrue(await(service.request(replacement, bob, false)).contains("已向 Bob"));
        when(directory.isOnline(replacement)).thenReturn(false);
        var other = new FoliaOnlinePlayerRef(UUID.randomUUID(), "其他玩家", UUID.randomUUID());
        assertTrue(await(service.request(other, bob, true)).contains("已向 Bob"));
        verify(execution, never()).teleportPlayer(any(), any(), any());
    }

    @Test
    void checksRecipientPermissionAndRechecksTheMovingPlayerOnAcceptance() throws Exception {
        when(second.hasPermission(TpaService.PERMISSION)).thenReturn(false);
        assertTrue(await(service.request(alice, bob, false)).contains("无法接收"));
        when(second.hasPermission(TpaService.PERMISSION)).thenReturn(true);
        await(service.request(alice, bob, false));
        when(first.hasPermission(TpaService.PERMISSION)).thenReturn(false);
        when(second.getLocation()).thenReturn(new Location(world, 0, 78, 3));
        assertTrue(await(service.respond(bob, true)).contains("未完成"));
        verify(first).sendMessage(contains("未完成"));
        assertFalse(transfer.isDone());
    }

    @Test
    void cancelledNotificationStillCompletesTheReceiversReply() throws Exception {
        await(service.request(alice, bob, false));
        doReturn(CompletableFuture.failedFuture(new CancellationException("玩家已离线")))
                .when(execution).runForPlayer(eq(alice), any());
        assertTrue(await(service.respond(bob, false)).contains("已拒绝 Alice"));
    }

    @Test
    void withdrawingAnAcceptanceCannotTeleportFromALatePositionReply() throws Exception {
        await(service.request(alice, bob, false));
        var position = new CompletableFuture<Optional<FoliaLocationSnapshot>>();
        doReturn(position).when(execution).supplyForPlayer(eq(bob), any());
        var acceptance = service.respond(bob, true).toCompletableFuture();
        assertTrue(acceptance.cancel(false));
        assertTrue(position.isCancelled());
        assertFalse(position.complete(Optional.of(new FoliaLocationSnapshot("世界", 7, 70, 7, 0, 0))));
        verify(execution, never()).teleportPlayer(any(), any(), any());
    }

    @Test
    void closeReleasesRequestsAndPendingEntityWork() throws Exception {
        await(service.request(alice, bob, false));
        var reply = new CompletableFuture<String>();
        doReturn(reply).when(execution).supplyForPlayer(eq(alice), any());
        var sending = service.request(bob, alice, false);
        service.close();
        service.close();
        assertTrue(reply.isCancelled());
        assertTrue(await(sending).contains("未发送"));
        service.initialize(plugin);
        assertTrue(await(service.respond(bob, true)).contains("没有待处理"));
        verify(execution, never()).teleportPlayer(any(), any(), any());
    }
}
