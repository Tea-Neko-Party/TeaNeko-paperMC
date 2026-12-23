package org.zexnocs.teaneko.mc.core.command.completion;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionCandidateResolver;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionDefinitionCompiler;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandCompletionService;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 编排 Folia 指令补全定义的发布、查询与资源释放。
 * <p>
 * 元数据编译和候选解析分别交由独立服务完成；本服务只维护已经完整构造的不可变定义快照，
 * 确保注册与 Tab 回调之间不会观察到半初始化状态。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
public final class FoliaCommandCompletionService implements IFoliaCommandCompletionService {
    private final IFoliaCommandCompletionDefinitionCompiler definitionCompiler;
    private final IFoliaCommandCompletionCandidateResolver candidateResolver;
    private final RegistrationSlot<Map<CommandMapData, FoliaCommandCompletionDefinition>> definitions =
            new RegistrationSlot<>("指令补全定义");

    /**
     * 创建 Folia 指令补全编排服务。
     *
     * @param definitionCompiler 补全定义编译器
     * @param candidateResolver 运行时候选解析器
     */
    public FoliaCommandCompletionService(
            IFoliaCommandCompletionDefinitionCompiler definitionCompiler,
            IFoliaCommandCompletionCandidateResolver candidateResolver) {
        this.definitionCompiler = definitionCompiler;
        this.candidateResolver = candidateResolver;
    }

    /**
     * 编译一个 Core 指令并原子发布新的定义快照。
     *
     * @param commandMapData Core 指令映射
     * @param minecraftSubCommands 子指令的 Bukkit 权限声明
     */
    @Override
    public void prepareCommand(
            CommandMapData commandMapData,
            Map<String, TeaNekoMCSubCommand> minecraftSubCommands) {
        definitions.refresh(() -> {
            var definition = definitionCompiler.compile(commandMapData, minecraftSubCommands);
            var current = definitions.current();
            Map<CommandMapData, FoliaCommandCompletionDefinition> updated =
                    current == null ? new LinkedHashMap<>() : new LinkedHashMap<>(current);
            updated.put(commandMapData, definition);
            return Map.copyOf(updated);
        });
    }

    /**
     * 使用当前不可变定义快照生成 Tab 补全项。
     *
     * @param context Folia 指令上下文
     * @param commandMapData 当前 Core 指令映射
     * @return 已过滤并排序的补全项
     */
    @Override
    public List<String> complete(FoliaCommandContext context, CommandMapData commandMapData) {
        var current = definitions.current();
        var definition = current == null ? null : current.get(commandMapData);
        if (definition == null) {
            return List.of();
        }
        return candidateResolver.resolve(context, definition);
    }

    /**
     * 清理补全定义和编译器持有的提供器快照。
     */
    @Override
    public void clear() {
        definitions.close();
        definitionCompiler.clear();
    }
}
