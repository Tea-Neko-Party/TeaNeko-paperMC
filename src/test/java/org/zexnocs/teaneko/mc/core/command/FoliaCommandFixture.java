package org.zexnocs.teaneko.mc.core.command;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandActor;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandText;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandIntrospectionUtils;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;

import java.util.List;
import java.util.Set;

/**
 * 使用被测指令的真实声明和内置语言表构造测试上下文，避免用模拟返回值绕过命令文案解析。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class FoliaCommandFixture {
    private static final FoliaMessages COMMANDS = FoliaMessages.bundled("commands");

    private FoliaCommandFixture() {
    }

    /**
     * @param type 被测指令
     * @return 包含子指令权限的展示快照
     */
    public static FoliaCommandText display(Class<?> type) {
        return FoliaCommandText.resolve(COMMANDS, type.getAnnotation(TeaNekoMCCommand.class),
                FoliaCommandIntrospectionUtils.getMinecraftSubCommandMetadata(type).values());
    }

    /**
     * @param type 被测菜单指令
     * @param actor 发送者及其真实测试回执
     * @return 可以直接传入菜单指令的调用数据
     */
    public static CommandData<FoliaCommandContext> data(Class<?> type, FoliaCommandActor actor) {
        var command = type.getAnnotation(Command.class);
        String name = command.value()[0];
        var context = new FoliaCommandContext(actor, null, name, name.substring(1), new String[0],
                command, type.getAnnotation(TeaNekoMCCommand.class), "mc@测试", CommandPermission.ALL,
                Set.of(), List.of(), List.of(), "MC-1.9.0", display(type));
        return CommandData.<FoliaCommandContext>builder().rawData(context).build();
    }
}
