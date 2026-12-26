package org.zexnocs.teaneko.mc.feature.breeding.config;

import org.jspecify.annotations.Nullable;

import java.io.Serial;
import java.util.SortedSet;

/**
 * 记录解析、公式求值或实物核对失败的位置。完整诊断仅供内部排查，界面只取字段或首个变化标识。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public final class HybridValidationException extends IllegalArgumentException {
    @Serial
    private static final long serialVersionUID = 1L;

    private final String path;
    private final @Nullable String changedId;

    HybridValidationException(String resource, String path, String detail, @Nullable Throwable cause) {
        super(resource + " " + path + " " + detail, cause);
        this.path = path;
        changedId = null;
    }

    HybridValidationException(String resource, SortedSet<String> changed) {
        super(resource + " $.species / $.labels 实物或名称与当前构建不一致：" + String.join("、", changed)
                + "。请先备份外置规则，停服后换用与插件和资源包配套的文件再启动。"
                + "如需恢复旧版，请一并恢复匹配的插件、资源包与规则。");
        path = "$.species / $.labels";
        changedId = changed.first();
    }

    /** @return 配置中的字段位置，不含字段值 */
    public String path() {
        return path;
    }

    /** @return 需要重新构建的实物标识，普通校验失败时为空 */
    public @Nullable String changedId() {
        return changedId;
    }
}
