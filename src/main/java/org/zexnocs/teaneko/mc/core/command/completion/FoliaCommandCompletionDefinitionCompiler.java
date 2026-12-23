package org.zexnocs.teaneko.mc.core.command.completion;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.CommandArgumentTypeHandlerRegistry;
import org.zexnocs.teaneko.core.command.metadata.CommandArgumentPlan.Argument;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandArgumentTypeHandler;
import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionDefinitionCompiler;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProviderRegistry;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition.ParameterDefinition;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition.SubCommandDefinition;

import java.lang.reflect.Parameter;
import java.util.*;

/**
 * 将 Core 指令反射信息编译为 Folia 补全运行时定义。
 * <p>
 * 编译期间解析静态候选、显式提供器和类型处理器，并在发布定义前完成重复名称与
 * 提供器注册校验。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
@RequiredArgsConstructor
public final class FoliaCommandCompletionDefinitionCompiler
        implements IFoliaCommandCompletionDefinitionCompiler {
    /// Core 参数类型处理器注册表
    private final CommandArgumentTypeHandlerRegistry typeHandlerRegistry;

    /// Folia 补全提供器注册表
    private final IFoliaCommandCompletionProviderRegistry providerRegistry;

    /**
     * 构造一个完整且不可变的指令补全定义。
     *
     * @param commandMapData Core 指令映射
     * @param minecraftSubCommands 子指令的 Bukkit 权限声明
     * @return 已完成校验的补全定义
     */
    @Override
    public FoliaCommandCompletionDefinition compile(
            CommandMapData commandMapData,
            Map<String, TeaNekoMCSubCommand> minecraftSubCommands) {
        providerRegistry.initialize();
        Map<String, SubCommandDefinition> subCommands = new LinkedHashMap<>();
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
        });

        Map<Parameter, ParameterDefinition> parameters = new LinkedHashMap<>();
        for (var plan : commandMapData.getArgumentPlans().values()) {
            for (var argument : plan.arguments()) {
                parameters.put(argument.parameter(), compileParameter(argument));
            }
        }
        return new FoliaCommandCompletionDefinition(commandMapData, subCommands, parameters);
    }

    /**
     * 释放提供器注册表持有的 Spring Bean 快照。
     */
    @Override
    public void clear() {
        providerRegistry.clear();
    }

    /**
     * 合并一个参数声明的固定、显式和类型补全来源。
     *
     * @param argument Core 在注册时解析的参数声明
     * @return 参数补全定义
     */
    private ParameterDefinition compileParameter(Argument argument) {
        CommandComplete metadata = argument.parameter().getAnnotation(CommandComplete.class);
        List<String> staticValues = metadata == null
                ? List.of()
                : List.of(metadata.value());
        var providers = new LinkedHashSet<IFoliaCommandCompletionProvider>();
        if (metadata != null) {
            for (Class<? extends IFoliaCommandCompletionProvider> providerType
                    : metadata.providers()) {
                providers.add(providerRegistry.resolve(providerType));
            }
        }

        List<String> typeValues = List.of();
        if (metadata == null || metadata.useTypeProvider()) {
            Class<?> targetType = argument.valueType();
            typeHandlerRegistry.findHandler(targetType)
                    .filter(IFoliaCommandArgumentTypeHandler.class::isInstance)
                    .map(IFoliaCommandArgumentTypeHandler.class::cast)
                    .ifPresent(providers::add);
            if (targetType == boolean.class || targetType == Boolean.class) {
                typeValues = List.of("true", "false");
            } else if (targetType.isEnum()) {
                typeValues = List.copyOf(argument.enumValues().keySet());
            }
        }
        return new ParameterDefinition(argument.index(), staticValues, List.copyOf(providers), typeValues);
    }
}
