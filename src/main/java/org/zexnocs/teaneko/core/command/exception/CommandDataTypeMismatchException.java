package org.zexnocs.teaneko.core.command.exception;

/**
 * 指令声明的上下文类型无法接收本次调用，绑定与补全都应在调用类型处理器前终止。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public class CommandDataTypeMismatchException extends Exception {
    public CommandDataTypeMismatchException() {
        super();
    }
}
