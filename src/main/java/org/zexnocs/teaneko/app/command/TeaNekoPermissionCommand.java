package org.zexnocs.teaneko.app.command;

import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.app.teauser.interfaces.ITeaUserService;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.command.interfaces.ICommandPermissionManager;
import org.zexnocs.teaneko.core.framework.description.Description;

import java.util.concurrent.CompletionStage;

/**
 * 用于给予、撤销权限的服务
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.11
 * @version MC-1.0.0
 */
@Description("群主指令。给予、撤销权限的指令。修改范围仅限当前群聊。")
@Command(value = {"/permission", "/权限"},
        permission = CommandPermission.OWNER,
        scope = CommandScope.ALL,
        permissionPackage = "teaneko.admin.permission")
public class TeaNekoPermissionCommand {

    private final ICommandPermissionManager iCommandPermissionManager;
    private final ITeaUserService iTeaUserService;

    public TeaNekoPermissionCommand(ICommandPermissionManager iCommandPermissionManager,
                                    ITeaUserService iTeaUserService) {
        this.iCommandPermissionManager = iCommandPermissionManager;
        this.iTeaUserService = iTeaUserService;
    }

    @Description("""
            为一个用户添加一个权限。
            格式：/permission add <user_id> <permission>
            默认使用本群""")
    @SubCommand("add")
    public CompletionStage<Void> addPermission(CommandData<ITeaNekoReceivedMessage> commandData,
                                               String userId,
                                               String permission) {
        var data = commandData.getRawData();
        var user = iTeaUserService.get(data.getClient(), userId);
        if(user == null) {
            return data.getMessageSender().sendReplyMessage("用户不存在喵");
        }
        return iCommandPermissionManager.addPermission(
                user.toString(), commandData.getScopeId(), permission
        );
    }

    @Description("""
            删除一个权限。
            格式：/permission remove <user_id> <permission>
            默认使用本群""")
    @SubCommand("remove")
    public CompletionStage<Void> removePermission(CommandData<ITeaNekoReceivedMessage> commandData,
                                                  String userId,
                                                  String permission) {
        var data = commandData.getRawData();
        var user = iTeaUserService.get(data.getClient(), userId);
        if(user == null) {
            return data.getMessageSender().sendReplyMessage("用户不存在喵");
        }
        return iCommandPermissionManager.removePermission(
                user.toString(), commandData.getScopeId(), permission
        );
    }

    @Description("""
            禁止一个权限。
            格式：/permission ban <user_id> <permission>
            默认使用本群""")
    @SubCommand("ban")
    public CompletionStage<Void> banPermission(CommandData<ITeaNekoReceivedMessage> commandData,
                                               String userId,
                                               String permission) {
        var data = commandData.getRawData();
        var user = iTeaUserService.get(data.getClient(), userId);
        if(user == null) {
            return data.getMessageSender().sendReplyMessage("用户不存在喵");
        }
        return iCommandPermissionManager.banPermission(
                user.toString(), commandData.getScopeId(), permission
        );
    }

    @Description("""
            解除禁止一个权限。
            格式：/permission unban <user_id> <permission>
            默认使用本群""")
    @SubCommand("unban")
    public CompletionStage<Void> unbanPermission(CommandData<ITeaNekoReceivedMessage> commandData,
                                                 String userId,
                                                 String permission) {
        var data = commandData.getRawData();
        var user = iTeaUserService.get(data.getClient(), userId);
        if(user == null) {
            return data.getMessageSender().sendReplyMessage("用户不存在喵");
        }
        return iCommandPermissionManager.unbanPermission(
                user.toString(), commandData.getScopeId(), permission
        );
    }
}
