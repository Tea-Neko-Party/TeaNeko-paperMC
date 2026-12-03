package org.zexnocs.teaneko.mc.core.command.completion.handler;

import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandArgumentTypeHandler;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;

import java.util.Collection;
import java.util.Optional;

/**
 * 将指令参数解析为安全在线玩家引用，并使用入口线程捕获的可见玩家快照补全。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@Component
public final class OnlinePlayerArgumentTypeHandler
        implements IFoliaCommandArgumentTypeHandler<FoliaOnlinePlayerRef> {
    private final FoliaPlayerDirectory playerDirectory;

    /**
     * 创建在线玩家参数处理器。
     *
     * @param playerDirectory 玩家安全引用目录
     */
    public OnlinePlayerArgumentTypeHandler(FoliaPlayerDirectory playerDirectory) {
        this.playerDirectory = playerDirectory;
    }

    /**
     * 获取处理器目标类型。
     *
     * @return 在线玩家安全引用类型
     */
    @Override
    public Class<FoliaOnlinePlayerRef> targetType() {
        return FoliaOnlinePlayerRef.class;
    }

    /**
     * 从内存目录解析在线玩家安全引用。
     *
     * @param input 玩家名称或 UUID
     * @param commandData 当前指令数据
     * @return 在线玩家安全引用
     */
    @Override
    public Optional<FoliaOnlinePlayerRef> parse(String input, CommandData<?> commandData) {
        if (!(commandData.getRawData() instanceof FoliaCommandContext)) {
            return Optional.empty();
        }
        return playerDirectory.findOnline(input);
    }

    /**
     * 返回入口时捕获的可见在线玩家名称。
     *
     * @param context 当前补全上下文
     * @return 可见玩家名称
     */
    @Override
    public Collection<String> complete(FoliaCommandCompletionContext context) {
        return context.commandContext().visibleOnlinePlayerNames();
    }
}
