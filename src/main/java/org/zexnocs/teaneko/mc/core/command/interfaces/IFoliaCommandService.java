package org.zexnocs.teaneko.mc.core.command.interfaces;

import org.bukkit.plugin.java.JavaPlugin;

/**
 * 定义 Spring Core 指令到 Folia 指令系统的注册与分发能力。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandService extends IFoliaCommandDispatcher {
    /**
     * 扫描并绑定全部标注 {@code @TeaNekoMCCommand} 的 Core 指令。
     *
     * @param plugin Folia 插件实例
     */
    void registerAll(JavaPlugin plugin);
}
