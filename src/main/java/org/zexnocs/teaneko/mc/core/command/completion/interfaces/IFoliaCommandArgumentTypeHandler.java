package org.zexnocs.teaneko.mc.core.command.completion.interfaces;

import org.zexnocs.teaneko.core.command.interfaces.ICommandArgumentTypeHandler;

/**
 * 同时支持参数转换和自动补全的 Folia 特殊参数类型处理器。
 * <p>
 * 新增特殊类型时实现本接口并注册为 Spring Bean，即可同时接入 Core 参数解析和
 * Folia 参数补全，不需要修改中央类型判断代码。
 *
 * @param <T> 目标参数类型
 * @author zExNocs
 * @date 2026/09/13
 * @since MC-1.0.0
 * @version MC-1.0.0
 * @see ICommandArgumentTypeHandler
 * @see IFoliaCommandCompletionProvider
 */
public interface IFoliaCommandArgumentTypeHandler<T>
        extends ICommandArgumentTypeHandler<T>, IFoliaCommandCompletionProvider {
}
