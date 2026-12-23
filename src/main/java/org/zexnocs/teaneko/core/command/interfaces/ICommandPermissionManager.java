package org.zexnocs.teaneko.core.command.interfaces;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;

import java.util.concurrent.CompletionStage;

/**
 * 指令权限管理器接口，用于判断当前用户是否具有执行某个指令的权限，以及管理用户的权限。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface ICommandPermissionManager {
    /**
     * 一般指令权限检查。
     *
     * @param command     指令注解
     * @param commandData 指令数据
     * @return boolean    是否具有权限执行该指令
     */
    boolean hasPermission(Command command, CommandData<?> commandData);

    /**
     * 默认指令权限检查。
     *
     * @param command        指令注解
     * @param defaultCommand 默认指令注解
     * @param commandData    指令数据
     * @return boolean       是否具有权限执行该指令
     */
    boolean hasPermission(Command command, DefaultCommand defaultCommand, CommandData<?> commandData);

    /**
     * 子指令权限检查。
     *
     * @param command     指令注解
     * @param subCommand  子指令注解
     * @param commandData 指令数据
     * @return boolean    是否具有权限执行该指令
     */
    boolean hasPermission(Command command, SubCommand subCommand, CommandData<?> commandData);

    /**
     * 给指定的用户添加一个权限。
     *
     * @param userId       用户 ID
     * @param scopeId      所处范围 ID
     * @param permissionId 权限 ID
     */
    CompletionStage<Void> addPermission(String userId, String scopeId, String permissionId);

    /**
     * 给指定的用户删除一个权限。
     *
     * @param userId       用户 ID
     * @param scopeId      所处范围 ID
     * @param permissionId 权限 ID
     */
    CompletionStage<Void> removePermission(String userId, String scopeId, String permissionId);

    /**
     * 禁止指定的用户的一个权限。
     *
     * @param userId       用户 ID
     * @param scopeId      所处范围 ID
     * @param permissionId 权限 ID
     */
    CompletionStage<Void> banPermission(String userId, String scopeId, String permissionId);

    /**
     * 解除禁止指定的用户的一个权限。
     *
     * @param userId       用户 ID
     * @param scopeId      所处范围 ID
     * @param permissionId 权限 ID
     */
    CompletionStage<Void> unbanPermission(String userId, String scopeId, String permissionId);
}
