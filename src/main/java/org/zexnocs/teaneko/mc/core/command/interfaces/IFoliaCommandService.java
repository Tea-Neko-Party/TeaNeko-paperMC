package org.zexnocs.teaneko.mc.core.command.interfaces;

import org.bukkit.plugin.java.JavaPlugin;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandContext;

import java.util.concurrent.CompletionStage;

/**
 * 定义 Spring Core 指令到 Folia 指令系统的注册与分发能力。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
public interface IFoliaCommandService {
    /**
     * 扫描并绑定全部标注 {@code @TeaNekoMCCommand} 的 Core 指令。
     *
     * @param plugin Folia 插件实例
     */
    void registerAll(JavaPlugin plugin);

    /**
     * 将一次 Folia 指令调用交给 Core 指令分发链。
     *
     * @param context Folia 指令上下文
     * @return 指令执行完成阶段
     */
    CompletionStage<Void> dispatch(FoliaCommandContext context);
}
