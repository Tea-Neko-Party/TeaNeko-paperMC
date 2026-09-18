package org.zexnocs.teaneko.core.command.interfaces;

import java.lang.reflect.Method;
import java.util.concurrent.CompletionStage;

/**
 * 指令执行器接口。
 * 主要用于包装成 TimerTask 来执行。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ICommandExecutor {
    /**
     * 执行指令。
     * @param object 指令执行对象
     * @param method 指令方法
     * @param args 指令参数
     * @param taskNamespace 指令命名空间
     */
    CompletionStage<Void> execute(Object object, Method method, Object[] args, String taskNamespace);
}
