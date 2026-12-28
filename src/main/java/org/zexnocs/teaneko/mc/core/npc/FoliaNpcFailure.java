package org.zexnocs.teaneko.mc.core.npc;

import java.io.Serial;
import java.util.Map;

/**
 * 可由操作者处理的拒绝原因。只向文案层交付稳定键和具名值，不暴露持久行及底层异常。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public final class FoliaNpcFailure extends RuntimeException {
    @Serial
    private static final long serialVersionUID = 1L;
    private final String key;
    private final Map<String, String> arguments;

    FoliaNpcFailure(String key) {
        this(key, Map.of());
    }

    FoliaNpcFailure(String key, Map<String, String> arguments) {
        super("NPC 操作未完成，反馈键为 " + key);
        this.key = key;
        this.arguments = Map.copyOf(arguments);
    }

    /** @return 角色语言表中的键 */
    public String key() {
        return key;
    }

    /** @return 只用于当前提示的参数 */
    public Map<String, String> arguments() {
        return arguments;
    }
}
