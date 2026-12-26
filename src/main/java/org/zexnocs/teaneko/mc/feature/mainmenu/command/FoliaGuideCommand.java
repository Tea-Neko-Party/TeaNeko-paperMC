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
import org.zexnocs.teaneko.view.GuideFormat;

import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 通过独立指令打开教程目录或指定手册组。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.1.0
 * @version MC-1.9.0
 */
@Command(value = "/guide", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-guide-command")
@TeaNekoMCCommand(description = "i18n:commands:command.guide.description",
        usage = "i18n:commands:command.guide.usage",
        permission = FoliaMenuLinks.GUIDE_PERMISSION,
        permissionDescription = "i18n:commands:command.guide.permission")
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
        if (args.isEmpty()) {
            return menus.open(actor, true);
        }
        int page = switch (args.size()) {
            case 1 -> 1;
            case 2 -> GuideFormat.positiveNumber(args.get(1)).orElse(0);
            default -> 0;
        };
        return menus.openGuide(actor, args.getFirst(), page);
    }
}
