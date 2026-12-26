package org.zexnocs.teaneko.mc.feature.menueditor;

import java.io.Serial;
import java.util.Map;

/**
 * 编辑器可向操作人说明的业务拒绝。只携带编辑器声明的文案键和已校验的模板标识。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
final class FoliaMenuEditException extends IllegalStateException {
    @Serial
    private static final long serialVersionUID = 1L;

    final String key;
    final Map<String, String> arguments;

    FoliaMenuEditException(String key) {
        this(key, Map.of());
    }

    FoliaMenuEditException(String key, Map<String, String> arguments) {
        super("菜单编辑操作被拒绝：" + key);
        this.key = key;
        this.arguments = Map.copyOf(arguments);
    }
}
