package org.zexnocs.teaneko.core.command;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.core.command.event.CommandDispatchEvent;
import org.zexnocs.teaneko.core.command.event.CommandExecuteEvent;
import org.zexnocs.teaneko.core.command.exception.CommandDataTypeMismatchException;
import org.zexnocs.teaneko.core.command.interfaces.*;
import org.zexnocs.teaneko.core.command.metadata.CommandArgumentPlan;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.core.event.interfaces.IEventService;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;

/**
 * 以可观察的异步阶段完成指令查找、权限校验、事件通知和方法执行。
 *
 * @author zExNocs
 * @date 2026/12/21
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
        var event = new CommandDispatchEvent(this::dispatchAfterEvent, data, errorHandler, helpSubCommandHandler);
        return event.completionAfter(eventService.pushEventWithFuture(event));
    }

    /**
     * 分发事件未被取消时，在同一事件线程继续匹配。使用监听器最后选定的反馈与帮助处理器。
     *
     * @param event 监听器处理后的指令事件
     * @return 分发或指令执行完成阶段
     */
    private CompletionStage<Void> dispatchAfterEvent(CommandDispatchEvent event) {
        var data = event.getData();
        var errors = event.getErrorHandler();
        var help = event.getHelpSubCommandHandler();
        var mapData = commandScanner.match(data);
        if (mapData == null) {
            return feedback(errors, data, ICommandErrorHandler::handleMethodNotFound);
        }
        var declaration = mapData.getCommandAnnotation();
        if (!declaration.enable()) {
            return feedback(errors, data, ICommandErrorHandler::handleCommandClosed);
        }
        String[] args = data.getArgs();
        if (declaration.mode() == Command.CommandMode.PREFIX && args.length > 0) {
            if (help != null) {
                for (String helpKey : help.getHelpCommandKey()) {
                    if (args[0].equalsIgnoreCase(helpKey)) {
                        return help.handleSubHelp(data, mapData, Arrays.copyOfRange(args, 1, args.length));
                    }
                }
            }
            var pair = mapData.getSubCommand(args[0]);
            if (pair != null) {
                Object[] processed = processArguments(
                        mapData.getArgumentPlans().get(pair.getSecond()), Arrays.copyOfRange(args, 1, args.length), data
                );
                if (processed == null) {
                    return feedback(errors, data, ICommandErrorHandler::handleArgsError);
                }
                return executeSubCommand(data, mapData, pair.getFirst(), pair.getSecond(), processed, errors);
            }
        }

        Method method = mapData.getDefaultCommandMethod();
        var defaultCommand = mapData.getDefaultCommandAnnotation();
        if (method == null || defaultCommand == null) {
            return feedback(errors, data, ICommandErrorHandler::handleMethodNotFound);
        }
        Object[] processed = processArguments(mapData.getArgumentPlans().get(method), args, data);
        if (processed == null) {
            return feedback(errors, data, ICommandErrorHandler::handleArgsError);
        }
        if (!scopeManager.inScope(declaration, defaultCommand, data)) {
            return feedback(errors, data, ICommandErrorHandler::handleNotInScope);
        }
        if (!permissionManager.hasPermission(declaration, defaultCommand, data)) {
            return feedback(errors, data, ICommandErrorHandler::handleNoPermission);
        }
        return pushExecuteEvent(data, mapData, null, method, processed);
    }

    /** 子指令在绑定参数后独立复核作用域和权限。 */
    private CompletionStage<Void> executeSubCommand(
            CommandData<?> data, CommandMapData mapData, SubCommand subCommand, Method method,
            Object[] args, @Nullable ICommandErrorHandler errors) {
        if (!scopeManager.inScope(mapData.getCommandAnnotation(), subCommand, data)) {
            return feedback(errors, data, ICommandErrorHandler::handleNotInScope);
        }
        if (!permissionManager.hasPermission(mapData.getCommandAnnotation(), subCommand, data)) {
            return feedback(errors, data, ICommandErrorHandler::handleNoPermission);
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

    /** 监听器清除处理器时仍然拒绝执行，只跳过该次错误反馈。 */
    private static CompletionStage<Void> feedback(
            @Nullable ICommandErrorHandler handler, CommandData<?> data,
            BiFunction<ICommandErrorHandler, CommandData<?>, CompletionStage<Void>> action) {
        return handler == null ? CompletableFuture.completedFuture(null) : action.apply(handler, data);
    }

    /** 参数不兼容和客户端类型不匹配都交由指令错误处理器反馈。 */
    private Object @Nullable [] processArguments(CommandArgumentPlan plan, String[] args, CommandData<?> data) {
        try {
            return argumentProcessor.process(plan, args, data);
        } catch (CommandDataTypeMismatchException exception) {
            return null;
        }
    }

    /** 执行事件的通知和方法自身的完成阶段都属于本次指令。 */
    private CompletionStage<Void> pushExecuteEvent(
            CommandData<?> data,
            CommandMapData mapData,
            @Nullable String subCommand,
            Method method,
            Object[] args) {
        CommandExecuteEvent event = new CommandExecuteEvent(
                commandExecutor, data, mapData, subCommand, method, args
        );
        return event.completionAfter(eventService.pushEventWithFuture(event));
    }
}
