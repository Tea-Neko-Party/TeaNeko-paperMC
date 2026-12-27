package org.zexnocs.teaneko.mc.core.menu;

import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.mc.core.initializer.api.ITeaNekoInitializer;

import java.util.logging.Logger;

/**
 * 在 Global 生命周期中注册菜单监听器。会话登记与状态转换使用同一把锁，
 * 平台注册、窗口清理和结果通知始终在锁外执行，允许回调观察到已停止接收。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
public abstract class FoliaMenuListener implements ITeaNekoInitializer, Listener {
    private volatile Phase phase = Phase.STOPPED;
    private Logger logger = Logger.getLogger(getClass().getName());

    /**
     * @param plugin 当前插件
     * @throws IllegalStateException 已注册、正在切换生命周期或注册期间收到关闭请求
     */
    @Override
    public final void initialize(JavaPlugin plugin) {
        synchronized (this) {
            if (phase != Phase.STOPPED) {
                throw new IllegalStateException(getClass().getSimpleName() + " 已注册或正在切换生命周期。");
            }
            phase = Phase.STARTING;
        }
        try {
            logger = plugin.getLogger();
            prepareSessions(plugin);
            plugin.getServer().getPluginManager().registerEvents(this, plugin);
            synchronized (this) {
                if (phase != Phase.STARTING) {
                    throw new IllegalStateException("注册菜单监听期间已请求关闭。");
                }
                phase = Phase.ACTIVE;
            }
        } catch (RuntimeException | Error failure) {
            phase = Phase.CLOSING;
            try {
                release();
            } catch (RuntimeException | Error cleanup) {
                if (cleanup != failure) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    /**
     * 初始化菜单独享的会话资源，失败时仍会执行清理。
     *
     * @param plugin 负责登记监听和可选通信通道的插件
     */
    protected void prepareSessions(JavaPlugin plugin) {
    }

    /** @return 当前插件的日志入口 */
    protected final Logger logger() {
        return logger;
    }

    /** @return 注册成功且尚未开始关闭时为真 */
    protected final boolean accepting() {
        return phase == Phase.ACTIVE;
    }

    /** 停止登记新请求，保留监听器以保护尚未实际关闭的窗口。 */
    protected final synchronized void stopAccepting() {
        if (phase == Phase.ACTIVE) {
            phase = Phase.DRAINING;
        }
    }

    /** 先拒绝新请求，随后结束会话并注销监听。注册未返回时由注册流程负责回滚。 */
    @Override
    public final void close() {
        synchronized (this) {
            if (phase == Phase.STOPPED || phase == Phase.CLOSING) {
                return;
            }
            boolean starting = phase == Phase.STARTING;
            phase = Phase.CLOSING;
            if (starting) {
                return;
            }
        }
        release();
    }

    /** 停服清理可能触发扩展回调，整个清理过程中都禁止重新注册。 */
    private void release() {
        try {
            closeSessions();
        } finally {
            try {
                HandlerList.unregisterAll(this);
            } finally {
                phase = Phase.STOPPED;
            }
        }
    }

    /** 结束已登记的完成阶段，释放本菜单独享的资源。 */
    protected abstract void closeSessions();

    /**
     * 区分仍需监听的窗口清理阶段和最终注销阶段。
     *
     * @author zExNocs
     * @date 2026/12/20
     * @since MC-1.0.0
     * @version MC-1.0.0
     */
    private enum Phase {
        STOPPED, STARTING, ACTIVE, DRAINING, CLOSING
    }
}
