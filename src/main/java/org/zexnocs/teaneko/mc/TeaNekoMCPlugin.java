package org.zexnocs.teaneko.mc;

import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.mc.core.handler.TeaNekoCoreHandler;
import org.zexnocs.teaneko.mc.core.handler.interfaces.ITeaNekoCoreHandler;

import java.util.concurrent.atomic.AtomicReference;

/**
 * TeaNeko MC 插件入口，负责衔接 Folia 生命周期与 TeaNeko Core。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public final class TeaNekoMCPlugin extends JavaPlugin {

    private ITeaNekoCoreHandler teaNekoCoreHandler = null;
    private final AtomicReference<LifecycleState> lifecycleState =
            new AtomicReference<>(LifecycleState.NEW);


    /**
     * 初始化 Bukkit 默认配置，并启动 TeaNeko Core 的 Spring Boot 应用上下文。
     */
    @Override
    public void onEnable() {
        if (!lifecycleState.compareAndSet(LifecycleState.NEW, LifecycleState.STARTING)) {
            throw new IllegalStateException("TeaNeko MC 处于非法启动状态：" + lifecycleState.get());
        }
        try {
            saveDefaultConfig();
            getLogger().info("正在启动 TeaNeko Core 的 Spring Boot 应用上下文...");
            this.teaNekoCoreHandler = new TeaNekoCoreHandler(this);
            // 启动 Spring Boot 应用上下文，并注册所有 Core 指令到 Folia 指令系统。
            this.teaNekoCoreHandler.start();
            lifecycleState.set(LifecycleState.RUNNING);
            getLogger().info("TeaNeko MC 插件与 Spring Boot 应用上下文已启用。");
        } catch (RuntimeException exception) {
            lifecycleState.set(LifecycleState.CLOSING);
            closeCoreInjection();
            lifecycleState.set(LifecycleState.CLOSED);
            throw exception;
        }
    }

    /**
     * 关闭 TeaNeko Core 的 Spring Boot 应用上下文，并取消 Bukkit 调度任务。
     */
    @Override
    public void onDisable() {
        while (true) {
            LifecycleState current = lifecycleState.get();
            if (current == LifecycleState.CLOSING || current == LifecycleState.CLOSED) {
                return;
            }
            if (lifecycleState.compareAndSet(current, LifecycleState.CLOSING)) {
                break;
            }
        }
        closeCoreInjection();
        getServer().getGlobalRegionScheduler().cancelTasks(this);
        getServer().getAsyncScheduler().cancelTasks(this);
        lifecycleState.set(LifecycleState.CLOSED);
        getLogger().info("TeaNeko MC 插件已停用。");
    }

    /**
     * 安全关闭并释放 TeaNeko Core 上下文管理器。
     */
    private void closeCoreInjection() {
        if (teaNekoCoreHandler != null) {
            teaNekoCoreHandler.close();
            teaNekoCoreHandler = null;
        }
    }

    /**
     * 描述插件生命周期的原子状态。
     *
     * @author zExNocs
     * @date 2026/09/12
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private enum LifecycleState {
        NEW,
        STARTING,
        RUNNING,
        CLOSING,
        CLOSED
    }
}
