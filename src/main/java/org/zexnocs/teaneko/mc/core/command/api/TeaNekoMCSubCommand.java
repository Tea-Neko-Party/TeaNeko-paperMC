package org.zexnocs.teaneko.mc.core.command.api;

import org.zexnocs.teaneko.core.command.api.SubCommand;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 为 Core 子指令声明独立的 Minecraft 权限元数据。
 * <p>
 * 展示文案使用 {@code i18n:commands:文案键}。节点、名称、参数和授权策略不参与翻译。
 * 该注解必须与 {@link SubCommand} 同时使用。
 * 未标注时，子指令沿用顶级 {@link TeaNekoMCCommand} 的 Bukkit 权限。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 * @see TeaNekoMCCommand
 * @see SubCommand
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface TeaNekoMCSubCommand {
    /**
     * 获取子指令要求的 Bukkit 权限节点。
     *
     * @return 权限节点；留空时沿用顶级指令权限
     */
    String permission() default "";

    /**
     * 获取权限节点的说明。
     *
     * @return 权限说明
     */
    String permissionDescription() default "";

    /**
     * 获取权限节点的默认授权策略。
     *
     * @return 默认授权策略
     */
    TeaNekoMCCommand.PermissionDefault permissionDefault()
            default TeaNekoMCCommand.PermissionDefault.TRUE;
}
