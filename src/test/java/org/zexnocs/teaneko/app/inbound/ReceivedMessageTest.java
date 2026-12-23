package org.zexnocs.teaneko.app.inbound;

import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.client.tools.IMessageSenderTools;
import org.zexnocs.teaneko.app.client.tools.ITeaNekoToolbox;
import org.zexnocs.teaneko.app.command.TeaNekoCommandConverter;
import org.zexnocs.teaneko.app.command.TeaNekoCommandErrorHandler;
import org.zexnocs.teaneko.app.message.DefaultTeaNekoContentListBuilder;
import org.zexnocs.teaneko.app.message.TeaNekoMessageData;
import org.zexnocs.teaneko.app.message.TeaNekoUserData;
import org.zexnocs.teaneko.app.message.api.ITeaNekoContent;
import org.zexnocs.teaneko.app.message.api.TeaNekoMessageType;
import org.zexnocs.teaneko.app.message.api.content.IAtTeaNekoContentPart;
import org.zexnocs.teaneko.app.message.api.content.IReplyTeaNekoContentPart;
import org.zexnocs.teaneko.app.response.api.IMessageSendResponseData;
import org.zexnocs.teaneko.app.sender.api.sender_box.IEasyMessageSenderBuilder;
import org.zexnocs.teaneko.app.sender.api.sender_box.IForwardMessageSenderBuilder;
import org.zexnocs.teaneko.app.utils.TeaNekoScopeService;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证历史消息独立使用、收件路由和指令回复的完成时机。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ReceivedMessageTest {
    private final ITeaNekoClient client = mock(ITeaNekoClient.class);
    private final IMessageSenderTools tools = mock(IMessageSenderTools.class, CALLS_REAL_METHODS);
    private final IEasyMessageSenderBuilder reply = mock(IEasyMessageSenderBuilder.class, CALLS_REAL_METHODS);
    private final TeaNekoUserData user = new TeaNekoUserData(
            UUID.randomUUID(), "member", "成员", CommandPermission.MEMBER, "group");

    @Test
    void buildsRepliesFromHistoryWithoutAnyClient() {
        var history = new TeaNekoMessageData(Instant.EPOCH, "original", List.of(), TeaNekoMessageType.GROUP,
                "test-group@group", user);
        when(reply.getRepliedData()).thenReturn(history);
        var content = DefaultTeaNekoContentListBuilder.builder();
        when(reply.getMessageListBuilder()).thenReturn(content);
        reply.addAtReplyTextMessage("收到");
        var parts = content.build();
        assertEquals(List.of("reply", "at", "text"), parts.stream().map(ITeaNekoContent::getType).toList());
        assertEquals("original", assertInstanceOf(IReplyTeaNekoContentPart.class,
                parts.getFirst().getContentPart()).getId());
        assertEquals("member", assertInstanceOf(IAtTeaNekoContentPart.class, parts.get(1).getContentPart()).getId());
        verifyNoInteractions(client);
    }

    @Test
    void normalAndForwardRepliesUseTheReceivingClientAndSelectedEnvironment() {
        var message = incoming();
        var forwarded = mock(IForwardMessageSenderBuilder.class);
        doReturn(reply).when(tools).getEasyBuilder("default", message);
        doReturn(forwarded).when(tools).getForwardBuilder("default", message);
        var otherReply = mock(IEasyMessageSenderBuilder.class);
        var otherForward = mock(IForwardMessageSenderBuilder.class);
        doReturn(otherReply).when(tools).getEasyBuilder("other", message);
        doReturn(otherForward).when(tools).getForwardBuilder("other", message);

        assertSame(reply, message.getMessageSender());
        assertSame(forwarded, message.getForwardMessageSender());
        assertSame(otherReply, message.getMessageSender("other"));
        assertSame(otherForward, message.getForwardMessageSender("other"));
    }

    @Test
    void convertsTheReceivedMessageWithoutMutatingItAndWaitsForErrorFeedback() throws Exception {
        var message = incoming();
        var converter = new TeaNekoCommandConverter(mock(TeaNekoScopeService.class));
        var command = converter.__parse(new TeaNekoMessageReceiveEvent<>(message).getData());
        assertNotNull(command);
        assertEquals("/help", command.getBody());
        assertArrayEquals(new String[]{"2"}, command.getArgs());
        assertSame(message, command.getRawData());
        assertEquals(3, message.getMessages().size());
        assertEquals(client.getClass(), command.getClientClass());
        assertEquals(user.getUuid().toString(), command.getSenderId());
        assertEquals(CommandScope.GROUP, command.getScope());
        assertEquals(message.getScopeId(), command.getScopeId());

        var logger = mock(ILogger.class);
        var receipt = new CompletableFuture<IMessageSendResponseData>();
        doReturn(reply).when(tools).getEasyBuilder("default", message);
        when(reply.getRepliedData()).thenReturn(message);
        when(reply.getMessageListBuilder()).thenReturn(DefaultTeaNekoContentListBuilder.builder());
        doReturn(new TaskFuture<>(logger, "指令回复", receipt)).when(reply).sendWithFuture();
        var branch = new TaskScope<String>();
        var feedback = branch.where("指令").call(() -> new TeaNekoCommandErrorHandler(logger)
                .handleNoPermission(command).thenApply(ignored -> branch.orElse("空"))).toCompletableFuture();
        assertFalse(feedback.isDone());
        branch.where("平台").run(() -> receipt.complete(() -> "feedback"));
        assertEquals("指令", feedback.get(3, TimeUnit.SECONDS));
        verify(reply).sendWithFuture();
    }

    @Test
    void cancellingTheReplyStageWithdrawsTheActualReceipt() {
        var receipt = new CompletableFuture<IMessageSendResponseData>();
        var logger = mock(ILogger.class);
        doReturn(new TaskFuture<>(logger, "指令回复", receipt)).when(reply).sendWithFuture();
        try {
            assertTrue(reply.send().toCompletableFuture().cancel(false));
            assertTrue(receipt.isCancelled());
            verifyNoInteractions(logger);
        } finally {
            receipt.cancel(false);
        }
    }

    private TeaNekoReceivedMessage incoming() {
        var toolbox = mock(ITeaNekoToolbox.class);
        when(client.getTeaNekoToolbox()).thenReturn(toolbox);
        when(toolbox.getMessageSenderTools()).thenReturn(tools);
        return TeaNekoReceivedMessage.builder()
                .client(client)
                .time(Instant.EPOCH)
                .scopeId("test-group@group")
                .messageId("original")
                .messageType(TeaNekoMessageType.GROUP)
                .userData(user)
                .messages(DefaultTeaNekoContentListBuilder.builder()
                        .addReply("previous").addAt("bot").addText("/help 2").build())
                .build();
    }
}
