package org.zexnocs.teaneko.app.config;

import lombok.Getter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.app.client.api.IClient;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.client.tools.IMessageSenderTools;
import org.zexnocs.teaneko.app.client.tools.ITeaNekoToolbox;
import org.zexnocs.teaneko.app.inbound.TeaNekoReceivedMessage;
import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.app.sender.api.sender_box.IEasyMessageSenderBuilder;
import org.zexnocs.teaneko.app.sender.api.sender_box.IForwardMessageSenderBuilder;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.database.configdata.interfaces.IConfigDataQueryService;
import org.zexnocs.teaneko.core.database.configdata.interfaces.IConfigDataService;
import org.zexnocs.teaneko.core.database.configdata.scanner.ConfigManager;
import org.zexnocs.teaneko.core.database.configdata.scanner.ConfigManagerScanner;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.scanner.BeanScanner;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 验证配置指令按收件客户端选择作用域，反馈与真实发送阶段保持一致。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class ConfigMessageTest {
    private final AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext();
    private final ConfiguredClient client = new ConfiguredClient();
    private final IMessageSenderTools tools = mock(IMessageSenderTools.class);
    private final BeanScanner beans = spy(new BeanScanner(context));
    private final TeaNekoConfigNamespaceScanner namespaces = new TeaNekoConfigNamespaceScanner(beans);
    private final ConfigManagerScanner managers = mock(ConfigManagerScanner.class);
    private final IConfigDataService data = mock(IConfigDataService.class);
    private final IConfigDataQueryService queries = mock(IConfigDataQueryService.class);
    private final TeaNekoConfigCommand config = new TeaNekoConfigCommand(
            mock(ILogger.class), managers, namespaces, data, queries);
    private final TeaNekoReceivedMessage message = TeaNekoReceivedMessage.builder().client(client).build();
    private final CommandData<ITeaNekoReceivedMessage> command = CommandData.<ITeaNekoReceivedMessage>builder()
            .scope(CommandScope.GROUP).scopeId("test-group@group").rawData(message).build();

    @BeforeEach
    void start() {
        context.registerBean(ConfiguredClient.class, () -> client);
        context.refresh();
        when(client.getTeaNekoToolbox().getMessageSenderTools()).thenReturn(tools);
        namespaces.init();
    }

    @AfterEach
    void close() {
        context.close();
    }

    @Test
    void scansOnceAndKeepsClientAndScopeSpecificNamesSeparate() {
        var group = namespaces.forClient(client, CommandScope.GROUP);
        assertEquals(List.of(TeaNekoConfigNamespaces.GENERAL, "shared", TeaNekoConfigNamespaces.GROUP,
                "group-only"), group);
        assertThrows(UnsupportedOperationException.class, group::clear);
        assertEquals(List.of(TeaNekoConfigNamespaces.GENERAL, "shared", TeaNekoConfigNamespaces.PRIVATE,
                "private-only"), namespaces.forClient(client, CommandScope.PRIVATE));
        assertEquals(List.of(TeaNekoConfigNamespaces.GENERAL, "shared"),
                namespaces.forClient(client, CommandScope.OTHER));
        assertEquals(List.of(TeaNekoConfigNamespaces.GENERAL, TeaNekoConfigNamespaces.GROUP),
                namespaces.forClient(mock(ITeaNekoClient.class), CommandScope.GROUP));
        verify(beans).getBeansWithAnnotationAndInterface(ConfigNamespace.class, ITeaNekoClient.class);
    }

    @Test
    void segmentedForwardWaitsForDeliveryAndPropagatesFailure() throws Exception {
        var entries = List.of("配置一", "配置二");
        when(queries.queryAllConfigManagerDetailsInObject(
                namespaces.forClient(client, CommandScope.GROUP), command.getScopeId())).thenReturn(entries);
        var forward = mock(IForwardMessageSenderBuilder.class, RETURNS_SELF);
        var delivery = new CompletableFuture<Void>();
        when(tools.getForwardBuilder(message)).thenReturn(forward);
        when(forward.sendByPart(10)).thenReturn(delivery);
        var result = config.queryCurrentConfig(command, "").toCompletableFuture();
        assertFalse(result.isDone());
        verify(forward).addBotAllText(entries);
        verify(tools, never()).getEasyBuilder(message);
        var failure = new IllegalStateException("分段发送失败");
        delivery.completeExceptionally(failure);
        assertSame(failure, assertThrows(ExecutionException.class,
                () -> result.get(3, TimeUnit.SECONDS)).getCause());
    }

    @Test
    void mapsConfigurationErrorsButNeverReportsTransportFailuresAsConfigurationErrors() throws Exception {
        var manager = mock(ConfigManager.class);
        var reply = mock(IEasyMessageSenderBuilder.class);
        when(tools.getEasyBuilder(message)).thenReturn(reply);
        when(managers.getConfigManager("rule")).thenReturn(manager);
        doThrow(new IndexOutOfBoundsException()).when(data)
                .removeFromRuleConfigListFiled(manager, command.getScopeId(), "entries", 7);
        var delivery = new CompletableFuture<Void>();
        when(reply.sendReplyMessage("配置字段 entries 的索引超出范围喵。")).thenReturn(delivery);
        var result = config.removeFromConfigList(command, "rule", "entries", 7).toCompletableFuture();
        assertFalse(result.isDone());
        delivery.complete(null);
        result.get(3, TimeUnit.SECONDS);

        var failure = new IllegalArgumentException("平台拒绝发送");
        when(reply.sendReplyMessage("配置 rule 的配置字段 entries 已清空喵。")).thenThrow(failure);
        assertSame(failure, assertThrows(IllegalArgumentException.class,
                () -> config.clearFromConfigList(command, "rule", "entries")));
        verify(data).clearRuleConfigListFiled(manager, command.getScopeId(), "entries");
        verify(reply, times(2)).sendReplyMessage(anyString());
    }

    /**
     * 提供普通、群聊和私聊三组声明，群聊中故意重复通用标识。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Getter
    @ConfigNamespace(generalNamespace = "shared", privateNamespace = "private-only",
            groupNamespace = {"shared", "group-only"})
    private static final class ConfiguredClient implements ITeaNekoClient {
        private final String clientId = "test";
        private final IClient client = mock(IClient.class);
        private final ITeaNekoToolbox teaNekoToolbox = mock(ITeaNekoToolbox.class);
    }
}
