package org.zexnocs.teaneko.core.command;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.command.easydata.CommandEasyData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandPermissionManager;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;

import java.util.concurrent.CompletionStage;

/**
 * 统一处理权限包的授权与禁止。显式禁止优先于等级和额外授权。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("commandPermissionManager")
public class CommandPermissionManager implements ICommandPermissionManager {
    public static final String ENABLE_NAMESPACE = "command.permission.enable";
    public static final String DISABLE_NAMESPACE = "command.permission.disable";

    private final CommandEasyData grants;
    private final CommandEasyData bans;

    /** @param service 当前应用上下文的数据库服务 */
    public CommandPermissionManager(IEasyDataService service) {
        grants = new CommandEasyData(service, ENABLE_NAMESPACE);
        bans = new CommandEasyData(service, DISABLE_NAMESPACE);
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Void> addPermission(String userId, String scopeId, String permissionId) {
        return grants.setFlag(permissionId, subjectKey(scopeId, userId), true, "添加权限");
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Void> removePermission(String userId, String scopeId, String permissionId) {
        return grants.setFlag(permissionId, subjectKey(scopeId, userId), false, "删除权限");
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Void> banPermission(String userId, String scopeId, String permissionId) {
        return bans.setFlag(permissionId, subjectKey(scopeId, userId), true, "禁止权限");
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Void> unbanPermission(String userId, String scopeId, String permissionId) {
        return bans.setFlag(permissionId, subjectKey(scopeId, userId), false, "解除禁止权限");
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasPermission(Command command, CommandData<?> data) {
        return allows(command, command.permission(), command.permissionPackage(), data);
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasPermission(Command command, DefaultCommand method, CommandData<?> data) {
        return allows(command, method.permission(), method.permissionPackage(), data);
    }

    /** {@inheritDoc} */
    @Override
    public boolean hasPermission(Command command, SubCommand method, CommandData<?> data) {
        return allows(command, method.permission(), method.permissionPackage(), data);
    }

    /** 方法可分别继承指令的等级和权限包。调试指令不能通过权限包额外授权。 */
    private boolean allows(Command command, CommandPermission level, String[] packages, CommandData<?> data) {
        var expected = level == CommandPermission.DEFAULT ? command.permission() : level;
        var required = packages.length == 0 ? command.permissionPackage() : packages;
        var actual = data.getPermission();
        if (expected == CommandPermission.DEBUG && actual != CommandPermission.DEBUG) {
            return false;
        }
        boolean sufficient = expected.getLevel() >= actual.getLevel();
        if (required.length == 0) {
            return sufficient;
        }
        String key = subjectKey(data.getScopeId(), data.getSenderId());
        for (String permission : required) {
            if (bans.get(permission).getBoolean(key)) {
                return false;
            }
        }
        if (sufficient) {
            return true;
        }
        for (String permission : required) {
            if (grants.get(permission).getBoolean(key)) {
                return true;
            }
        }
        return false;
    }

    /** 沿用查询使用的键，目标固定为权限包，作用域与用户共同标识一条授权。 */
    private static String subjectKey(String scopeId, String userId) {
        return scopeId + "@" + userId;
    }
}
