package org.zexnocs.teaneko.app.client;

import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.client.api.TeaNekoClient;
import org.zexnocs.teaneko.core.framework.pair.Pair;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.HashMap;
import java.util.Map;

/**
 * 收集已启用的客户端声明，供连接注册和客户端查找共享。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
@Service
public class TeaNekoClientScanner extends AbstractScanner<Map<String, Pair<TeaNekoClient, ITeaNekoClient>>> {
    private final IBeanScanner beanScanner;

    public TeaNekoClientScanner(IBeanScanner beanScanner) {
        this.beanScanner = beanScanner;
    }

    /** 同一标识只能有一个启用的客户端。 */
    @Override
    protected Map<String, Pair<TeaNekoClient, ITeaNekoClient>> scan() {
        var handlers = new HashMap<String, Pair<TeaNekoClient, ITeaNekoClient>>();
        var clients = beanScanner.getBeansWithAnnotationAndInterface(TeaNekoClient.class, ITeaNekoClient.class);
        for (var pair : clients.values()) {
            var declaration = pair.first();
            if (declaration.enabled() && handlers.putIfAbsent(declaration.value(), pair) != null) {
                throw new IllegalStateException("客户端标识重复：" + declaration.value());
            }
        }
        return Map.copyOf(handlers);
    }

    /** @return 已启用的客户端及声明的只读快照 */
    public Map<String, Pair<TeaNekoClient, ITeaNekoClient>> getHandlerMap() {
        return snapshot();
    }

    /**
     * @param key 客户端名称
     * @return 客户端及声明，未注册时为空
     */
    public @Nullable Pair<TeaNekoClient, ITeaNekoClient> getPair(String key) {
        return snapshot().get(key);
    }
}
