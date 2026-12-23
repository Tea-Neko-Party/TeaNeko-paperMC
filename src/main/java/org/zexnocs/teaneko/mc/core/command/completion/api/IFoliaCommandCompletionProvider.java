package org.zexnocs.teaneko.mc.core.command.completion.api;

import java.util.Collection;

/**
 * 定义一个由 Spring 管理的 Folia 指令参数补全提供器。
 * <p>
 * 补全回调位于发送者所属执行域，实现不得访问数据库或执行阻塞操作。
 * <p>
 * 业务候选由独立提供器返回。参数还需要自定义解析时，使用类型处理器统一提供解析与补全。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandCompletionProvider {
    /**
     * 返回当前参数可用的原始候选值。
     * <p>
     * 调用方负责统一执行前缀过滤、去重和排序。
     *
     * @param context 当前参数补全上下文
     * @return 原始候选值
     */
    Collection<String> complete(FoliaCommandCompletionContext context);
}
