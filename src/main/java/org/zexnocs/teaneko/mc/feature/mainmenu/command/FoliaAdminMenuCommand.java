package org.zexnocs.teaneko.mc.feature.mainmenu.command;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.feature.mainmenu.FoliaMainMenuService;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 为获准的游戏内管理员打开管理入口，功能权限由各模块独立校验。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.3.0
 * @version MC-1.9.0
 */
@Command(value = "/adminmenu", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-admin-menu-command")
@TeaNekoMCCommand(description = "i18n:commands:command.adminmenu.description",
        usage = "i18n:commands:command.adminmenu.usage",
        permission = FoliaMenuLinks.ADMIN_PERMISSION,
        permissionDescription = "i18n:commands:command.adminmenu.permission",
        permissionDefault = TeaNekoMCCommand.PermissionDefault.OP)
public final class FoliaAdminMenuCommand {
    private final FoliaMainMenuService menus;

    /** @param menus 按模块登记的菜单目录 */
    public FoliaAdminMenuCommand(FoliaMainMenuService menus) {
        this.menus = menus;
    }

    /**
     * @param data 已校验权限的指令上下文
     * @param args 未消费的指令参数
     * @return 窗口打开或用法提示发送完成的阶段
     */
    @DefaultCommand
    public CompletionStage<Void> open(CommandData<FoliaCommandContext> data, List<String> args) {
        var context = data.getRawData();
        var actor = context.actor();
        if (!args.isEmpty()) {
            return context.sendUsage();
        }
        return menus.openAdmin(actor);
    }
}
