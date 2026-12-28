package org.zexnocs.teaneko.mc.core.recipe.bridge;

import io.netty.channel.Channel;
import org.jspecify.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.function.ToIntBiFunction;

/**
 * 由独立引导提供的原生配方同步入口。插件仅交付公开边界及受支持的协议查询，不传递玩家、业务表或权限。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.11.0
 * @version MC-1.11.0
 */
public interface IFoliaRecipeBridge {
    /**
     * 在工作站已注册的全局生命周期内绑定，连接查询仅可同步读取同一会话已发布的协议身份。
     *
     * @param reserved 插件声明使用的完整配方键，始终排除
     * @param publicNamespaces 经服主明确许可公开的数据包配方命名空间
     * @param protocol ViaVersion 对当前连接的协议判定，返回负数表示无法确认，未安装时为空
     * @return 仅作用于本次绑定的幂等撤销操作
     * @throws IllegalStateException 同期已有原生配方提供者
     */
    Runnable bind(Set<String> reserved, Set<String> publicNamespaces, @Nullable ToIntBiFunction<UUID, Channel> protocol);
}
