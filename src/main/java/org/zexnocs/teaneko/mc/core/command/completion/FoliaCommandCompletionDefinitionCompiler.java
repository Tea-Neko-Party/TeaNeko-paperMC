package org.zexnocs.teaneko.mc.core.command.completion;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.CommandArgumentTypeHandlerRegistry;
import org.zexnocs.teaneko.core.command.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandArgumentTypeHandler;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionDefinitionCompiler;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProviderRegistry;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition.ParameterDefinition;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition.SubCommandDefinition;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.util.*;

/**
 * 将 Core 指令反射信息编译为 Folia 补全运行时定义。
 * <p>
 * 编译期间解析静态候选、显式提供器和类型处理器，并在发布定义前完成重复名称与
 * 提供器注册校验。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
public final class FoliaCommandCompletionDefinitionCompiler
        implements IFoliaCommandCompletionDefinitionCompiler {
    private final CommandArgumentTypeHandlerRegistry typeHandlerRegistry;
    private final IFoliaCommandCompletionProviderRegistry providerRegistry;

    /**
     * 创建 Folia 指令补全定义编译器。
     *
     * @param typeHandlerRegistry Core 参数类型处理器注册表
     * @param providerRegistry Folia 补全提供器注册表
     */
    public FoliaCommandCompletionDefinitionCompiler(
            CommandArgumentTypeHandlerRegistry typeHandlerRegistry,
            IFoliaCommandCompletionProviderRegistry providerRegistry) {
        this.typeHandlerRegistry = typeHandlerRegistry;
        this.providerRegistry = providerRegistry;
    }

    /**
     * 构造一个完整且不可变的指令补全定义。
     *
     * @param commandMapData Core 指令映射
     * @param minecraftSubCommands 子指令的 Bukkit 权限声明
     * @return 已完成校验的补全定义
     */
    @Override
    public synchronized FoliaCommandCompletionDefinition compile(
            CommandMapData commandMapData,
            Map<String, TeaNekoMCSubCommand> minecraftSubCommands) {
        providerRegistry.initialize();
        Map<String, SubCommandDefinition> subCommands = new LinkedHashMap<>();
        Set<Method> methods = new LinkedHashSet<>();
        if (commandMapData.getDefaultCommandMethod() != null) {
            methods.add(commandMapData.getDefaultCommandMethod());
        }
        commandMapData.getSubCommands().forEach((name, pair) -> {
            String normalizedName = name.toLowerCase(Locale.ROOT);
            SubCommandDefinition definition = new SubCommandDefinition(
                    name,
                    pair.getSecond(),
                    minecraftSubCommands.get(normalizedName)
            );
            SubCommandDefinition previous = subCommands.putIfAbsent(
                    normalizedName,
                    definition
            );
            if (previous != null && !previous.method().equals(definition.method())) {
                throw new IllegalStateException("补全系统发现重复的子指令名称：" + name);
            }
            methods.add(pair.getSecond());
        });

        Map<Parameter, ParameterDefinition> parameters = new LinkedHashMap<>();
        for (Method method : methods) {
            for (Parameter parameter : method.getParameters()) {
                parameters.put(parameter, compileParameter(parameter));
            }
        }
        return new FoliaCommandCompletionDefinition(
                commandMapData.getCommand(),
                commandMapData.getDefaultCommandMethod(),
                subCommands,
                parameters
        );
    }

    /**
     * 释放提供器注册表持有的 Spring Bean 快照。
     */
    @Override
    public synchronized void clear() {
        providerRegistry.clear();
    }

    /**
     * 合并一个参数声明的固定、显式和类型补全来源。
     *
     * @param parameter 待编译的反射参数
     * @return 参数补全定义
     */
    private ParameterDefinition compileParameter(Parameter parameter) {
        CommandComplete metadata = parameter.getAnnotation(CommandComplete.class);
        List<String> staticValues = metadata == null
                ? List.of()
                : List.of(metadata.value());
        List<IFoliaCommandCompletionProvider> providers = new ArrayList<>();
        if (metadata != null) {
            for (Class<? extends IFoliaCommandCompletionProvider> providerType
                    : metadata.providers()) {
                providers.add(providerRegistry.resolve(providerType));
            }
        }

        Class<?> targetType = getParameterValueType(parameter);
        boolean useTypeProvider = metadata == null || metadata.useTypeProvider();
        if (useTypeProvider) {
            typeHandlerRegistry.findHandler(targetType)
                    .filter(IFoliaCommandArgumentTypeHandler.class::isInstance)
                    .map(IFoliaCommandArgumentTypeHandler.class::cast)
                    .ifPresent(providers::add);
        }
        return new ParameterDefinition(
                staticValues,
                List.copyOf(new LinkedHashSet<>(providers)),
                targetType,
                useTypeProvider
        );
    }

    /**
     * 获取 List 元素类型或普通参数类型。
     *
     * @param parameter 指令方法参数
     * @return 用于匹配类型处理器和内置候选的值类型
     */
    private Class<?> getParameterValueType(Parameter parameter) {
        if (!List.class.isAssignableFrom(parameter.getType())) {
            return parameter.getType();
        }
        Type genericType = parameter.getParameterizedType();
        if (genericType instanceof ParameterizedType parameterizedType
                && parameterizedType.getActualTypeArguments()[0] instanceof Class<?> elementType) {
            return elementType;
        }
        return String.class;
    }
}
