package org.zexnocs.teaneko.app.config;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.core.command.api.CommandScope;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.*;

/**
 * 初始化时按客户端实例预计算不同消息作用域的配置命名空间。指令执行只读取不可变列表。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
public final class TeaNekoConfigNamespaceScanner
        extends AbstractScanner<Map<ITeaNekoClient, Map<CommandScope, List<String>>>> {
    private static final Map<CommandScope, List<String>> DEFAULTS = namespaces(null);
    private final IBeanScanner beans;

    public TeaNekoConfigNamespaceScanner(IBeanScanner beans) {
        this.beans = beans;
    }

    /** 按实际注入的 Bean 区分客户端，避免代理类或共享实现类掩盖声明。 */
    @Override
    protected Map<ITeaNekoClient, Map<CommandScope, List<String>>> scan() {
        var result = new IdentityHashMap<ITeaNekoClient, Map<CommandScope, List<String>>>();
        var clients = beans.getBeansWithAnnotationAndInterface(ConfigNamespace.class, ITeaNekoClient.class);
        for (var client : clients.values()) {
            result.put(client.second(), namespaces(client.first()));
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * @param client 消息来源客户端
     * @param scope 当前指令作用域
     * @return 内置命名空间与该客户端声明的命名空间，保持声明顺序且去重
     */
    public List<String> forClient(ITeaNekoClient client, CommandScope scope) {
        var available = snapshot().getOrDefault(client, DEFAULTS);
        return available.getOrDefault(scope, available.get(CommandScope.OTHER));
    }

    /** 未声明额外命名空间的客户端使用同一套内置范围。 */
    private static Map<CommandScope, List<String>> namespaces(@Nullable ConfigNamespace declaration) {
        var general = new LinkedHashSet<String>();
        general.add(TeaNekoConfigNamespaces.GENERAL);
        if (declaration != null) {
            Collections.addAll(general, declaration.generalNamespace());
        }
        var personal = new LinkedHashSet<>(general);
        var group = new LinkedHashSet<>(general);
        personal.add(TeaNekoConfigNamespaces.PRIVATE);
        group.add(TeaNekoConfigNamespaces.GROUP);
        if (declaration != null) {
            Collections.addAll(personal, declaration.privateNamespace());
            Collections.addAll(group, declaration.groupNamespace());
        }
        return Map.of(CommandScope.OTHER, List.copyOf(general), CommandScope.PRIVATE, List.copyOf(personal),
                CommandScope.GROUP, List.copyOf(group));
    }
}
