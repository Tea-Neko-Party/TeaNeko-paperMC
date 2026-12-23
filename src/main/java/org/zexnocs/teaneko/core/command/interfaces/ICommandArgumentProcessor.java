package org.zexnocs.teaneko.core.command.interfaces;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.exception.CommandDataTypeMismatchException;
import org.zexnocs.teaneko.core.command.metadata.CommandArgumentPlan;

import java.lang.reflect.Method;
import java.lang.reflect.Parameter;
import java.util.List;

/**
 * 从同一份参数声明执行绑定和补全定位。注册过的指令应始终传入其映射持有的参数声明。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
public interface ICommandArgumentProcessor {
    /**
     * @param plan 注册时解析的指令参数
     * @param args 已提交的输入，空数组或 null 表示没有输入
     * @param commandData 当前指令数据
     * @return 方法实参，无法绑定时为空
     * @throws CommandDataTypeMismatchException 客户端与上下文类型不匹配时抛出
     */
    Object @Nullable [] process(CommandArgumentPlan plan, String @Nullable [] args, CommandData<?> commandData)
            throws CommandDataTypeMismatchException;

    /**
     * @param plan 注册时解析的指令参数
     * @param committedArgs 光标前已经提交的输入
     * @param commandData 当前指令数据
     * @return 可接收当前输入的参数，按匹配顺序去重
     * @throws CommandDataTypeMismatchException 客户端与上下文类型不匹配时抛出
     */
    List<Parameter> findCompletionParameters(CommandArgumentPlan plan, String @Nullable [] committedArgs,
                                             CommandData<?> commandData) throws CommandDataTypeMismatchException;

    /**
     * 保留独立方法的一次性绑定入口，每次调用都会重新读取方法声明。
     *
     * @see #process(CommandArgumentPlan, String[], CommandData)
     */
    default Object @Nullable [] process(Method method, String @Nullable [] args, CommandData<?> commandData)
            throws CommandDataTypeMismatchException {
        return process(new CommandArgumentPlan(method), args, commandData);
    }

    /**
     * 保留独立方法的一次性定位入口，已注册的补全回调应复用预解析声明。
     *
     * @see #findCompletionParameters(CommandArgumentPlan, String[], CommandData)
     */
    default List<Parameter> findCompletionParameters(Method method, String @Nullable [] committedArgs,
                                                     CommandData<?> commandData) throws CommandDataTypeMismatchException {
        return findCompletionParameters(new CommandArgumentPlan(method), committedArgs, commandData);
    }
}
