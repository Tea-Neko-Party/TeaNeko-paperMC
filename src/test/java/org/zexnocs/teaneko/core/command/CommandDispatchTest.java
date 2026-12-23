package org.zexnocs.teaneko.core.command;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.autoconfigure.AutoConfigurationPackages;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.zexnocs.teaneko.core.actuator.task.TaskScope;
import org.zexnocs.teaneko.core.actuator.task.TaskStageScanner;
import org.zexnocs.teaneko.core.actuator.task.TaskTestContext;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.event.CommandDispatchEvent;
import org.zexnocs.teaneko.core.command.interfaces.*;
import org.zexnocs.teaneko.core.event.EventService;
import org.zexnocs.teaneko.core.event.core.EventHandler;
import org.zexnocs.teaneko.core.event.core.EventHandlerScanner;
import org.zexnocs.teaneko.core.event.core.EventListener;
import org.zexnocs.teaneko.core.event.core.EventScanner;
import org.zexnocs.teaneko.core.scanner.ClassScanner;

import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * 从指令分发入口验证正则匹配后的客户端类型、作用域、权限与执行事件。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class CommandDispatchTest {
    @Test
    void regexpHonorsContextScopeAndPermissionBeforeExecuting() throws Exception {
        ICommandScopeManager scopes = mock();
        ICommandPermissionManager permissions = mock();
        ICommandErrorHandler errors = mock();
        IHelpSubCommandHandler help = mock();
        var data = CommandData.builder().body("sample").args(new String[]{"42"}).rawData("输入").build();
        var wrong = CommandData.builder().body("sample").args(new String[]{"42"}).rawData(42).build();
        when(scopes.inScope(any(), any(DefaultCommand.class), same(data))).thenReturn(false, true, true);
        when(permissions.hasPermission(any(), any(DefaultCommand.class), same(data))).thenReturn(false, true);
        when(errors.handleNotInScope(data)).thenReturn(CompletableFuture.completedFuture(null));
        when(errors.handleNoPermission(data)).thenReturn(CompletableFuture.completedFuture(null));
        when(errors.handleArgsError(wrong)).thenReturn(CompletableFuture.completedFuture(null));

        try (var context = TaskTestContext.create()) {
            initialize(context, scopes, permissions);
            var dispatcher = context.getBean(ICommandDispatcher.class);
            var command = context.getBean(RegexpCommand.class);

            dispatcher.dispatch(data, errors, help).toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(0, command.calls.get());
            verify(errors).handleNotInScope(data);
            verifyNoInteractions(permissions);

            dispatcher.dispatch(data, errors, help).toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(0, command.calls.get());
            verify(errors).handleNoPermission(data);

            dispatcher.dispatch(wrong, errors, help).toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(0, command.calls.get());
            verify(errors).handleArgsError(wrong);

            dispatcher.dispatch(data, errors, help).toCompletableFuture().get(3, TimeUnit.SECONDS);
            assertEquals(1, command.calls.get());
            verifyNoInteractions(help);
        }
    }

    @Test
    void dispatchEventCancelsOrReplacesFeedbackAndKeepsItsCompletion() throws Exception {
        ICommandErrorHandler original = mock();
        ICommandErrorHandler replacement = mock();
        IHelpSubCommandHandler help = mock();
        var cancelled = CommandData.builder().body("cancel").args(new String[0]).rawData("取消").build();
        var unknown = CommandData.builder().body("unknown").args(new String[0]).rawData("错误").build();
        var muted = CommandData.builder().body("sample").args(new String[]{"42"}).rawData("静默").build();
        ICommandScopeManager scopes = mock();
        ICommandPermissionManager permissions = mock();
        when(scopes.inScope(any(), any(DefaultCommand.class), same(muted))).thenReturn(true);
        var listener = new DispatchListener(replacement);
        var started = new CompletableFuture<Void>();
        var feedback = new CompletableFuture<Void>();
        when(replacement.handleMethodNotFound(unknown)).thenAnswer(invocation -> {
            started.complete(null);
            return feedback;
        });

        try (var context = TaskTestContext.create()) {
            context.registerBean(DispatchListener.class, () -> listener);
            initialize(context, scopes, permissions);
            var dispatcher = context.getBean(ICommandDispatcher.class);
            var cancelledResult = dispatcher.dispatch(cancelled, original, help).toCompletableFuture();
            listener.cancelled.get(3, TimeUnit.SECONDS);
            assertFalse(cancelledResult.isDone());
            listener.cancellationFeedback.complete(null);
            cancelledResult.get(3, TimeUnit.SECONDS);
            verifyNoInteractions(original, replacement, help);

            var branch = new TaskScope<String>();
            var dispatch = branch.where("原始指令").call(() -> dispatcher.dispatch(unknown, original, help));
            var callback = dispatch.handle((ignored, failure) -> branch.orElse("空"));
            var pending = dispatch.toCompletableFuture();
            started.get(3, TimeUnit.SECONDS);
            assertFalse(pending.isDone());
            var cause = new IllegalStateException("反馈失败");
            branch.where("外部反馈").run(() -> feedback.completeExceptionally(cause));
            var failure = assertThrows(ExecutionException.class, () -> pending.get(3, TimeUnit.SECONDS));
            assertSame(cause, failure.getCause());
            assertEquals("原始指令", callback.toCompletableFuture().get(3, TimeUnit.SECONDS));

            dispatcher.dispatch(muted, original, help).toCompletableFuture().get(3, TimeUnit.SECONDS);
            verify(permissions).hasPermission(any(), any(DefaultCommand.class), same(muted));
            assertEquals(0, context.getBean(RegexpCommand.class).calls.get());
            assertEquals(3, listener.calls.get());
            verify(replacement).handleMethodNotFound(unknown);
            verifyNoMoreInteractions(replacement);
            verifyNoInteractions(original, help);
        } finally {
            listener.cancellationFeedback.cancel(false);
            feedback.cancel(false);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void withdrawalReachesTheStageReturnedByTheCommand(boolean timeout) throws Exception {
        ICommandScopeManager scopes = mock();
        ICommandPermissionManager permissions = mock();
        var data = CommandData.builder().body("sample").args(new String[]{"42"}).rawData("真实执行").build();
        when(scopes.inScope(any(), any(DefaultCommand.class), same(data))).thenReturn(true);
        when(permissions.hasPermission(any(), any(DefaultCommand.class), same(data))).thenReturn(true);
        var operation = new CompletableFuture<Void>();
        var withdrawn = operation.handle((ignored, failure) -> operation.isCancelled());
        try (var context = TaskTestContext.create()) {
            initialize(context, scopes, permissions);
            var command = context.getBean(RegexpCommand.class);
            command.result = operation;
            var result = context.getBean(ICommandDispatcher.class).dispatch(data, mock(), mock())
                    .toCompletableFuture();
            command.entered.get(2, TimeUnit.SECONDS);
            if (timeout) {
                result.orTimeout(0, TimeUnit.SECONDS);
                var failure = assertThrows(ExecutionException.class, () -> result.get(2, TimeUnit.SECONDS));
                assertInstanceOf(TimeoutException.class, failure.getCause());
            } else {
                assertTrue(result.cancel(false));
            }
            assertTrue(withdrawn.get(2, TimeUnit.SECONDS));
            assertEquals(1, command.calls.get());
        } finally {
            operation.complete(null);
        }
    }

    @Test
    void anErrorReplyReturnedAfterCancellationIsWithdrawn() throws Exception {
        ICommandErrorHandler errors = mock();
        var data = CommandData.builder().body("unknown").args(new String[0]).rawData("处理中").build();
        var started = new CompletableFuture<Void>();
        var release = new CountDownLatch(1);
        var feedback = new CompletableFuture<Void>();
        var withdrawn = feedback.handle((ignored, failure) -> feedback.isCancelled());
        when(errors.handleMethodNotFound(data)).thenAnswer(call -> {
            started.complete(null);
            try {
                assertTrue(release.await(5, TimeUnit.SECONDS));
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            return feedback;
        });
        try (var context = TaskTestContext.create()) {
            initialize(context, mock(), mock());
            var result = context.getBean(ICommandDispatcher.class).dispatch(data, errors, mock())
                    .toCompletableFuture();
            try {
                started.get(2, TimeUnit.SECONDS);
                assertTrue(result.cancel(false));
                release.countDown();
                assertTrue(withdrawn.get(2, TimeUnit.SECONDS));
            } finally {
                release.countDown();
                feedback.complete(null);
            }
        }
    }

    private static void initialize(AnnotationConfigApplicationContext context,
                                   ICommandScopeManager scopes, ICommandPermissionManager permissions) {
        AutoConfigurationPackages.register(context, CommandDispatchEvent.class.getPackageName());
        context.registerBean(ICommandScopeManager.class, () -> scopes);
        context.registerBean(ICommandPermissionManager.class, () -> permissions);
        context.register(ClassScanner.class, EventScanner.class, EventHandlerScanner.class, EventService.class,
                CommandScanner.class, CommandArgumentTypeHandlerRegistry.class, CommandArgumentProcessor.class,
                CommandDispatcher.class, CommandExecutor.class, RegexpCommand.class);
        context.refresh();
        context.getBean(TaskStageScanner.class).init();
        context.getBean(EventScanner.class).init();
        context.getBean(EventHandlerScanner.class).init();
        context.getBean(CommandScanner.class).init();
    }

    /**
     * 记录分发次数，验证继续执行不会再次发布同一个分发事件。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @EventListener
    public static class DispatchListener {
        private final ICommandErrorHandler replacement;
        private final CompletableFuture<Void> cancelled = new CompletableFuture<>();
        private final CompletableFuture<Void> cancellationFeedback = new CompletableFuture<>();
        private final AtomicInteger calls = new AtomicInteger();

        DispatchListener(ICommandErrorHandler replacement) {
            this.replacement = replacement;
        }

        /** @param event 进入匹配前可取消或替换反馈处理器的事件 */
        @EventHandler
        public void onDispatch(CommandDispatchEvent event) {
            calls.incrementAndGet();
            if (event.getData().getBody().equals("cancel")) {
                event.setCancelled(true);
                event.setCompletionStage(cancellationFeedback);
                cancelled.complete(null);
            } else if (event.getData().getBody().equals("sample")) {
                event.setErrorHandler(null);
                event.setHelpSubCommandHandler(null);
            } else {
                event.setErrorHandler(replacement);
            }
        }
    }

    /**
     * 统计经过真实事件链并执行默认方法的次数。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    @Command(value = "sample [0-9]+", mode = Command.CommandMode.REGEX)
    static class RegexpCommand {
        private final AtomicInteger calls = new AtomicInteger();
        private final CompletableFuture<Void> entered = new CompletableFuture<>();
        private volatile CompletionStage<Void> result = CompletableFuture.completedStage(null);

        /** @return 本次已完成的调用 */
        @DefaultCommand
        public CompletionStage<Void> execute(CommandData<String> data) {
            calls.incrementAndGet();
            entered.complete(null);
            return result;
        }
    }
}
