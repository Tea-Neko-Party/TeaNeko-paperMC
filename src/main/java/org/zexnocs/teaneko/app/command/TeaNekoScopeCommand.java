package org.zexnocs.teaneko.app.command;

import lombok.RequiredArgsConstructor;
import org.zexnocs.teaneko.app.message.api.ITeaNekoMessageData;
import org.zexnocs.teaneko.app.utils.TeaNekoScopeService;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.CommandScopeManager;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.command.easydata.CommandEasyData;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;
import org.zexnocs.teaneko.core.framework.description.Description;

import java.util.concurrent.CompletionStage;

/**
 * 茶猫权限指令。
 *
 * @see CommandScopeManager
 * @author zExNocs
 * @date 2026/09/12
 * @since 4.0.11
 * @version MC-1.0.0
 */
@Description("debugger指令。设置指令范围的指令。")
@Command(value = "/scope",
        permission = CommandPermission.DEBUG,
        scope = CommandScope.ALL)
@RequiredArgsConstructor
public class TeaNekoScopeCommand {
    private final TeaNekoScopeService teaNekoScopeService;
    private final IEasyDataService easyDataService;

    @Description("""
            允许群组使用原本不可使用的命令。
            使用 `/scope add-group <commandId> <?groupId>` 来添加。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("add-group")
    public CompletionStage<Void> addGroup(CommandData<ITeaNekoMessageData> commandData,
                                          String commandId,
                                          @DefaultValue("0") String groupId) {
        var data = commandData.getRawData();
        String scopeId = groupId.equals("0") ?
                commandData.getScopeId() :
                teaNekoScopeService.getGroupScopeId(data.getClient(), groupId);
        return data(CommandScopeManager.ENABLE_NAMESPACE)
                .get(commandId)
                .getTaskConfig("添加区域")
                .setBoolean(scopeId, true)
                .pushWithFuture()
                .finish()
                .thenApply(ignored -> null);
    }

    @Description("""
            删除群组使用原本不可使用的命令。
            使用 `/scope remove-group <commandId> <?groupId>` 来删除。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("remove-group")
    public CompletionStage<Void> removeGroup(CommandData<ITeaNekoMessageData> commandData,
                                             String commandId,
                                             @DefaultValue("0") String groupId) {
        var data = commandData.getRawData();
        String scopeId = groupId.equals("0") ?
                commandData.getScopeId() :
                teaNekoScopeService.getGroupScopeId(data.getClient(), groupId);
        return data(CommandScopeManager.ENABLE_NAMESPACE)
                .get(commandId)
                .getTaskConfig("删除区域")
                .setBoolean(scopeId, false)
                .pushWithFuture()
                .finish()
                .thenApply(ignored -> null);
    }

    @Description("""
            禁止一个群组使用某个指令。
            使用 `/scope ban-group <commandId> <?groupId>` 来禁止。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("ban-group")
    public CompletionStage<Void> banGroup(CommandData<ITeaNekoMessageData> commandData,
                                          String commandId,
                                          @DefaultValue("0") String groupId) {
        var data = commandData.getRawData();
        String scopeId = groupId.equals("0") ?
                commandData.getScopeId() :
                teaNekoScopeService.getGroupScopeId(data.getClient(), groupId);
        return data(CommandScopeManager.DISABLE_NAMESPACE)
                .get(commandId).getTaskConfig("禁止区域")
                .setBoolean(scopeId, true)
                .pushWithFuture()
                .finish()
                .thenApply(ignored -> null);
    }

    @Description("""
            取消禁止一个群组使用某个指令。
            使用 `/scope unban-group <commandId> <?groupId>` 来允许。
            如果 groupId 为空，则使用当前的群聊 ID""")
    @SubCommand("unban-group")
    public CompletionStage<Void> unbanGroup(CommandData<ITeaNekoMessageData> commandData,
                                            String commandId,
                                            @DefaultValue("0") String groupId) {
        var data = commandData.getRawData();
        String scopeId = groupId.equals("0") ?
                commandData.getScopeId() :
                teaNekoScopeService.getGroupScopeId(data.getClient(), groupId);
        return data(CommandScopeManager.DISABLE_NAMESPACE)
                .get(commandId).getTaskConfig("取消禁止区域")
                .setBoolean(scopeId, false)
                .pushWithFuture()
                .finish()
                .thenApply(ignored -> null);
    }

    /**
     * 创建绑定到当前 Spring 上下文的指令作用域数据访问器。
     *
     * @param namespace 作用域命名空间
     * @return 指令数据访问器
     */
    private CommandEasyData data(String namespace) {
        return CommandEasyData.of(namespace);
    }
}
