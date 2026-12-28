package org.zexnocs.teaneko.mc.feature.npc.command.completion;

import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.mc.core.command.completion.api.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.command.completion.api.IFoliaCommandCompletionProvider;
import org.zexnocs.teaneko.mc.core.npc.FoliaNpcService;

import java.util.Collection;
import java.util.List;

/**
 * 只从本轮授权内存快照提供类型和短名，不查询世界、实例存储或皮肤。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
@Component
public final class NpcCompletionProvider implements IFoliaCommandCompletionProvider {
    private final FoliaNpcService npcs;

    /** @param npcs 当前实例目录 */
    public NpcCompletionProvider(FoliaNpcService npcs) {
        this.npcs = npcs;
    }

    @Override
    public Collection<String> complete(FoliaCommandCompletionContext context) {
        if (!context.commandContext().hasPermission(FoliaNpcService.ADMIN) || context.actor().player().isEmpty()) {
            return List.of();
        }
        return context.subCommand().equalsIgnoreCase("create") ? npcs.types() : npcs.names();
    }
}
