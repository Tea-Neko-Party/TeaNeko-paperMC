package org.zexnocs.teaneko.core.command.metadata;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.data.util.Pair;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;

import java.lang.reflect.Method;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 指令映射与参数声明的不可变快照。多个别名指向同一方法时复用其解析结果。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
public class CommandMapData {
    @Getter
    private final Object command;
    @Getter
    private final Class<?> commandType;
    @Getter
    private final Command commandAnnotation;
    private final @Nullable Method defaultCommandMethod;
    private final @Nullable DefaultCommand defaultCommandAnnotation;
    private final Map<String, Pair<SubCommand, Method>> subCommandMap;
    /** 方法与参数声明的只读映射，子指令别名共享同一项。 */
    @Getter
    private final Map<Method, CommandArgumentPlan> argumentPlans;

    /**
     * 只在注册阶段读取方法参数，构造结束后不再依赖调用方持有的可变映射。
     */
    @Builder
    CommandMapData(Object command, Class<?> commandType, Command commandAnnotation,
                   @Nullable Method defaultCommandMethod,
                   @Nullable DefaultCommand defaultCommandAnnotation,
                   Map<String, Pair<SubCommand, Method>> subCommandMap) {
        this.command = command;
        this.commandType = commandType;
        this.commandAnnotation = commandAnnotation;
        this.defaultCommandMethod = defaultCommandMethod;
        this.defaultCommandAnnotation = defaultCommandAnnotation;
        this.subCommandMap = Map.copyOf(subCommandMap);
        var plans = new LinkedHashMap<Method, CommandArgumentPlan>();
        if (defaultCommandMethod != null) {
            var plan = new CommandArgumentPlan(defaultCommandMethod);
            if (commandAnnotation.mode() == Command.CommandMode.REGEX) {
                var parameters = plan.arguments();
                if (!parameters.isEmpty() && (parameters.size() != 1 || !parameters.getFirst().context()
                        || parameters.getFirst().valueType() != CommandData.class)) {
                    throw new IllegalStateException("正则指令只能没有参数或只接收 CommandData："
                            + defaultCommandMethod.toGenericString());
                }
            }
            plans.put(defaultCommandMethod, plan);
        }
        for (var subCommand : this.subCommandMap.values()) {
            plans.computeIfAbsent(subCommand.getSecond(), CommandArgumentPlan::new);
        }
        this.argumentPlans = Map.copyOf(plans);
    }

    /** @return 默认方法，只有子指令时为空 */
    public @Nullable Method getDefaultCommandMethod() {
        return defaultCommandMethod;
    }

    /** @return 默认方法的声明，只有子指令时为空 */
    public @Nullable DefaultCommand getDefaultCommandAnnotation() {
        return defaultCommandAnnotation;
    }

    /** @return 子指令名称到注解及方法的只读映射 */
    public Map<String, Pair<SubCommand, Method>> getSubCommands() {
        return subCommandMap;
    }

    /**
     * @param key 子指令名称
     * @return 已注册的子指令，未命中时为空
     */
    public @Nullable Pair<SubCommand, Method> getSubCommand(@Nullable String key) {
        return key == null || key.isBlank() ? null : subCommandMap.get(key);
    }
}
