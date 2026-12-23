package org.zexnocs.teaneko.app.command;

import lombok.RequiredArgsConstructor;
import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.app.utils.TeaNekoScopeService;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.command.interfaces.ICommandScopeManager;
import org.zexnocs.teaneko.core.framework.description.Description;

import java.util.concurrent.CompletionStage;

/**
 * 将用户指定的群组转换为平台作用域，交由指令模块维护许可和禁止标记。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.11
 * @version MC-1.0.0
 */
@Description("调试权限指令，用于设置指令的可用范围。")
@Command(value = "/scope",
        permission = CommandPermission.DEBUG,
        scope = CommandScope.ALL)
@RequiredArgsConstructor
public class TeaNekoScopeCommand {
    private final TeaNekoScopeService teaNekoScopeService;
    private final ICommandScopeManager scopes;

    /**
     * @param commandData 当前消息上下文
     * @param commandId 指令标识
     * @param groupId 群组标识，传入 0 使用当前作用域
     * @return 作用域设置写入的完成阶段
     */
    @Description("""
            允许群组使用原本不可使用的命令。
            使用 `/scope add-group <commandId> <?groupId>` 来添加。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("add-group")
    public CompletionStage<Void> addGroup(CommandData<ITeaNekoReceivedMessage> commandData,
                                          String commandId,
                                          @DefaultValue("0") String groupId) {
        return scopes.setScopeAllowed(commandId, resolveScope(commandData, groupId), true);
    }

    /**
     * @param commandData 当前消息上下文
     * @param commandId 指令标识
     * @param groupId 群组标识，传入 0 使用当前作用域
     * @return 作用域设置写入的完成阶段
     */
    @Description("""
            撤销群组的额外指令许可。
            使用 `/scope remove-group <commandId> <?groupId>` 来删除。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("remove-group")
    public CompletionStage<Void> removeGroup(CommandData<ITeaNekoReceivedMessage> commandData,
                                             String commandId,
                                             @DefaultValue("0") String groupId) {
        return scopes.setScopeAllowed(commandId, resolveScope(commandData, groupId), false);
    }

    /**
     * @param commandData 当前消息上下文
     * @param commandId 指令标识
     * @param groupId 群组标识，传入 0 使用当前作用域
     * @return 作用域设置写入的完成阶段
     */
    @Description("""
            禁止一个群组使用某个指令。
            使用 `/scope ban-group <commandId> <?groupId>` 来禁止。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("ban-group")
    public CompletionStage<Void> banGroup(CommandData<ITeaNekoReceivedMessage> commandData,
                                          String commandId,
                                          @DefaultValue("0") String groupId) {
        return scopes.setScopeBanned(commandId, resolveScope(commandData, groupId), true);
    }

    /**
     * @param commandData 当前消息上下文
     * @param commandId 指令标识
     * @param groupId 群组标识，传入 0 使用当前作用域
     * @return 作用域设置写入的完成阶段
     */
    @Description("""
            取消禁止一个群组使用某个指令。
            使用 `/scope unban-group <commandId> <?groupId>` 解除禁止。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("unban-group")
    public CompletionStage<Void> unbanGroup(CommandData<ITeaNekoReceivedMessage> commandData,
                                            String commandId,
                                            @DefaultValue("0") String groupId) {
        return scopes.setScopeBanned(commandId, resolveScope(commandData, groupId), false);
    }

    /** 省略群组时沿用本次消息的作用域。 */
    private String resolveScope(CommandData<ITeaNekoReceivedMessage> data, String groupId) {
        return groupId.equals("0") ? data.getScopeId()
                : teaNekoScopeService.getGroupScopeId(data.getRawData().getClient(), groupId);
    }
}
