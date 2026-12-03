package org.zexnocs.teaneko.mc.core.menu.command;

import org.zexnocs.teaneko.core.actuator.task.TaskFuture;
import org.zexnocs.teaneko.core.command.CommandData;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuButton;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.command.completion.FoliaMenuTemplateCompletionProvider;
import org.zexnocs.teaneko.mc.core.menu.editor.FoliaMenuEditorService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateText;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * 管理箱子菜单模板的草稿、文字覆盖、预览和异步保存。所有管理操作重新进入玩家实体域授权，
 * 自由文字通过末尾列表参数绑定，预览图标不会关联业务按钮动作。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Command(value = "/menutemplate", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-menu-template-command")
@TeaNekoMCCommand(description = "创建、编辑和保存菜单外观模板。",
        usage = "/menutemplate <create|edit|view|save|name|lore|title|clear|reload|list> [参数]",
        permission = FoliaMenuEditorService.PERMISSION,
        permissionDescription = "允许管理菜单模板及编辑草稿。",
        permissionDefault = TeaNekoMCCommand.PermissionDefault.OP)
public final class FoliaMenuTemplateCommand {
    private final FoliaMenuEditorService editor;
    private final FoliaMenuTemplateService templates;
    private final FoliaMenuService menus;
    private final FoliaExecutionService execution;

    /**
     * @param editor 管理员草稿编辑器
     * @param templates 模板文件与内存快照
     * @param menus 只读预览窗口
     * @param execution 玩家实体域入口
     */
    public FoliaMenuTemplateCommand(FoliaMenuEditorService editor, FoliaMenuTemplateService templates,
                                    FoliaMenuService menus, FoliaExecutionService execution) {
        this.editor = editor;
        this.templates = templates;
        this.menus = menus;
        this.execution = execution;
    }

    /**
     * @param data 指令上下文
     * @param args 未识别参数
     * @return 使用说明发送阶段
     */
    @DefaultCommand
    public CompletionStage<Void> help(CommandData<FoliaCommandContext> data, List<String> args) {
        return execute(data, true, player -> data.getRawData().actor().sendMessage(
                        "/menutemplate create <ID> [1-6行，默认6]；edit [ID]；view <ID>；save；list；reload")
                .thenCompose(ignored -> data.getRawData().actor().sendMessage(
                        "选中图标后：name [名称]；lore [第一行 | 第二行]；title <标题>；clear。文字支持 MiniMessage 样式。"))
                .thenCompose(ignored -> data.getRawData().actor().sendMessage(
                        "关闭窗口保留草稿，edit 无参数重开。退出或 create/edit <ID> 丢弃未保存内容，save 才会写入文件。")));
    }

    /**
     * @param data 指令上下文
     * @param id 新模板标识
     * @param rows 箱子行数，默认六
     * @param remaining 未消费参数
     * @return 创建并打开草稿的阶段
     */
    @SubCommand("create")
    public CompletionStage<Void> create(CommandData<FoliaCommandContext> data, String id,
                                         @CommandComplete({"1", "2", "3", "4", "5", "6"})
                                         @DefaultValue("6") int rows, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate create <ID> [行数]");
        }
        return execute(data, true, player -> editor.create(player, id, rows));
    }

    /**
     * @param data 指令上下文
     * @param id 原模板标识，空值表示重开当前草稿
     * @param remaining 未消费参数
     * @return 编辑器实际打开的阶段
     */
    @SubCommand("edit")
    public CompletionStage<Void> edit(CommandData<FoliaCommandContext> data,
                                       @CommandComplete(providers = FoliaMenuTemplateCompletionProvider.class)
                                       @DefaultValue("") String id, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate edit [ID]");
        }
        return execute(data, true, player -> id.isEmpty() ? editor.reopen(player) : editor.edit(player, id));
    }

    /**
     * @param data 指令上下文
     * @param id 已保存的模板标识
     * @param remaining 未消费参数
     * @return 预览窗口实际打开的阶段
     */
    @SubCommand("view")
    public CompletionStage<Void> view(CommandData<FoliaCommandContext> data,
                                       @CommandComplete(providers = FoliaMenuTemplateCompletionProvider.class)
                                       String id, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate view <ID>");
        }
        return execute(data, true, player -> {
            var template = templates.find(id)
                    .orElseThrow(() -> new IllegalArgumentException("找不到菜单模板：" + id));
            Map<Integer, FoliaMenuButton> buttons = new HashMap<>();
            for (var entry : template.slots().entrySet()) {
                buttons.put(entry.getKey(), new FoliaMenuButton(entry.getValue().createItem()));
            }
            return menus.open(player,
                    new FoliaMenu(FoliaMenuTemplateText.render(template.title()), template.rows(), buttons));
        });
    }

    /**
     * @param data 指令上下文
     * @param remaining 未消费参数
     * @return 文件提交与编辑器反馈完成阶段
     */
    @SubCommand("save")
    public CompletionStage<Void> save(CommandData<FoliaCommandContext> data, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate save");
        }
        return execute(data, true, editor::save);
    }

    /**
     * @param data 指令上下文
     * @param words 名称文字，省略时恢复原名称
     * @return 更新选中图标名称的阶段
     */
    @SubCommand("name")
    public CompletionStage<Void> name(CommandData<FoliaCommandContext> data, List<String> words) {
        String name = words.isEmpty() ? null : String.join(" ", words);
        return execute(data, true, player -> editor.setName(player, name));
    }

    /**
     * @param data 指令上下文
     * @param words 描述文字，用竖线分行，省略时清空描述
     * @return 更新选中图标描述的阶段
     */
    @SubCommand("lore")
    public CompletionStage<Void> lore(CommandData<FoliaCommandContext> data, List<String> words) {
        List<String> lines = words.isEmpty() ? List.of()
                : Arrays.stream(String.join(" ", words).split("\\|", -1)).map(String::strip).toList();
        return execute(data, true, player -> editor.setLore(player, lines));
    }

    /**
     * @param data 指令上下文
     * @param words 新标题的全部文字
     * @return 更新草稿标题的阶段
     */
    @SubCommand("title")
    public CompletionStage<Void> title(CommandData<FoliaCommandContext> data, List<String> words) {
        if (words.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate title <标题>");
        }
        return execute(data, true, player -> editor.setTitle(player, String.join(" ", words)));
    }

    /**
     * @param data 指令上下文
     * @param remaining 未消费参数
     * @return 清除选中图标的阶段
     */
    @SubCommand("clear")
    public CompletionStage<Void> clear(CommandData<FoliaCommandContext> data, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate clear");
        }
        return execute(data, true, editor::clear);
    }

    /**
     * @param data 指令上下文
     * @param remaining 未消费参数
     * @return 文件重载与结果反馈的阶段，草稿仍保留其原版本
     */
    @SubCommand("reload")
    public CompletionStage<Void> reload(CommandData<FoliaCommandContext> data, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate reload");
        }
        return execute(data, false, player -> templates.reload().thenCompose(ignored ->
                data.getRawData().actor().sendMessage("菜单模板已重载；现有草稿保留，保存时仍会检查版本冲突。")));
    }

    /**
     * @param data 指令上下文
     * @param remaining 未消费参数
     * @return 模板列表发送阶段
     */
    @SubCommand("list")
    public CompletionStage<Void> list(CommandData<FoliaCommandContext> data, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().actor().sendMessage("用法：/menutemplate list");
        }
        return execute(data, true, player -> {
            List<String> ids = templates.ids();
            return data.getRawData().actor().sendMessage(ids.isEmpty()
                    ? "尚未保存菜单模板。" : "菜单模板：" + String.join("、", ids));
        });
    }

    /**
     * 等待模板就绪后在实体域复核管理员权限，避免使用指令入口的旧权限快照执行管理操作。
     * 用户可处理的错误直接说明原因，其他故障记录一次日志；反馈仍归入原指令完成阶段。
     */
    private CompletionStage<Void> execute(CommandData<FoliaCommandContext> data, boolean waitForReady,
                                          Function<FoliaOnlinePlayerRef, CompletionStage<Void>> operation) {
        var actor = data.getRawData().actor();
        var player = actor.player();
        if (player.isEmpty()) {
            return actor.sendMessage("菜单模板管理需要由游戏内管理员执行。");
        }
        FoliaOnlinePlayerRef reference = player.get();
        CompletionStage<Void> readiness = waitForReady ? templates.ready() : CompletableFuture.completedStage(null);
        return readiness.thenCompose(ignored -> execution.supplyForPlayer(reference, borrowed -> {
            if (!borrowed.hasPermission(FoliaMenuEditorService.PERMISSION)) {
                throw new SecurityException("你已没有菜单模板管理权限。");
            }
            return operation.apply(reference);
        })).thenCompose(stage -> stage).exceptionallyCompose(failure -> {
            Throwable cause = TaskFuture.unwrapException(failure);
            if (cause instanceof IllegalArgumentException || cause instanceof IllegalStateException
                    || cause instanceof SecurityException || cause instanceof CancellationException) {
                return actor.sendMessage("菜单模板操作未完成：" + cause.getMessage());
            }
            Logger.getLogger("TeaNeko MC").log(Level.WARNING, "菜单模板管理操作失败。", cause);
            return actor.sendMessage("菜单模板操作失败，请查看服务端日志；未保存的草稿仍可继续编辑。");
        });
    }
}
