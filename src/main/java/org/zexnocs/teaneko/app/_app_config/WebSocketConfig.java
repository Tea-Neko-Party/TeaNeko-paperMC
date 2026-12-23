package org.zexnocs.teaneko.app._app_config;

import org.jspecify.annotations.NonNull;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.zexnocs.teaneko.app.client.TeaNekoClientScanner;

/**
 * 在 Spring 创建 WebSocket 映射时绑定已启用的客户端。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.9
 * @version MC-1.0.0
 */
@Configuration
@EnableWebSocket
public class WebSocketConfig implements WebSocketConfigurer {
    private final TeaNekoClientScanner teaNekoClientScanner;

    public WebSocketConfig(TeaNekoClientScanner teaNekoClientScanner) {
        this.teaNekoClientScanner = teaNekoClientScanner;
    }

    /**
     * 注册早于容器刷新完成，显式初始化客户端快照。后续批量初始化会复用该快照。
     *
     * @param registry 用于绑定 {@code "/ws/{value}"} 的映射注册表
     */
    @Override
    public void registerWebSocketHandlers(@NonNull WebSocketHandlerRegistry registry) {
        teaNekoClientScanner.init();
        teaNekoClientScanner.getHandlerMap().forEach((id, entry) -> {
            if (entry.second().getClient() instanceof WebSocketHandler handler) {
                registry.addHandler(handler, "/ws/" + id)
                        .setAllowedOrigins("*");
            }
        });
    }
}
