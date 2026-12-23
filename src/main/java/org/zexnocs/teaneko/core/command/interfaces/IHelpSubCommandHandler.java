package org.zexnocs.teaneko.core.command.interfaces;

import org.zexnocs.teaneko.core.command.api.CommandData;
import org.zexnocs.teaneko.core.command.metadata.CommandMapData;

import java.util.concurrent.CompletionStage;

/**
 * 帮助指令处理器接口
 *
 * @author zExNocs
 * @date 2026/09/13
 * @since 4.0.0
 * @version MC-1.0.0
 */
public interface IHelpSubCommandHandler {
    /**
     * 帮助指令的 key。一般为 help
     *
     * @return {@link String[] } 帮助指令的 key 数组
     */
    default String[] getHelpCommandKey() {
        return new String[]{"help"};
    }

    /**
     * 处理帮助指令
     *
     * @param commandData 指令数据
     * @param mapData     指令映射数据
     * @param args        剩下的指令参数
     */
    CompletionStage<Void> handleSubHelp(
            CommandData<?> commandData,
            CommandMapData mapData,
            String[] args
    );
}
