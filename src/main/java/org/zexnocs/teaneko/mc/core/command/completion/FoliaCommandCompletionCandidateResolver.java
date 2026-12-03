package org.zexnocs.teaneko.mc.core.command.completion;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.exception.CommandDataTypeMismatchException;
import org.zexnocs.teaneko.core.command.interfaces.ICommandArgumentProcessor;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandConverter;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionCandidateResolver;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition.ParameterDefinition;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition.SubCommandDefinition;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.*;

/**
 * 根据已编译的补全定义解析一次 Folia Tab 回调的候选值。
 * <p>
 * 本服务只读取不可变上下文与定义，负责权限过滤、当前参数定位、提供器异常隔离以及
 * 候选值的清理、去重和排序。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
public final class FoliaCommandCompletionCandidateResolver
        implements IFoliaCommandCompletionCandidateResolver {
    private final ICommandArgumentProcessor argumentProcessor;
    private final FoliaCommandConverter commandConverter;
    private final ILogger logger;

    /**
     * 创建 Folia 指令补全候选解析器。
     *
     * @param argumentProcessor Core 参数处理器
     * @param commandConverter Folia 指令数据转换器
     * @param logger 日志接口
     */
    public FoliaCommandCompletionCandidateResolver(
            ICommandArgumentProcessor argumentProcessor,
            FoliaCommandConverter commandConverter,
            ILogger logger) {
        this.argumentProcessor = argumentProcessor;
        this.commandConverter = commandConverter;
        this.logger = logger;
    }

    /**
     * 为当前 Folia Tab 回调生成补全项。
     *
     * @param context Folia 指令上下文
     * @param definition 已编译的指令补全定义
     * @return 已过滤并排序的补全项
     */
    @Override
    public List<String> resolve(
            FoliaCommandContext context,
            FoliaCommandCompletionDefinition definition) {
        if (!hasRootPermission(context)) {
            return List.of();
        }

        String[] args = context.args();
        String currentInput = args.length == 0 ? "" : args[args.length - 1];
        String[] committed = args.length == 0
                ? new String[0]
                : Arrays.copyOf(args, args.length - 1);
        Collection<String> candidates = new ArrayList<>();

        if (committed.length == 0) {
            definition.subCommands().values().stream()
                    .filter(subCommand -> hasSubCommandPermission(context, subCommand))
                    .map(SubCommandDefinition::displayName)
                    .forEach(candidates::add);
            addMethodCandidates(
                    candidates,
                    context,
                    definition,
                    definition.defaultMethod(),
                    "",
                    new String[0],
                    currentInput
            );
            return normalizeCandidates(candidates, currentInput);
        }

        String firstArgument = committed[0].toLowerCase(Locale.ROOT);
        SubCommandDefinition subCommand = definition.subCommands().get(firstArgument);
        if (subCommand != null) {
            if (!hasSubCommandPermission(context, subCommand)) {
                return List.of();
            }
            addMethodCandidates(
                    candidates,
                    context,
                    definition,
                    subCommand.method(),
                    subCommand.displayName(),
                    Arrays.copyOfRange(committed, 1, committed.length),
                    currentInput
            );
        } else {
            addMethodCandidates(
                    candidates,
                    context,
                    definition,
                    definition.defaultMethod(),
                    "",
                    committed,
                    currentInput
            );
        }
        return normalizeCandidates(candidates, currentInput);
    }

    /**
     * 收集一个指令方法当前可达参数的候选值。
     */
    private void addMethodCandidates(Collection<String> candidates,
                                     FoliaCommandContext context,
                                     FoliaCommandCompletionDefinition definition,
                                     Method method,
                                     String subCommand,
                                     String[] committedArguments,
                                     String currentInput) {
        if (method == null) {
            return;
        }

        CommandData<FoliaCommandContext> commandData = commandConverter.__parse(context);
        List<Parameter> parameters;
        try {
            parameters = argumentProcessor.findCompletionParameters(
                    method,
                    committedArguments,
                    commandData
            );
        } catch (CommandDataTypeMismatchException exception) {
            return;
        }

        Parameter[] declaredParameters = method.getParameters();
        for (Parameter parameter : parameters) {
            ParameterDefinition parameterDefinition =
                    definition.parameterDefinitions().get(parameter);
            if (parameterDefinition == null) {
                continue;
            }
            FoliaCommandCompletionContext completionContext =
                    new FoliaCommandCompletionContext(
                            context,
                            definition.commandBean(),
                            method,
                            parameter,
                            findParameterIndex(declaredParameters, parameter),
                            subCommand,
                            currentInput,
                            Arrays.asList(committedArguments)
                    );
            candidates.addAll(parameterDefinition.staticValues());
            for (IFoliaCommandCompletionProvider provider : parameterDefinition.providers()) {
                addProviderCandidates(candidates, provider, completionContext);
            }
            addBuiltInTypeCandidates(candidates, parameterDefinition);
        }
    }

    /**
     * 调用单个提供器，并隔离其异常与非法返回值。
     */
    private void addProviderCandidates(Collection<String> candidates,
                                       IFoliaCommandCompletionProvider provider,
                                       FoliaCommandCompletionContext context) {
        try {
            Collection<String> provided = provider.complete(context);
            if (provided != null) {
                candidates.addAll(provided);
            }
        } catch (RuntimeException exception) {
            logger.warn(
                    getClass().getName(),
                    "参数补全提供器执行失败：" + provider.getClass().getName()
                            + "，方法：" + context.method().toGenericString(),
                    exception
            );
        }
    }

    /**
     * 添加枚举和布尔类型无需额外 Bean 的内置候选。
     */
    private void addBuiltInTypeCandidates(
            Collection<String> candidates,
            ParameterDefinition definition) {
        if (!definition.useTypeProvider()) {
            return;
        }
        Class<?> targetType = definition.targetType();
        if (targetType == boolean.class || targetType == Boolean.class) {
            candidates.add("true");
            candidates.add("false");
            return;
        }
        if (targetType.isEnum()) {
            for (Object constant : targetType.getEnumConstants()) {
                candidates.add(((Enum<?>) constant).name());
            }
        }
    }

    /**
     * 判断发送者是否拥有根指令 Bukkit 权限。
     */
    private boolean hasRootPermission(FoliaCommandContext context) {
        return context.hasPermission(context.minecraftMetadata().permission());
    }

    /**
     * 判断发送者是否拥有子指令覆盖权限。
     */
    private boolean hasSubCommandPermission(
            FoliaCommandContext context,
            SubCommandDefinition subCommand) {
        TeaNekoMCSubCommand metadata = subCommand.minecraftMetadata();
        return metadata == null
                || metadata.permission().isBlank()
                || context.hasPermission(metadata.permission());
    }

    /**
     * 根据输入前缀统一清理、去重并排序候选值。
     */
    private List<String> normalizeCandidates(Collection<String> candidates, String input) {
        String prefix = input.toLowerCase(Locale.ROOT);
        Map<String, String> normalized = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        for (String candidate : candidates) {
            if (candidate == null) {
                continue;
            }
            String value = candidate.trim();
            if (!value.isEmpty() && value.toLowerCase(Locale.ROOT).startsWith(prefix)) {
                normalized.putIfAbsent(value, value);
            }
        }
        return List.copyOf(normalized.values());
    }

    /**
     * 查找反射参数的声明索引。
     */
    private int findParameterIndex(Parameter[] parameters, Parameter target) {
        for (int index = 0; index < parameters.length; index++) {
            if (parameters[index].equals(target)) {
                return index;
            }
        }
        return -1;
    }
}
