package org.zexnocs.teaneko.core.framework.function;

import java.io.Serializable;
import java.util.concurrent.Callable;

/**
 * 可序列化的方法引用，调用方可在注册阶段取得目标方法的声明信息。
 *
 * @param <T> 调用结果类型
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.8
 * @version MC-1.0.0
 */
@FunctionalInterface
public interface MethodCallable<T> extends Callable<T>, Serializable {
}
