package org.zexnocs.teaneko.mc.core.handler;

import lombok.RequiredArgsConstructor;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationContext;
import org.zexnocs.teaneko.mc.core.handler.interfaces.ITeaNekoCoreHandler;
import org.zexnocs.teaneko.mc.core.initializer.FoliaInitializerLifecycle;
import org.zexnocs.teaneko.mc.core.logger.JavaLogger;

import java.util.logging.Level;

/**
 * 拥有 Folia 插件对应的 Spring 上下文，委托初始化器生命周期管理平台资源。
 * 平台资源先于容器关闭，使资源释放仍可借用其注入服务。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since paperMC-1.0.0alpha
 * @version MC-1.0.0
 */
@RequiredArgsConstructor
public class TeaNekoCoreHandler implements ITeaNekoCoreHandler {

    /// 所隶属的 Folia 插件实例。
    private final JavaPlugin plugin;

    /// Core 注入器
    private @Nullable TeaNekoCoreInjection injection;

    /// 当前上下文内的平台资源拥有者，由本处理器在容器关闭前显式释放。
    private @Nullable FoliaInitializerLifecycle lifecycle;

    /**
     * 启动核心处理器。
     * <p>
     * 该方法在 Folia 插件的 {@code onEnable()} 方法中调用。
     * <p>
     * 该方法同时处理 Folia 到 TeaNeko Core 之间的初始化，例如指令注入。
     */
    @Override
    public synchronized void start() {
        if (injection != null) {
            throw new IllegalStateException("TeaNeko Core 处理器已经启动。");
        }
        // 开启注入器
        injection = new TeaNekoCoreInjection(plugin);
        try {
            injection.start();
            injection.getBean(JavaLogger.class).setLogger(plugin.getLogger());
            lifecycle = injection.getBean(FoliaInitializerLifecycle.class);
            lifecycle.start(plugin);
        } catch (RuntimeException | Error exception) {
            // 启动过程保持事务性，调用方即使忘记清理也不会遗留已启动的资源。
            try {
                close();
            } catch (RuntimeException | Error closeException) {
                if (closeException != exception) {
                    exception.addSuppressed(closeException);
                }
            }
            throw exception;
        }
    }

    /**
     * 先释放平台资源，再关闭 Spring 上下文。平台清理失败也不能跳过容器关闭。
     */
    @Override
    public synchronized void close() {
        try {
            if (lifecycle != null) {
                try {
                    lifecycle.close();
                } finally {
                    lifecycle = null;
                }
            }
        } finally {
            if (injection != null) {
                try {
                    injection.close();
                } catch (RuntimeException exception) {
                    plugin.getLogger().log(Level.SEVERE, "关闭 Spring Boot 应用上下文失败。", exception);
                } finally {
                    injection = null;
                }
            }
        }
    }

    /**
     * 获取 spring boot application 的上下文。
     *
     * @return spring boot application 的上下文
     * @throws IllegalStateException 核心处理器尚未启动或已经关闭时抛出
     */
    @Override
    public ApplicationContext getApplicationContext() {
        if (injection == null) {
            throw new IllegalStateException("TeaNeko Core 处理器尚未启动或已经关闭。");
        }
        return injection.getApplicationContext();
    }

}
