package org.zexnocs.teaneko.mc.core.command.utils;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextColor;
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
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
@Service
public class FoliaCommandUtils {

    /**
     * 构造仅由点击者本人执行的聊天按钮。文字按纯文本处理，指令参数由服务端生成。
     *
     * @param label 按钮文字
     * @param color 按钮颜色
     * @param command 带斜杠的完整指令
     * @param hint 悬停时显示的操作说明
     * @return 不含玩家引用或回调的可点击组件
     */
    public static Component commandButton(String label, TextColor color, String command, String hint) {
        return Component.text("[" + label + "]", color)
                .hoverEvent(Component.text(hint))
                .clickEvent(ClickEvent.runCommand(command));
    }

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
