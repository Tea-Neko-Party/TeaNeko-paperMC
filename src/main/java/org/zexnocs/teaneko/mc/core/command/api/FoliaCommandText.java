package org.zexnocs.teaneko.mc.core.command.api;

import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 一次注册或生成插件描述时解析的指令展示快照。仅说明和用法可引用文案，权限节点和默认策略始终来自声明。
 *
 * @param messages 同一轮使用的指令语言表
 * @param description 帮助说明
 * @param usage 声明用法，留空时按实际标签显示
 * @param permissions 主指令、动作和子指令的权限声明
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
public record FoliaCommandText(FoliaMessages messages, String description, String usage, List<Permission> permissions) {
    private static final String PREFIX = "i18n:commands:";

    /** 同一快照可安全借给其他执行域。 */
    public FoliaCommandText {
        permissions = List.copyOf(permissions);
    }

    /**
     * 在发布绑定或写入描述文件前解析全部声明，兼容无文案引用的旧注解。
     *
     * @param messages 内置或已合并外置覆盖的指令语言表
     * @param command 顶层声明
     * @param children 带独立权限声明的子指令
     * @return 不需要再读文件的展示快照
     * @throws IllegalArgumentException 指令文案引用无效或动作权限未声明
     */
    public static FoliaCommandText resolve(FoliaMessages messages, TeaNekoMCCommand command,
                                           Collection<TeaNekoMCSubCommand> children) {
        var permissions = new ArrayList<Permission>();
        if (!command.permission().isBlank()) {
            permissions.add(new Permission(command.permission(), text(messages, command.permissionDescription()),
                    command.permissionDefault()));
        }
        for (var action : command.actions()) {
            if (action.value().isBlank()) {
                throw new IllegalArgumentException("指令动作权限不能为空。");
            }
            permissions.add(new Permission(action.value(), text(messages, action.description()),
                    action.permissionDefault()));
        }
        for (var child : children) {
            if (!child.permission().isBlank()) {
                permissions.add(new Permission(child.permission(), text(messages, child.permissionDescription()),
                        child.permissionDefault()));
            }
        }
        return new FoliaCommandText(messages, text(messages, command.description()),
                text(messages, command.usage()), permissions);
    }

    /** 外置值只作为最终文本使用，不能通过嵌套引用重新选择文件或键。 */
    private static String text(FoliaMessages messages, String value) {
        if (!value.startsWith("i18n:")) {
            return value;
        }
        if (!value.startsWith(PREFIX)) {
            throw new IllegalArgumentException("指令文案必须引用 commands 语言表：" + value);
        }
        return messages.text(value.substring(PREFIX.length()));
    }

    /**
     * @param label 本次调用的别名或生成描述时的主名称
     * @return 展示用法，绝不用于指令分发
     */
    public String usage(String label) {
        return usage.isBlank() ? "/" + label : usage;
    }

    /**
     * 以声明的节点和授权策略关联可翻译的说明。
     *
     * @param node Bukkit 权限节点
     * @param description 权限说明
     * @param permissionDefault 默认授权策略
     * @author zExNocs
     * @date 2026/12/27
     * @since MC-1.9.0
     * @version MC-1.9.0
     */
    public record Permission(String node, String description, TeaNekoMCCommand.PermissionDefault permissionDefault) {
    }
}
