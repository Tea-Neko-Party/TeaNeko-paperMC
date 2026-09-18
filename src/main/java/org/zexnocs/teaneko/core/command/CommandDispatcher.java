package org.zexnocs.teaneko.core.command;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.core.command.event.CommandDispatchEvent;
import org.zexnocs.teaneko.core.command.event.CommandExecuteEvent;
import org.zexnocs.teaneko.core.command.exception.CommandDataTypeMismatchException;
import org.zexnocs.teaneko.core.command.interfaces.*;
import org.zexnocs.teaneko.core.event.interfaces.IEventService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/**
 * 以可观察的异步阶段完成指令查找、权限校验、事件通知和方法执行。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service
@RequiredArgsConstructor
public class CommandDispatcher implements ICommandDispatcher {
    private final ILogger logger;
    private final ICommandPermissionManager permissionManager;
    private final ICommandScopeManager scopeManager;
    private final ICommandExecutor commandExecutor;
    private final ICommandArgumentProcessor argumentProcessor;
    private final CommandScanner commandScanner;
    private final IEventService eventService;

    /**
     * 推送指令分发事件，并组合事件完成后的真实执行阶段。
     */
    @Override
    public CompletionStage<Void> dispatch(@NonNull CommandData<?> data,
                                          ICommandErrorHandler errorHandler,
                                          IHelpSubCommandHandler helpSubCommandHandler) {
        CommandDispatchEvent event = new CommandDispatchEvent(
                this, data, errorHandler, helpSubCommandHandler
        );
        return eventService.pushEventWithFuture(event)
                .finish()
                .thenCompose(ignored -> event.getCompletionStage());
    }

    /**
     * 在事件工作线程中执行实际指令匹配。
     *
     * @return 分发或指令执行完成阶段
     */
    public CompletionStage<Void> __dispatchForEvent(
            @NonNull CommandData<?> data,
            ICommandErrorHandler errorHandler,
            IHelpSubCommandHandler helpSubCommandHandler) {
        CommandMapData prefix = commandScanner.getPrefixCommand(data.getBody());
        if (prefix != null) {
            if (!prefix.getCommandAnnotation().enable()) {
                return errorHandler.handleCommandClosed(data);
            }
            return handlePrefix(data, prefix, errorHandler, helpSubCommandHandler);
        }

        StringBuilder body = new StringBuilder(data.getBody());
        for (String argument : data.getArgs()) {
            body.append(' ').append(argument);
        }
        for (String key : commandScanner.getRegexpCommandKeys()) {
            if (!body.toString().matches(key)) {
                continue;
            }
            CommandMapData regexp = commandScanner.getRegexpCommand(key);
            if (regexp == null) {
                continue;
            }
            if (!regexp.getCommandAnnotation().enable()) {
                return errorHandler.handleCommandClosed(data);
            }
            return handleRegexp(data, regexp, errorHandler);
        }
        return errorHandler.handleMethodNotFound(data);
    }

    private CompletionStage<Void> handlePrefix(
            CommandData<?> data,
            CommandMapData mapData,
            ICommandErrorHandler errorHandler,
            IHelpSubCommandHandler helpHandler) {
        String[] args = data.getArgs();
        if (args.length > 0) {
            for (String helpKey : helpHandler.getHelpCommandKey()) {
                if (args[0].equalsIgnoreCase(helpKey)) {
                    return helpHandler.handleSubHelp(
                            data, mapData, Arrays.copyOfRange(args, 1, args.length)
                    );
                }
            }
            var pair = mapData.getSubCommand(args[0]);
            if (pair != null) {
                Object[] processed = processArguments(
                        pair.getSecond(), Arrays.copyOfRange(args, 1, args.length), data
                );
                if (processed == null) {
                    return errorHandler.handleArgsError(data);
                }
                return executeSubCommand(
                        data, mapData, pair.getFirst(), pair.getSecond(), processed, errorHandler
                );
            }
        }

        Method method = mapData.getDefaultCommandMethod();
        if (method == null || mapData.getDefaultCommandAnnotation() == null) {
            return errorHandler.handleMethodNotFound(data);
        }
        Object[] processed = processArguments(method, args, data);
        if (processed == null) {
            return errorHandler.handleArgsError(data);
        }
        if (!scopeManager.inScope(
                mapData.getCommandAnnotation(), mapData.getDefaultCommandAnnotation(), data)) {
            return errorHandler.handleNotInScope(data);
        }
        if (!permissionManager.hasPermission(
                mapData.getCommandAnnotation(), mapData.getDefaultCommandAnnotation(), data)) {
            return errorHandler.handleNoPermission(data);
        }
        return pushExecuteEvent(data, mapData, null, method, processed);
    }

    private CompletionStage<Void> executeSubCommand(
            CommandData<?> data,
            CommandMapData mapData,
            SubCommand subCommand,
            Method method,
            Object[] args,
            ICommandErrorHandler errorHandler) {
        if (!scopeManager.inScope(mapData.getCommandAnnotation(), subCommand, data)) {
            return errorHandler.handleNotInScope(data);
        }
        if (!permissionManager.hasPermission(mapData.getCommandAnnotation(), subCommand, data)) {
            return errorHandler.handleNoPermission(data);
        }
        logger.info(getClass().getName(),
                "执行指令 %s 的子指令 %s，执行 ID：%s，权限：%s / %s".formatted(
                        data.getBody(), subCommand.value()[0], data.getSenderId(),
                        data.getPermission(),
                        subCommand.permission().equals(CommandPermission.DEFAULT)
                                ? mapData.getCommandAnnotation().permission()
                                : subCommand.permission()
                ));
        return pushExecuteEvent(data, mapData, subCommand.value()[0], method, args);
    }

    private CompletionStage<Void> handleRegexp(
            CommandData<?> data,
            CommandMapData mapData,
            ICommandErrorHandler errorHandler) {
        Method method = mapData.getDefaultCommandMethod();
        if (method == null || mapData.getDefaultCommandAnnotation() == null) {
            return errorHandler.handleMethodNotFound(data);
        }
        Class<?>[] types = method.getParameterTypes();
        Object[] args;
        if (types.length == 0) {
            args = new Object[0];
        } else if (types.length == 1 && types[0] == CommandData.class) {
            args = new Object[]{data};
        } else {
            return CompletableFuture.failedFuture(new IllegalArgumentException(
                    "正则指令只能没有参数或只接收 CommandData：" + method.toGenericString()
            ));
        }
        return pushExecuteEvent(data, mapData, null, method, args);
    }

    private Object[] processArguments(Method method, String[] args, CommandData<?> data) {
        try {
            return argumentProcessor.process(method, args, data);
        } catch (CommandDataTypeMismatchException exception) {
            return null;
        }
    }

    private CompletionStage<Void> pushExecuteEvent(
            CommandData<?> data,
            CommandMapData mapData,
            String subCommand,
            Method method,
            Object[] args) {
        CommandExecuteEvent event = new CommandExecuteEvent(
                commandExecutor, data, mapData, subCommand, method, args
        );
        return eventService.pushEventWithFuture(event)
                .finish()
                .thenCompose(ignored -> event.getCompletionStage());
    }

}
