package org.zexnocs.teaneko.core.command;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.command.easydata.CommandEasyData;
import org.zexnocs.teaneko.core.command.interfaces.ICommandScopeManager;
import org.zexnocs.teaneko.core.database.easydata.core.interfaces.IEasyDataService;

import java.util.concurrent.CompletionStage;

/**
 * 管理客户端支持范围、指令作用域和额外许可。显式禁止优先。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.0
 * @version MC-1.0.0
 */
@Service("commandScopeManager")
public class CommandScopeManager implements ICommandScopeManager {
    public static final String ENABLE_NAMESPACE = "command.scope.enable";
    public static final String DISABLE_NAMESPACE = "command.scope.disable";

    private final CommandEasyData grants;
    private final CommandEasyData bans;

    /** @param service 当前应用上下文的数据库服务 */
    public CommandScopeManager(IEasyDataService service) {
        grants = new CommandEasyData(service, ENABLE_NAMESPACE);
        bans = new CommandEasyData(service, DISABLE_NAMESPACE);
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Void> setScopeAllowed(String commandId, String scopeId, boolean allowed) {
        return grants.setFlag(commandId, scopeId, allowed, allowed ? "添加区域" : "删除区域");
    }

    /** {@inheritDoc} */
    @Override
    public CompletionStage<Void> setScopeBanned(String commandId, String scopeId, boolean banned) {
        return bans.setFlag(commandId, scopeId, banned, banned ? "禁止区域" : "取消禁止区域");
    }

    /** {@inheritDoc} */
    @Override
    public boolean inScope(Command command, CommandData<?> data) {
        return allows(command, data, command.value()[0], command.scope());
    }

    /** {@inheritDoc} */
    @Override
    public boolean inScope(Command command, DefaultCommand method, CommandData<?> data) {
        return method.scope() == CommandScope.DEFAULT
                ? inScope(command, data)
                : allows(command, data, command.value()[0] + "_default", method.scope());
    }

    /** {@inheritDoc} */
    @Override
    public boolean inScope(Command command, SubCommand method, CommandData<?> data) {
        return method.scope() == CommandScope.DEFAULT
                ? inScope(command, data)
                : allows(command, data, command.value()[0] + "_" + method.value()[0], method.scope());
    }

    /** 不支持的客户端直接拒绝，作用域许可只能放宽已支持客户端的范围。 */
    private boolean allows(Command command, CommandData<?> data, String commandId, CommandScope scope) {
        for (var supported : command.supportedClients()) {
            if (!supported.isAssignableFrom(data.getClientClass())) {
                continue;
            }
            var scopeId = data.getScopeId();
            if (bans.get(commandId).getBoolean(scopeId)) {
                return false;
            }
            return scope == CommandScope.ALL || scope == data.getScope()
                    || (scope == CommandScope.DEFAULT && data.getPermission() == CommandPermission.DEBUG)
                    || grants.get(commandId).getBoolean(scopeId);
        }
        return false;
    }
}
