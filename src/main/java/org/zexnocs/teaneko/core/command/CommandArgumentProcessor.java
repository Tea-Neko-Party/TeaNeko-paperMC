package org.zexnocs.teaneko.core.command;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.exception.CommandDataTypeMismatchException;
import org.zexnocs.teaneko.core.command.interfaces.ICommandArgumentProcessor;
import org.zexnocs.teaneko.core.command.metadata.CommandArgumentPlan;
import org.zexnocs.teaneko.core.command.metadata.CommandArgumentPlan.Argument;
import org.zexnocs.teaneko.core.logger.ILogger;

import java.lang.reflect.Parameter;
import java.util.*;

/**
 * 使用注册时解析的参数声明进行指令绑定和补全定位。类型处理器只接收当前请求的数据。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@Service("commandArgumentProcessor")
@RequiredArgsConstructor
public class CommandArgumentProcessor implements ICommandArgumentProcessor {
    private final ILogger logger;
    private final CommandArgumentTypeHandlerRegistry typeHandlerRegistry;

    /** {@inheritDoc} */
    @Override
    public Object @Nullable [] process(CommandArgumentPlan plan, String @Nullable [] args, CommandData<?> commandData)
            throws CommandDataTypeMismatchException {
        var match = new Match(plan, args, commandData, logger, typeHandlerRegistry);
        var output = new Object[plan.arguments().size()];
        return match.bind(0, 0, output) ? output : null;
    }

    /** {@inheritDoc} */
    @Override
    public List<Parameter> findCompletionParameters(CommandArgumentPlan plan, String @Nullable [] committedArgs,
                                                    CommandData<?> commandData)
            throws CommandDataTypeMismatchException {
        var match = new Match(plan, committedArgs, commandData, logger, typeHandlerRegistry);
        var candidates = new LinkedHashSet<Parameter>();
        match.collect(0, 0, candidates, new HashSet<>());
        return List.copyOf(candidates);
    }

    /**
     * 一次请求独占的匹配环境。回溯只移动声明索引与输入索引，不修改共享的指令定义。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private static final class Match {
        private final ILogger logger;
        private final CommandArgumentTypeHandlerRegistry typeHandlerRegistry;
        private final List<Argument> parameters;
        private final String[] args;
        private final CommandData<?> data;

        private Match(CommandArgumentPlan plan, String @Nullable [] args, CommandData<?> data,
                      ILogger logger, CommandArgumentTypeHandlerRegistry typeHandlerRegistry)
                throws CommandDataTypeMismatchException {
            this.logger = logger;
            this.typeHandlerRegistry = typeHandlerRegistry;
            this.parameters = plan.arguments();
            // 执行和补全先验证整份声明，错误客户端不能触发任何类型处理器。
            for (var parameter : parameters) {
                if (parameter.context() && (parameter.contextType() == null
                        || !parameter.contextType().isInstance(data.getRawData()))) {
                    throw new CommandDataTypeMismatchException();
                }
            }
            this.args = args == null ? new String[0] : args;
            this.data = data;
        }

        /**
         * 为后续普通参数保留输入。默认值不消耗输入，显式值优先按声明顺序绑定。
         */
        private boolean bind(int index, int offset, Object[] output) {
            if (index == parameters.size()) {
                return true;
            }
            var parameter = parameters.get(index);
            if (parameter.context()) {
                output[index] = data;
                return bind(index + 1, offset, output);
            }
            if (parameter.list()) {
                return bindList(parameter, offset, output);
            }

            int remaining = args.length - offset;
            String fallback = parameter.defaultValue();
            boolean reserveInput = remaining <= parameter.followingScalars();
            if (reserveInput && fallback != null) {
                output[index] = defaultValue(parameter, fallback);
                if (output[index] != null && bind(index + 1, offset, output)) {
                    return true;
                }
            }
            if (remaining == 0) {
                return false;
            }
            output[index] = convert(parameter, args[offset]);
            if (output[index] != null) {
                return bind(index + 1, offset + 1, output);
            }
            if (reserveInput || fallback == null) {
                return false;
            }
            output[index] = defaultValue(parameter, fallback);
            return output[index] != null && bind(index + 1, offset, output);
        }

        /**
         * 从最长可转换前缀向短列表回溯。只在后续参数能匹配时复制最终列表。
         */
        private boolean bindList(Argument parameter, int offset, Object[] output) {
            int limit = args.length - parameter.followingScalars();
            if (limit < offset) {
                return false;
            }
            var values = new ArrayList<>(limit - offset);
            for (int i = offset; i < limit; i++) {
                var value = convert(parameter, args[i]);
                if (value == null) {
                    break;
                }
                values.add(value);
            }
            int index = parameter.index();
            for (int size = values.size(); size > 0; size--) {
                if (bind(index + 1, offset + size, output)) {
                    output[index] = size == values.size() ? values : new ArrayList<>(values.subList(0, size));
                    return true;
                }
            }
            String fallback = parameter.defaultValue();
            if (fallback == null) {
                output[index] = List.of();
            } else {
                var value = defaultValue(parameter, fallback);
                if (value == null) {
                    return false;
                }
                output[index] = List.of(value);
            }
            return bind(index + 1, offset, output);
        }

        /**
         * 枚举光标可能对应的所有参数。可选参数与列表可跳过，每对索引只访问一次。
         */
        private void collect(int index, int offset, Set<Parameter> result, Set<ParameterCursor> visited) {
            if (index == parameters.size() || !visited.add(new ParameterCursor(index, offset))) {
                return;
            }
            var parameter = parameters.get(index);
            if (parameter.context()) {
                collect(index + 1, offset, result, visited);
                return;
            }
            if (offset == args.length) {
                result.add(parameter.parameter());
            } else if (parameter.list()) {
                int end = offset;
                while (end < args.length && convert(parameter, args[end]) != null) {
                    end++;
                }
                if (end == args.length) {
                    result.add(parameter.parameter());
                }
                for (int next = offset + 1; next <= end; next++) {
                    collect(index + 1, next, result, visited);
                }
            } else if (convert(parameter, args[offset]) != null) {
                collect(index + 1, offset + 1, result, visited);
            }
            if (parameter.list() || parameter.defaultValue() != null) {
                collect(index + 1, offset, result, visited);
            }
        }

        /**
         * 默认值也经过同一类型处理器。声明错误需要报告，普通输入不匹配则允许继续回溯。
         */
        private @Nullable Object defaultValue(Argument parameter, String fallback) {
            var value = convert(parameter, fallback);
            if (value == null) {
                logger.errorWithReport(Match.class.getName(),
                        "指令参数 %s 的默认值 %s 无法转换为 %s。".formatted(
                                parameter.parameter().getName(), fallback, parameter.valueType().getName()));
            }
            return value;
        }

        /**
         * 内置类型优先，扩展类型通过已注册的处理器按当前上下文转换。
         */
        private @Nullable Object convert(Argument parameter, String input) {
            Class<?> type = parameter.valueType();
            if (type == String.class) {
                return input;
            }
            if (type == boolean.class || type == Boolean.class) {
                if ("true".equalsIgnoreCase(input)) {
                    return true;
                }
                return "false".equalsIgnoreCase(input) ? Boolean.FALSE : null;
            }
            if (type.isEnum()) {
                return parameter.enumValues().get(input);
            }
            try {
                if (type == int.class || type == Integer.class) {
                    return Integer.parseInt(input);
                }
                if (type == long.class || type == Long.class) {
                    return Long.parseLong(input);
                }
                if (type == float.class || type == Float.class) {
                    return Float.parseFloat(input);
                }
                if (type == double.class || type == Double.class) {
                    return Double.parseDouble(input);
                }
            } catch (NumberFormatException mismatch) {
                return null;
            }
            try {
                return typeHandlerRegistry.findHandler(type)
                        .flatMap(handler -> handler.parse(input, data))
                        .orElse(null);
            } catch (RuntimeException exception) {
                logger.warn(Match.class.getName(),
                        "指令参数类型处理器转换失败：" + type.getName(), exception);
                return null;
            }
        }
    }

    /**
     * 补全遍历中已访问的方法参数与用户输入位置。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record ParameterCursor(int parameterIndex, int argumentIndex) {
    }
}
