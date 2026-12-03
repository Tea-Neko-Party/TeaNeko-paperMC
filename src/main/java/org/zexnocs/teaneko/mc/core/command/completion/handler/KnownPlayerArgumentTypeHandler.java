package org.zexnocs.teaneko.mc.core.command.completion.handler;

import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.completion.interfaces.IFoliaCommandArgumentTypeHandler;
import org.zexnocs.teaneko.mc.core.command.completion.model.FoliaCommandCompletionContext;
import org.zexnocs.teaneko.mc.core.execution.FoliaKnownPlayerRef;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Optional;

/**
 * 将指令参数解析为安全历史玩家引用，并过滤发送者不可见的在线玩家名称。
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@Component
public final class KnownPlayerArgumentTypeHandler
        implements IFoliaCommandArgumentTypeHandler<FoliaKnownPlayerRef> {
    private final FoliaPlayerDirectory playerDirectory;

    /**
     * 创建历史玩家参数处理器。
     *
     * @param playerDirectory 玩家安全引用目录
     */
    public KnownPlayerArgumentTypeHandler(FoliaPlayerDirectory playerDirectory) {
        this.playerDirectory = playerDirectory;
    }

    /**
     * 获取处理器目标类型。
     *
     * @return 历史玩家安全引用类型
     */
    @Override
    public Class<FoliaKnownPlayerRef> targetType() {
        return FoliaKnownPlayerRef.class;
    }

    /**
     * 从内存目录解析历史玩家安全引用。
     *
     * @param input 玩家名称或 UUID
     * @param commandData 当前指令数据
     * @return 历史玩家安全引用
     */
    @Override
    public Optional<FoliaKnownPlayerRef> parse(String input, CommandData<?> commandData) {
        if (!(commandData.getRawData() instanceof FoliaCommandContext)) {
            return Optional.empty();
        }
        return playerDirectory.findKnown(input);
    }

    /**
     * 返回历史玩家名称，并过滤当前在线但对发送者不可见的玩家。
     *
     * @param context 当前补全上下文
     * @return 历史玩家名称
     */
    @Override
    public Collection<String> complete(FoliaCommandCompletionContext context) {
        var visible = new HashSet<String>();
        context.commandContext().visibleOnlinePlayerNames().stream()
                .map(name -> name.toLowerCase(Locale.ROOT))
                .forEach(visible::add);
        var online = new HashSet<String>();
        context.commandContext().onlinePlayerNames().stream()
                .map(name -> name.toLowerCase(Locale.ROOT))
                .forEach(online::add);
        return playerDirectory.knownPlayerNames().stream()
                .filter(name -> !online.contains(name.toLowerCase(Locale.ROOT))
                        || visible.contains(name.toLowerCase(Locale.ROOT)))
                .toList();
    }
}
