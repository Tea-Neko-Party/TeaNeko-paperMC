package org.zexnocs.teaneko.mc.core.command.completion.interfaces;

import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionDefinition;

import java.util.List;

/**
 * 定义根据不可变指令定义解析单次 Folia Tab 补全候选的能力。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandCompletionCandidateResolver {
    /**
     * 解析当前上下文可见且匹配输入前缀的候选值。
     *
     * @param context Folia 指令上下文
     * @param definition 已编译的指令补全定义
     * @return 已过滤并排序的候选值
     */
    List<String> resolve(
            FoliaCommandContext context,
            FoliaCommandCompletionDefinition definition);
}
