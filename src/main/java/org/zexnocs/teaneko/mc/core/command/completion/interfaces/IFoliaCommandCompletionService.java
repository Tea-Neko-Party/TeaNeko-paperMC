package org.zexnocs.teaneko.mc.core.command.completion.interfaces;

import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;

import java.util.List;
import java.util.Map;

/**
 * 定义 Folia 指令补全的注册、查询与释放能力。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandCompletionService {
    /**
     * 编译并发布一个 Core 指令的补全定义。
     *
     * @param commandMapData Core 指令映射
     * @param minecraftSubCommands 子指令的 Bukkit 权限声明
     */
    void prepareCommand(
            CommandMapData commandMapData,
            Map<String, TeaNekoMCSubCommand> minecraftSubCommands);

    /**
     * 为当前 Folia Tab 回调生成补全项。
     *
     * @param context Folia 指令上下文
     * @param commandMapData 当前 Core 指令映射
     * @return 已过滤并排序的补全项
     */
    List<String> complete(FoliaCommandContext context, CommandMapData commandMapData);

    /**
     * 清理全部补全运行时快照。
     */
    void clear();
}
