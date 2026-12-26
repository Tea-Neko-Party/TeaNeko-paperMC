package org.zexnocs.teaneko.mc.feature.menueditor.command;

import org.zexnocs.teaneko.core.actuator.task.result.TaskFuture;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandClient;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandContext;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.completion.api.CommandComplete;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaOnlinePlayerRef;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenu;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplate;
import org.zexnocs.teaneko.mc.core.menu.template.FoliaMenuTemplateService;
import org.zexnocs.teaneko.mc.feature.menueditor.FoliaMenuEditorService;
import org.zexnocs.teaneko.mc.feature.menueditor.command.completion.FoliaMenuTemplateCompletionProvider;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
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
 * @date 2026/12/27
 * @since MC-1.0.0
 * @version MC-1.9.0
 */
@Command(value = "/menutemplate", permission = CommandPermission.ALL, scope = CommandScope.ALL,
        supportedClients = FoliaCommandClient.class, taskNamespace = "mc-menu-template-command")
@TeaNekoMCCommand(description = "i18n:commands:command.menutemplate.description",
        usage = "i18n:commands:command.menutemplate.usage",
        permission = FoliaMenuEditorService.PERMISSION,
        permissionDescription = "i18n:commands:command.menutemplate.permission",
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
        var context = data.getRawData();
        return execute(data, true, player -> context.reply("command.menutemplate.help.actions",
                        Map.of("defaultRows", FoliaMenu.DEFAULT_ROWS))
                .thenCompose(ignored -> context.reply("command.menutemplate.help.style"))
                .thenCompose(ignored -> context.reply("command.menutemplate.help.draft")));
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
                                         @DefaultValue("" + FoliaMenu.DEFAULT_ROWS) int rows, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().reply("command.menutemplate.create.usage");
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
            return data.getRawData().reply("command.menutemplate.edit.usage");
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
            return data.getRawData().reply("command.menutemplate.view.usage");
        }
        return execute(data, true, player -> {
            Optional<FoliaMenuTemplate> template;
            try {
                template = templates.find(id);
            } catch (IllegalArgumentException invalidId) {
                return data.getRawData().reply("command.menutemplate.invalid_id");
            }
            if (template.isEmpty()) {
                return data.getRawData().reply("command.menutemplate.missing", Map.of("id", id));
            }
            return menus.open(player, template.get().render());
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
            return data.getRawData().reply("command.menutemplate.save.usage");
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
            return data.getRawData().reply("command.menutemplate.title.usage");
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
            return data.getRawData().reply("command.menutemplate.clear.usage");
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
            return data.getRawData().reply("command.menutemplate.reload.usage");
        }
        return execute(data, false, player -> templates.reload().thenCompose(ignored ->
                data.getRawData().reply("command.menutemplate.reloaded")));
    }

    /**
     * @param data 指令上下文
     * @param remaining 未消费参数
     * @return 模板列表发送阶段
     */
    @SubCommand("list")
    public CompletionStage<Void> list(CommandData<FoliaCommandContext> data, List<String> remaining) {
        if (!remaining.isEmpty()) {
            return data.getRawData().reply("command.menutemplate.list.usage");
        }
        return execute(data, true, player -> {
            List<String> ids = templates.ids();
            var context = data.getRawData();
            if (ids.isEmpty()) {
                return context.reply("command.menutemplate.empty");
            }
            String separator = context.display().messages().text("command.menutemplate.separator");
            return context.reply("command.menutemplate.list", Map.of("templates", String.join(separator, ids)));
        });
    }

    /**
     * 等待模板就绪后在实体域复核管理员权限，避免使用指令入口的旧权限快照执行管理操作。
     * 用户可处理的错误直接说明原因，其他故障记录一次日志；反馈仍归入原指令完成阶段。
     */
    private CompletionStage<Void> execute(CommandData<FoliaCommandContext> data, boolean waitForReady,
                                          Function<FoliaOnlinePlayerRef, CompletionStage<Void>> operation) {
        var context = data.getRawData();
        var player = context.actor().player();
        if (player.isEmpty()) {
            return context.reply("command.menutemplate.player_only");
        }
        FoliaOnlinePlayerRef reference = player.get();
        CompletionStage<Void> readiness = waitForReady ? templates.ready() : CompletableFuture.completedStage(null);
        return readiness.thenCompose(ignored -> execution.supplyForPlayer(reference, borrowed -> {
            if (!borrowed.hasPermission(FoliaMenuEditorService.PERMISSION)) {
                return context.reply("command.menutemplate.denied");
            }
            return operation.apply(reference);
        })).thenCompose(stage -> stage).exceptionallyCompose(failure -> {
            Throwable cause = TaskFuture.unwrapException(failure);
            String reason = editor.feedback(cause);
            if (reason != null) {
                return context.reply("command.menutemplate.incomplete", Map.of("reason", reason));
            }
            Logger.getLogger("TeaNeko MC").log(Level.WARNING,
                    "菜单模板管理操作失败，异常类型：{0}", cause.getClass().getName());
            return context.reply("command.menutemplate.failed");
        });
    }
}
