package org.zexnocs.teaneko.core.command;

import lombok.Builder;
import lombok.Getter;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.core.framework.description.Description;
import org.zexnocs.teaneko.core.reload.AbstractScanner;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * 根据已发布的前缀指令索引构建只读帮助信息。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("descriptionScanner")
public class CommandDescriptionScanner
        extends AbstractScanner<Map<Command, CommandDescriptionScanner.DescriptionMapData>> {
    private final CommandScanner commandScanner;

    public CommandDescriptionScanner(CommandScanner commandScanner) {
        this.commandScanner = commandScanner;
    }

    /** 在指令扫描器完成之后读取其快照。 */
    @Override
    public int getPriority() {
        return -1;
    }

    /** 同一指令的多个别名共用一份描述。 */
    @Override
    protected Map<Command, DescriptionMapData> scan() {
        var descriptions = new HashMap<Command, DescriptionMapData>();
        for (var data : commandScanner.getCommands()) {
            if (data.getCommandAnnotation().mode() != Command.CommandMode.PREFIX) {
                continue;
            }
            var subCommands = new HashMap<SubCommand, Description>();
            for (var pair : data.getSubCommands().values()) {
                var description = pair.getSecond().getAnnotation(Description.class);
                if (description != null) {
                    subCommands.put(pair.getFirst(), description);
                }
            }
            var method = data.getDefaultCommandMethod();
            descriptions.put(data.getCommandAnnotation(), DescriptionMapData.builder()
                    .commandDescription(data.getCommandType().getAnnotation(Description.class))
                    .subCommandDescriptionMap(Map.copyOf(subCommands))
                    .defaultCommandDescription(method == null ? null : method.getAnnotation(Description.class))
                    .build());
        }
        return Map.copyOf(descriptions);
    }

    /**
     * @param command 指令声明
     * @return 帮助信息，未注册时为空
     */
    public @Nullable DescriptionMapData getDescriptionData(@Nullable Command command) {
        return command == null ? null : snapshot().get(command);
    }

    /** @return 有帮助信息的只读指令集合 */
    public Set<Command> getDescriptionDataKeySet() {
        return snapshot().keySet();
    }

    /**
     * 主指令、子指令及默认方法的描述。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since 4.0.0
     * @version MC-1.0.0
     */
    @Builder
    @Getter
    public static class DescriptionMapData {
        private final @Nullable Description commandDescription;
        private final Map<SubCommand, Description> subCommandDescriptionMap;
        private final @Nullable Description defaultCommandDescription;
    }
}
