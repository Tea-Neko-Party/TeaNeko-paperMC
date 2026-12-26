package org.zexnocs.teaneko.mc.core.command.api;

import org.jspecify.annotations.Nullable;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.core.command.api.CommandPermission;
import org.zexnocs.teaneko.mc.core.world.FoliaLocationSnapshot;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletionStage;

/**
 * 保存一次 Folia 指令调用的不可变上下文，不携带 Bukkit 活对象。
 *
 * @param actor 指令发送者安全快照
 * @param locationSnapshot 玩家执行指令时的位置；非玩家发送者为空
 * @param coreCommandName Core 扫描器中的原始指令名称
 * @param label 玩家实际使用的指令标签
 * @param args 原始参数
 * @param coreMetadata Core 指令元数据
 * @param minecraftMetadata Minecraft 指令元数据
 * @param scopeId 当前 Minecraft 服务端作用域
 * @param permission 已在所属执行域捕获的 Core 权限
 * @param grantedPermissions 已授权的 Bukkit 权限节点快照
 * @param visibleOnlinePlayerNames 当前发送者可见的在线玩家名称快照
 * @param onlinePlayerNames 当前全部在线玩家名称快照
 * @param pluginVersion 当前 TeaNeko MC 版本
 * @param display 本轮绑定的指令展示快照
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
public record FoliaCommandContext(FoliaCommandActor actor,
                                  @Nullable FoliaLocationSnapshot locationSnapshot,
                                  String coreCommandName,
                                  String label,
                                  String[] args,
                                  Command coreMetadata,
                                  TeaNekoMCCommand minecraftMetadata,
                                  String scopeId,
                                  CommandPermission permission,
                                  Set<String> grantedPermissions,
                                  List<String> visibleOnlinePlayerNames,
                                  List<String> onlinePlayerNames,
                                  String pluginVersion,
                                  FoliaCommandText display) {
    /**
     * 验证上下文字段并复制参数，防止异步执行期间被外部修改。
     */
    public FoliaCommandContext {
        Objects.requireNonNull(actor, "指令发送者不能为空。");
        Objects.requireNonNull(coreCommandName, "Core 指令名称不能为空。");
        Objects.requireNonNull(label, "指令标签不能为空。");
        args = Objects.requireNonNull(args, "指令参数不能为空。").clone();
        Objects.requireNonNull(coreMetadata, "Core 指令元数据不能为空。");
        Objects.requireNonNull(minecraftMetadata, "Minecraft 指令元数据不能为空。");
        Objects.requireNonNull(scopeId, "指令作用域不能为空。");
        Objects.requireNonNull(permission, "Core 权限不能为空。");
        grantedPermissions = Set.copyOf(
                Objects.requireNonNull(grantedPermissions, "权限快照不能为空。")
        );
        visibleOnlinePlayerNames = List.copyOf(visibleOnlinePlayerNames);
        onlinePlayerNames = List.copyOf(onlinePlayerNames);
        Objects.requireNonNull(pluginVersion, "插件版本不能为空。");
        Objects.requireNonNull(display, "指令展示快照不能为空。");
    }

    /**
     * @param key 指令语言表中的纯文本键
     * @return 在发送者所属执行域送达提示的阶段
     */
    public CompletionStage<Void> reply(String key) {
        return actor.sendMessage(display.messages().text(key));
    }

    /**
     * @param key 指令语言表中的模板键
     * @param arguments 本次调用的具名参数，不解释为格式或点击动作
     * @return 在发送者所属执行域送达提示的阶段
     */
    public CompletionStage<Void> reply(String key, Map<String, ?> arguments) {
        return actor.sendMessage(display.messages().format(key, arguments));
    }

    /**
     * 让显式用法提示和帮助共用同一声明，未指定用法时沿用玩家实际输入的别名。
     *
     * @return 消息送达阶段
     */
    public CompletionStage<Void> sendUsage() {
        return reply("command.usage", Map.of("usage", display.usage(label)));
    }

    /**
     * 返回参数副本，避免调用方修改内部数组。
     *
     * @return 原始参数副本
     */
    @Override
    public String[] args() {
        return args.clone();
    }

    /**
     * 判断入口线程是否已经确认发送者拥有指定权限。
     *
     * @param permissionNode Bukkit 权限节点
     * @return 空权限或已经授权时返回 {@code true}
     */
    public boolean hasPermission(String permissionNode) {
        return permissionNode == null
                || permissionNode.isBlank()
                || grantedPermissions.contains(permissionNode);
    }
}
