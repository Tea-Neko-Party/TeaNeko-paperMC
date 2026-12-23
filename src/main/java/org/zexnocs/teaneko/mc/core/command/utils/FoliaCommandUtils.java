package org.zexnocs.teaneko.mc.core.command.utils;

import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.logging.Level;

/**
 * 提供不依赖 Bukkit 活对象的 Folia 指令通用工具。
 *
 * @author zExNocs
 * @date 2026/09/12
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Service
public class FoliaCommandUtils {

    /**
     * 将 Core 指令名规范化为 Bukkit 可识别的小写名称。
     *
     * @param commandName 原始指令名
     * @return 去除斜杠和命名空间后的名称
     */
    public static String normalizeCommandName(String commandName) {
        if (commandName == null) {
            return "";
        }
        String normalized = commandName.trim().toLowerCase(Locale.ROOT);
        int namespaceIndex = normalized.lastIndexOf(':');
        if (namespaceIndex >= 0) {
            normalized = normalized.substring(namespaceIndex + 1);
        }
        while (normalized.startsWith("/")) {
            normalized = normalized.substring(1);
        }
        return normalized;
    }

    /**
     * 记录指令异常并向发送者返回统一提示。
     *
     * @param context 指令上下文
     * @param action 中文操作名称
     * @param exception 失败原因
     * @return 消息发送完成阶段
     */
    public CompletionStage<Void> reportFailure(FoliaCommandContext context,
                                                       String action,
                                                       Throwable exception) {
        java.util.logging.Logger.getLogger("TeaNeko MC").log(Level.WARNING, action, exception);
        return context.actor().sendMessage(action + "，请稍后重试。");
    }

    /**
     * 返回一个已经完成的空阶段。
     *
     * @return 已完成阶段
     */
    public CompletionStage<Void> completed() {
        return CompletableFuture.completedFuture(null);
    }
}
