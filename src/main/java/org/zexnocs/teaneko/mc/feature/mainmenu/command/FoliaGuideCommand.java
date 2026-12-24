package org.zexnocs.teaneko.mc.feature.mainmenu.command;

import org.bukkit.Material;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.feature.mainmenu.FoliaMainMenuService;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMainMenuEntry;
import org.zexnocs.teaneko.mc.feature.mainmenu.api.FoliaMenuLinks;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 提供独立的教程指令，同时向主菜单注册教程目录入口。
 *
 * @author zExNocs
 * @date 2026/12/24
 * @since MC-1.1.0
 * @version MC-1.4.0
 */
@Command(value = "/guide", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-guide-command")
@TeaNekoMCCommand(description = "打开教程目录或一组手册。", usage = "/guide [手册组]",
        permission = FoliaMenuLinks.GUIDE_PERMISSION, permissionDescription = "允许打开教程目录。")
@FoliaMainMenuEntry(id = "guide", slot = 4, icon = Material.WRITTEN_BOOK, title = "教程手册",
        description = {"按系统查阅操作步骤。", "阅读教程不会触发功能。"},
        permission = FoliaMenuLinks.GUIDE_PERMISSION, command = "guide", actionLabel = "打开教程目录")
public final class FoliaGuideCommand {
    private final FoliaMainMenuService menus;

    /** @param menus 主菜单与教程目录 */
    public FoliaGuideCommand(FoliaMainMenuService menus) {
        this.menus = menus;
    }

    /**
     * @param data 已校验权限的指令上下文
     * @param args 未消费的指令参数
     * @return 窗口打开或用法提示发送完成的阶段
     */
    @DefaultCommand
    public CompletionStage<Void> open(CommandData<FoliaCommandContext> data, List<String> args) {
        var actor = data.getRawData().actor();
        return switch (args.size()) {
            case 0 -> menus.open(actor, true);
            case 1 -> menus.openGuide(actor, args.getFirst());
            default -> actor.sendMessage("用法：/guide [手册组]");
        };
    }
}
