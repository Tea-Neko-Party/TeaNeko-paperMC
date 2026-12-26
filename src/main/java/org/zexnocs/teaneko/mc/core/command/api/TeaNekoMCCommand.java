package org.zexnocs.teaneko.mc.core.command.api;

import lombok.Getter;
import org.zexnocs.teaneko.core.command.api.Command;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明一个 Core 指令需要注册为 Minecraft 指令，并提供插件描述文件所需元数据。
 * <p>
 * 展示文案使用 {@code i18n:commands:文案键}。节点、名称、参数和授权策略不参与翻译。
 * 该注解必须与 {@link Command} 同时使用。
 * 未标注本注解的 Core 指令不会写入 plugin.yml，也不会绑定到 Folia。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 * @see Command
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface TeaNekoMCCommand {
    /**
     * 获取显示在插件帮助中的指令说明。
     *
     * @return 指令说明
     */
    String description() default "";

    /**
     * 获取参数错误时显示的用法。
     *
     * @return 指令用法；留空时自动使用主指令名称
     */
    String usage() default "";

    /**
     * 获取 Bukkit 权限节点。
     *
     * @return 权限节点；留空时仅使用 Core 权限系统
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
    PermissionDefault permissionDefault() default PermissionDefault.TRUE;

    /** @return 指令打开界面后的独立动作权限，由动作在执行时校验 */
    ActionPermission[] actions() default {};

    /**
     * 把界面操作所需权限写入插件描述，不改变指令本身的准入条件。
     *
     * @author zExNocs
     * @date 2026/12/23
     * @since MC-1.1.0
     * @version MC-1.1.0
     */
    @Retention(RetentionPolicy.RUNTIME)
    @Target({})
    @interface ActionPermission {
        /** @return 动作权限节点 */
        String value();

        /** @return 管理员可见的权限说明 */
        String description();

        /** @return 默认授权策略 */
        PermissionDefault permissionDefault() default PermissionDefault.OP;
    }

    /**
     * 定义 Bukkit 权限节点支持的默认授权策略。
     *
     * @author zExNocs
     * @date 2026/09/13
     * @since paperMC-1.0.0alpha
     * @version MC-1.0.0
     */
    @Getter
    enum PermissionDefault {
        TRUE("true"),
        FALSE("false"),
        OP("op"),
        NOT_OP("not op");

        /**
         * 获取 plugin.yml 使用的文本值。
         */
        private final String yamlValue;

        PermissionDefault(String yamlValue) {
            this.yamlValue = yamlValue;
        }
    }
}
