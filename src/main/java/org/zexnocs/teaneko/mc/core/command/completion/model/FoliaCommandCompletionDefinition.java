package org.zexnocs.teaneko.mc.core.command.completion.model;

import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionProvider;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 保存一个指令已经完整编译的不可变 Folia 补全结构。
 *
 * @param commandBean 指令 Spring Bean
 * @param defaultMethod 默认指令方法
 * @param subCommands 小写子指令名称到定义的映射
 * @param parameterDefinitions 参数补全定义
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaCommandCompletionDefinition(
        Object commandBean,
        Method defaultMethod,
        Map<String, SubCommandDefinition> subCommands,
        Map<Parameter, ParameterDefinition> parameterDefinitions) {

    /**
     * 构造补全定义并复制全部集合，禁止编译完成后继续修改。
     *
     * @param commandBean 指令 Spring Bean
     * @param defaultMethod 默认指令方法
     * @param subCommands 小写子指令名称到定义的映射
     * @param parameterDefinitions 参数补全定义
     */
    public FoliaCommandCompletionDefinition {
        Objects.requireNonNull(commandBean, "指令 Bean 不能为空。");
        subCommands = Map.copyOf(subCommands);
        parameterDefinitions = Map.copyOf(parameterDefinitions);
    }

    /**
     * 保存子指令方法、显示名称和权限声明。
     *
     * @param displayName 子指令显示名称
     * @param method 子指令方法
     * @param minecraftMetadata Bukkit 权限声明
     * @author zExNocs
     * @date 2026/09/13
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public record SubCommandDefinition(
            String displayName,
            Method method,
            TeaNekoMCSubCommand minecraftMetadata) {
    }

    /**
     * 保存单个参数已经解析的补全来源。
     *
     * @param staticValues 固定候选值
     * @param providers 动态候选提供器
     * @param targetType 实际补全值类型
     * @param useTypeProvider 是否启用类型默认候选
     * @author zExNocs
     * @date 2026/09/13
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public record ParameterDefinition(
            List<String> staticValues,
            List<IFoliaCommandCompletionProvider> providers,
            Class<?> targetType,
            boolean useTypeProvider) {

        /**
         * 构造参数定义并复制候选集合。
         *
         * @param staticValues 固定候选值
         * @param providers 动态候选提供器
         * @param targetType 实际补全值类型
         * @param useTypeProvider 是否启用类型默认候选
         */
        public ParameterDefinition {
            staticValues = List.copyOf(staticValues);
            providers = List.copyOf(providers);
            Objects.requireNonNull(targetType, "参数目标类型不能为空。");
        }
    }
}
