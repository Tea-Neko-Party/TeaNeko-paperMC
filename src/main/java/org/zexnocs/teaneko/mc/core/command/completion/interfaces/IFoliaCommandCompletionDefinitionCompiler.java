package org.zexnocs.teaneko.mc.core.command.completion.interfaces;

import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition;

import java.util.Map;

/**
 * 定义 Core 指令反射信息到 Folia 补全定义的编译能力。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandCompletionDefinitionCompiler {
    /**
     * 编译并校验一个不可变的指令补全定义。
     *
     * @param commandMapData Core 指令映射
     * @param minecraftSubCommands 子指令的 Bukkit 权限声明
     * @return 已完成校验的补全定义
     */
    FoliaCommandCompletionDefinition compile(
            CommandMapData commandMapData,
            Map<String, TeaNekoMCSubCommand> minecraftSubCommands);

    /**
     * 释放编译过程持有的运行时快照。
     */
    void clear();
}
