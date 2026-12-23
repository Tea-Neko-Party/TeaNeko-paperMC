package org.zexnocs.teaneko.app.config;

import jakarta.annotation.PreDestroy;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.app.client.api.ITeaNekoClient;
import org.zexnocs.teaneko.app.utils.TeaNekoScopeService;
import org.zexnocs.teaneko.core.database.configdata.api.IConfigKey;
import org.zexnocs.teaneko.core.framework.lifecycle.RegistrationSlot;

import java.util.UUID;

/**
 * 使用当前容器的作用域解析规则创建配置键。直接传入作用域标识时无需访问服务。
 *
 * @author zExNocs
 * @date 2026/12/21
 * @since 4.1.3
 * @version MC-1.0.0
 */
@Service
@RequiredArgsConstructor
public class TeaNekoConfigKey implements IConfigKey {
    private static final RegistrationSlot<TeaNekoScopeService> SCOPES = new RegistrationSlot<>("作用域解析服务");
    private @Nullable String scopeId;
    private @Nullable Runnable unbind;

    /** @param teaNekoScopeService 当前容器的作用域解析服务 */
    @Autowired
    public TeaNekoConfigKey(TeaNekoScopeService teaNekoScopeService) {
        unbind = SCOPES.bindBorrowed(teaNekoScopeService);
    }

    /** 仅撤回当前容器登记的兼容构造入口。 */
    @PreDestroy
    private void releaseBinding() {
        if (unbind != null) {
            unbind.run();
        }
    }

    /**
     * 使用群 ID 构造配置键。
     *
     * @param client 当前平台客户端
     * @param groupId 群 ID
     * @throws IllegalStateException 作用域解析服务尚未就绪或已经关闭
     */
    public TeaNekoConfigKey(ITeaNekoClient client, String groupId) {
        this.scopeId = SCOPES.requireReady().getGroupScopeId(client, groupId);
    }

    /**
     * 直接使用 scope ID 构造配置键。
     *
     * @param scopeId scope ID
     */
    public TeaNekoConfigKey(String scopeId) {
        this.scopeId = scopeId;
    }

    /**
     * 使用用户 ID 构造配置键。
     *
     * @param userId 用户 ID
     * @throws IllegalStateException 作用域解析服务尚未就绪或已经关闭
     */
    public TeaNekoConfigKey(UUID userId) {
        this.scopeId = SCOPES.requireReady().getPrivateScopeId(userId);
    }

    /**
     * 获取配置键。
     *
     * @return 配置键
     */
    @Override
    public @Nullable String getKey() {
        return scopeId;
    }
}
