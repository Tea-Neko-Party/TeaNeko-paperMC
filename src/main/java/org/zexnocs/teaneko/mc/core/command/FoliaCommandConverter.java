package org.zexnocs.teaneko.mc.core.command;

import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.command.interfaces.ICommandConverter;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;

/**
 * 将 Folia 指令上下文转换为 Core 通用指令数据。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since MC-1.0.0
 * @version MC-1.0.0
 * @see ICommandConverter
 */
@Component
public final class FoliaCommandConverter implements ICommandConverter<FoliaCommandContext> {
    /**
     * 构造 Core 指令分发所需的数据，并映射 Minecraft 发送者权限。
     *
     * @param context Folia 指令上下文
     * @return Core 指令数据
     */
    @Override
    public CommandData<FoliaCommandContext> __parse(FoliaCommandContext context) {
        String senderId = context.actor().uuid()
                .map(Object::toString)
                .orElse(context.actor().name());
        return CommandData.<FoliaCommandContext>builder()
                .body(context.coreCommandName())
                .args(context.args())
                .scope(CommandScope.OTHER)
                .clientClass(FoliaCommandClient.class)
                .scopeId(context.scopeId())
                .permission(context.permission())
                .senderId(senderId)
                .rawData(context)
                .build();
    }

}
