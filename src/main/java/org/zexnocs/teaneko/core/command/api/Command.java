package org.zexnocs.teaneko.core.command.api;

import org.springframework.stereotype.Component;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明指令名称、客户端范围、访问条件与匹配模式。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Component
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface Command {
    /**
     * 首个名称用于匹配和保存权限与作用域配置，改名时需核对已有配置。
     *
     * @return 主名称和别名
     */
    String[] value();

    /**
     * 指令所需的最低权限。
     * <p>默认为 DEBUG，表示只有调试权限的用户可以使用该指令。
     * <p>不要设置为 DEFAULT，否则所有用户都无法使用该指令。
     *
     * @return {@link CommandPermission }
     */
    CommandPermission permission() default CommandPermission.DEBUG;

    /**
     * 指令的作用域。
     * <p>默认所有作用域都可以使用该指令。
     * <p>不要设置为 DEFAULT，否则所有作用域都无法使用该指令。
     *
     * @return {@link CommandScope }
     */
    CommandScope scope() default CommandScope.ALL;

    /**
     * @return 支持的客户端类型，包含 {@link ICommandClient} 时对所有客户端开放
     */
    Class<? extends ICommandClient>[] supportedClients() default {ICommandClient.class};

    /**
     * 是否启动该指令。
     *
     * @return boolean
     */
    boolean enable() default true;

    /**
     * 指令的模式。
     * 默认前缀模式。
     *
     * @return {@link CommandMode }
     */
    CommandMode mode() default CommandMode.PREFIX;

    /**
     * 指令作用包。
     * 拥有其中任意一个指令包的用户都可以使用该指令。
     * 是指令的作用范围的一个额外补充。
     *
     * @return 授权包标识
     */
    String[] permissionPackage() default {};

    /**
     * 指令执行的命名空间。
     *
     * @return {@link String }
     */
    String taskNamespace() default "";

    /**
     * 声明默认入口按指令前缀或正则表达式匹配。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since 4.0.8
     * @version MC-1.0.0
     */
    enum CommandMode {
        /**
         * 前缀模式。
         * 指令以前缀开头，例如 "/help"。
         */
        PREFIX,

        /**
         * 正则模式。
         */
        REGEX,
    }
}
