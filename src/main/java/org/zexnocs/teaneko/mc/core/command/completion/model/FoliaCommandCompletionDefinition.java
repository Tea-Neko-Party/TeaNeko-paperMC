package org.zexnocs.teaneko.mc.core.command.completion.model;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandCompletionProvider;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 保存一个指令已经完整编译的不可变 Folia 补全结构。
 *
 * @param command Core 发布的指令映射及参数声明
 * @param subCommands 小写子指令名称到定义的映射
 * @param parameterDefinitions 参数补全定义
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public record FoliaCommandCompletionDefinition(
        CommandMapData command,
        Map<String, SubCommandDefinition> subCommands,
        Map<Parameter, ParameterDefinition> parameterDefinitions) {

    /**
     * 构造补全定义并复制全部集合，禁止编译完成后继续修改。
     *
     * @param command Core 发布的指令映射及参数声明
     * @param subCommands 小写子指令名称到定义的映射
     * @param parameterDefinitions 参数补全定义
     */
    public FoliaCommandCompletionDefinition {
        Objects.requireNonNull(command, "指令映射不能为空。");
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
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public record SubCommandDefinition(
            String displayName,
            Method method,
            @Nullable TeaNekoMCSubCommand minecraftMetadata) {
    }

    /**
     * 单个参数的补全来源，按固定值、动态提供器、内置候选顺序合并。
     *
     * @param index 方法参数的声明位置
     * @param staticValues 固定候选值
     * @param providers 动态候选提供器
     * @param typeValues 布尔值或枚举常量名
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    public record ParameterDefinition(
            int index,
            List<String> staticValues,
            List<IFoliaCommandCompletionProvider> providers,
            List<String> typeValues) {

        /** 冻结候选与提供器集合，供多次回调共享。 */
        public ParameterDefinition {
            staticValues = List.copyOf(staticValues);
            providers = List.copyOf(providers);
            typeValues = List.copyOf(typeValues);
        }
    }
}
