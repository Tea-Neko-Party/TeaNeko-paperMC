package org.zexnocs.teaneko.core.command;

import org.jspecify.annotations.Nullable;
import org.springframework.data.util.Pair;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.CompletionStage;
import java.util.regex.Pattern;

/**
 * 编译指令声明，同一份索引同时发布前缀、正则和子指令映射。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("commandScanner")
public class CommandScanner extends AbstractScanner<CommandScanner.Index> {
    private final IBeanScanner beanScanner;

    public CommandScanner(IBeanScanner beanScanner) {
        this.beanScanner = beanScanner;
    }

    /** @return 当前已注册的全部指令，每个声明只出现一次，不按别名重复列出 */
    public List<CommandMapData> getCommands() {
        return snapshot().commands();
    }

    /**
     * @param command 指令名
     * @return 前缀指令，未注册时为空
     */
    public @Nullable CommandMapData getPrefixCommand(@Nullable String command) {
        return command == null || command.isBlank() ? null : snapshot().prefix().get(command);
    }

    /** @return 当前已注册的正则表达式 */
    public Collection<String> getRegexpCommandKeys() {
        return snapshot().regexp().keySet();
    }

    /**
     * @param command 声明的正则表达式
     * @return 正则指令，未注册时为空
     */
    public @Nullable CommandMapData getRegexpCommand(@Nullable String command) {
        if (command == null || command.isBlank()) {
            return null;
        }
        var entry = snapshot().regexp().get(command);
        return entry == null ? null : entry.data();
    }

    /**
     * 同一次分发只读一次索引，优先匹配前缀，必要时才拼接参数并匹配正则。
     *
     * @param data 本次指令请求
     * @return 命中的指令，未命中时为空
     */
    @Nullable CommandMapData match(CommandData<?> data) {
        Index current = snapshot();
        CommandMapData prefix = current.prefix().get(data.getBody());
        if (prefix != null || current.regexp().isEmpty()) {
            return prefix;
        }
        var body = new StringBuilder(data.getBody());
        for (String argument : data.getArgs()) {
            body.append(' ').append(argument);
        }
        for (var entry : current.regexp().values()) {
            if (entry.pattern().matcher(body).matches()) {
                return entry.data();
            }
        }
        return null;
    }

    /** 声明冲突或表达式无效时整轮扫描失败，避免按 Bean 发现顺序选择冲突实现。 */
    @Override
    protected Index scan() {
        var commands = new ArrayList<CommandMapData>();
        var prefix = new LinkedHashMap<String, CommandMapData>();
        var regexp = new LinkedHashMap<String, RegexpCommand>();
        for (var pair : beanScanner.getBeansWithAnnotation(Command.class).values()) {
            var annotation = pair.first();
            var type = beanScanner.getBeanClass(pair.second());
            String[] names = annotation.value();
            if (names.length == 0) {
                throw new IllegalStateException("指令未指定名称：" + type.getName());
            }
            var data = compile(type, annotation, pair.second());
            commands.add(data);
            for (String name : names) {
                if (name.isBlank()) {
                    throw new IllegalStateException("指令名称不能为空：" + type.getName());
                }
                boolean duplicate = switch (annotation.mode()) {
                    case PREFIX -> prefix.putIfAbsent(name, data) != null;
                    case REGEX -> regexp.putIfAbsent(name, new RegexpCommand(Pattern.compile(name), data)) != null;
                };
                if (duplicate) {
                    throw new IllegalStateException("指令重复注册：" + name + "，冲突类型：" + type.getName());
                }
            }
        }
        return new Index(List.copyOf(commands), Map.copyOf(prefix), Collections.unmodifiableMap(regexp));
    }

    /** 校验同一指令的默认方法、子指令别名和完成阶段契约。 */
    private static CommandMapData compile(Class<?> type, Command annotation, Object bean) {
        Method defaultMethod = null;
        var subCommands = new LinkedHashMap<String, Pair<SubCommand, Method>>();
        for (var method : type.getDeclaredMethods()) {
            var subCommand = method.getAnnotation(SubCommand.class);
            boolean isDefault = method.isAnnotationPresent(DefaultCommand.class);
            if (!isDefault && subCommand == null) {
                continue;
            }
            if (!CompletionStage.class.isAssignableFrom(method.getReturnType())) {
                throw new IllegalStateException("指令方法必须返回 CompletionStage：" + method.toGenericString());
            }
            if (isDefault) {
                if (defaultMethod != null) {
                    throw new IllegalStateException("指令存在多个默认方法：" + type.getName());
                }
                defaultMethod = method;
                continue;
            }
            for (String name : subCommand.value()) {
                var previous = subCommands.putIfAbsent(name, Pair.of(subCommand, method));
                if (previous != null) {
                    throw new IllegalStateException("指令 " + type.getName() + " 的子指令重复：" + name
                            + "，方法为 " + previous.getSecond().getName() + "、" + method.getName());
                }
            }
        }
        return CommandMapData.builder()
                .command(bean)
                .commandType(type)
                .commandAnnotation(annotation)
                .defaultCommandMethod(defaultMethod)
                .defaultCommandAnnotation(defaultMethod == null ? null : defaultMethod.getAnnotation(DefaultCommand.class))
                .subCommandMap(subCommands)
                .build();
    }

    /**
     * 同一轮扫描产生的指令索引。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    record Index(List<CommandMapData> commands, Map<String, CommandMapData> prefix,
                 Map<String, RegexpCommand> regexp) {
    }

    /**
     * 扫描时预编译的匹配规则与所属指令。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private record RegexpCommand(Pattern pattern, CommandMapData data) {
    }
}
