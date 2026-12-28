package org.zexnocs.teaneko.mc.core.npc.api;

import org.jspecify.annotations.Nullable;

import java.util.Objects;
import java.util.regex.Pattern;

/**
 * 一次声明一个可注册的角色，原生档案不依赖模型，模型键独立于角色类型键。
 *
 * @param type 命名空间角色类型
 * @param version 角色档案可识别的声明版本
 * @param bundle 本角色的简中语言文件名
 * @param nameKey 原生名牌使用的语言键
 * @param model 自定义外观，用空值声明仅支持原生人形
 * @param follows 是否允许地面跟随
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.10.0
 * @version MC-1.10.0
 */
public record FoliaNpcDefinition(String type, int version, String bundle, String nameKey,
                                 @Nullable String model, boolean follows) {
    private static final Pattern KEY = Pattern.compile("[a-z0-9._-]+:[a-z0-9._/-]+");

    /** @throws IllegalArgumentException 声明无法唯一定位或缺少必填内容 */
    public FoliaNpcDefinition {
        if (version < 1 || !KEY.matcher(type).matches() || model != null && !KEY.matcher(model).matches()) {
            throw new IllegalArgumentException("NPC 声明版本、类型或模型键无效。");
        }
        Objects.requireNonNull(bundle, "NPC 语言文件不能为空。");
        if (nameKey.isBlank()) {
            throw new IllegalArgumentException("NPC 名牌语言键不能为空。");
        }
    }
}
