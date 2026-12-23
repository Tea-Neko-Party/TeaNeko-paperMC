package org.zexnocs.teaneko.core.command.interfaces;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;

import java.util.concurrent.CompletionStage;

/**
 * 指令范围管理器接口。用于判断当前指令是否在可执行的范围内，以及管理指令的范围。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ICommandScopeManager {
    /**
     * 一般区域检查。
     *
     * @param command       指令注解
     * @param commandData   指令数据
     * @return boolean      是否在范围内
     */
    boolean inScope(Command command, CommandData<?> commandData);

    /**
     * 区域检查。
     *
     * @param command        指令注解
     * @param defaultCommand 默认指令注解
     * @param commandData    指令数据
     * @return boolean       是否在范围内
     */
    boolean inScope(Command command, DefaultCommand defaultCommand, CommandData<?> commandData);

    /**
     * 区域检查。
     *
     * @param command     指令注解
     * @param subCommand  子指令注解
     * @param commandData 指令数据
     * @return boolean    是否在范围内
     */
    boolean inScope(Command command, SubCommand subCommand, CommandData<?> commandData);

    /**
     * 设置作用域的额外许可。撤销许可后仍按指令声明判断。
     *
     * @param commandId 持久化指令标识
     * @param scopeId 作用域标识
     * @param allowed 是否额外允许
     * @return 写入完成阶段
     */
    CompletionStage<Void> setScopeAllowed(String commandId, String scopeId, boolean allowed);

    /**
     * 设置优先于默认声明及额外许可的禁止标记。
     *
     * @param commandId 持久化指令标识
     * @param scopeId 作用域标识
     * @param banned 是否禁止
     * @return 写入完成阶段
     */
    CompletionStage<Void> setScopeBanned(String commandId, String scopeId, boolean banned);
}
