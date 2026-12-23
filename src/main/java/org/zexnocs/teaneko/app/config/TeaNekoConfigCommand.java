package org.zexnocs.teaneko.app.config;

import org.zexnocs.teaneko.app.inbound.api.ITeaNekoReceivedMessage;
import org.zexnocs.teaneko.core.command.api.*;
import org.zexnocs.teaneko.core.database.configdata.exception.ConfigDataNotFoundException;
import org.zexnocs.teaneko.core.database.configdata.exception.ConfigFieldCheckerFailureException;
import org.zexnocs.teaneko.core.database.configdata.exception.ConfigManagerNotFoundException;
import org.zexnocs.teaneko.core.database.configdata.interfaces.IConfigDataQueryService;
import org.zexnocs.teaneko.core.database.configdata.interfaces.IConfigDataService;
import org.zexnocs.teaneko.core.database.configdata.scanner.ConfigManagerScanner;
import org.zexnocs.teaneko.core.framework.description.Description;
import org.zexnocs.teaneko.core.framework.function.VoidCallable;
import org.zexnocs.teaneko.core.logger.ILogger;
import org.zexnocs.teaneko.core.utils.ObjectFieldUtil;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * 在消息所属的作用域中查询和修改配置，指令阶段跟随普通回复或分段转发结束。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.11
 * @version MC-1.0.0
 */
@Description("配置管理指令，提供注册、注销、查询配置的功能。群组中只允许群主使用该指令。")
@Command(value = {"/config", "/cfg", "/配置"},
        scope = CommandScope.ALL,
        permission = CommandPermission.OWNER,
        permissionPackage = {"teaNeko-config"})
public class TeaNekoConfigCommand {
    private final ILogger logger;
    private final ConfigManagerScanner configManagerScanner;
    private final TeaNekoConfigNamespaceScanner namespaces;
    private final IConfigDataService iConfigDataService;
    private final IConfigDataQueryService iConfigDataQueryService;

    public TeaNekoConfigCommand(ILogger logger,
                                ConfigManagerScanner configManagerScanner,
                                TeaNekoConfigNamespaceScanner namespaces,
                                IConfigDataService iConfigDataService,
                                IConfigDataQueryService iConfigDataQueryService) {
        this.logger = logger;
        this.configManagerScanner = configManagerScanner;
        this.namespaces = namespaces;
        this.iConfigDataService = iConfigDataService;
        this.iConfigDataQueryService = iConfigDataQueryService;
    }

    @Description("""
            查看已经注册的所有/具体的配置。
            规格：/cfg <?配置名称>
            如果名称为空，则以转发的形式显示所有配置。""")
    @DefaultCommand
    public CompletionStage<Void> queryCurrentConfig(CommandData<ITeaNekoReceivedMessage> commandData,
                                                    @DefaultValue("") String ruleName) {
        var data = commandData.getRawData();
        var scopeId = commandData.getScopeId();
        try {
            if (ruleName.isBlank()) {
                var visible = namespaces.forClient(data.getClient(), commandData.getScope());
                var entries = iConfigDataQueryService.queryAllConfigManagerDetailsInObject(visible, scopeId);
                if (entries.isEmpty()) {
                    return data.getMessageSender().sendReplyMessage("您没有注册任何配置喵。");
                }
                return data.getForwardMessageSender().addBotAllText(entries).sendByPart(10);
            }
            var manager = configManagerScanner.getConfigManager(ruleName);
            String text = iConfigDataQueryService.queryOneConfigManagerDetailInObject(manager, scopeId);
            return data.getMessageSender().sendTextMessage(text);
        } catch (ConfigDataNotFoundException | ConfigManagerNotFoundException e) {
            return data.getMessageSender().sendReplyMessage("未注册该配置，或者该配置不存在。");
        } catch (IllegalAccessException e) {
            logger.errorWithReport(getClass().getName(), "出现配置字段无法访问的情况喵。", e);
            return data.getMessageSender().sendReplyMessage("出现配置字段无法访问的情况喵。");
        }
    }

    @Description("""
            查看可以开启的所有/具体的配置。
            规格：/cfg all <?配置名称>
            如果配置名称为空，则以转发的形式显示所有配置。""")
    @SubCommand(value = {"all"})
    public CompletionStage<Void> queryExistingConfig(CommandData<ITeaNekoReceivedMessage> commandData,
                                                     @DefaultValue("") String ruleName) {
        var data = commandData.getRawData();
        if (ruleName.isBlank()) {
            var visible = namespaces.forClient(data.getClient(), commandData.getScope());
            var entries = iConfigDataQueryService.queryAllConfigManagerDetails(visible);
            if (entries.isEmpty()) {
                return data.getMessageSender().sendReplyMessage("当前没有任何可用的配置喵。");
            }
            return data.getForwardMessageSender().addBotAllText(entries).send();
        }
        try {
            var manager = configManagerScanner.getConfigManager(ruleName);
            var text = iConfigDataQueryService.queryOneConfigManagerDetail(manager);
            return data.getMessageSender().sendTextMessage(text);
        } catch (ConfigManagerNotFoundException e) {
            return data.getMessageSender().sendReplyMessage("配置" + ruleName + "不存在喵。");
        }
    }

    @Description("""
            注册一个配置。
            规格：/cfg reg <配置名称>
            重复注册将重置该配置。""")
    @SubCommand(value = {"reg", "register"})
    public CompletionStage<Void> registerConfig(CommandData<ITeaNekoReceivedMessage> commandData,
                                                String ruleName) {
        var sender = commandData.getRawData().getMessageSender();
        try {
            var rule = configManagerScanner.getConfigManager(ruleName);
            var visible = namespaces.forClient(commandData.getRawData().getClient(), commandData.getScope());
            if (Collections.disjoint(visible, Arrays.asList(rule.namespaces()))) {
                return sender.sendReplyMessage("配置 " + ruleName + " 不可在当前区域中注册喵。");
            }
            iConfigDataService.registerConfig(rule, commandData.getScopeId());
            return sender.sendReplyMessage("注册配置 " + ruleName + " 成功喵。");
        } catch (ConfigManagerNotFoundException e) {
            return sender.sendReplyMessage("配置" + ruleName + "不存在喵。");
        }
    }

    @Description("""
           注销一个配置。
           规格：/cfg unreg <配置名称>
           注销后会删除该配置的所有数据，且不可撤回。""")
    @SubCommand(value = {"unreg"})
    public CompletionStage<Void> unregisterConfig(CommandData<ITeaNekoReceivedMessage> commandData,
                                                  String ruleName) {
        var sender = commandData.getRawData().getMessageSender();
        try {
            var rule = configManagerScanner.getConfigManager(ruleName);
            boolean removed = iConfigDataService.unregisterConfig(rule, commandData.getScopeId());
            return sender.sendReplyMessage(removed ? "注销配置 " + ruleName + " 成功喵。" : "该配置未注册喵。");
        } catch (ConfigManagerNotFoundException e) {
            return sender.sendReplyMessage("配置" + ruleName + "不存在喵。");
        }
    }

    @Description("""
            修改某一个配置字段的值。
            规格：/cfg set <配置名称> <配置字段> <配置值>""")
    @SubCommand(value = {"set"})
    public CompletionStage<Void> setConfig(CommandData<ITeaNekoReceivedMessage> commandData,
                                           String ruleName,
                                           String configField,
                                           List<String> configValueList) {
        var configValue = String.join(" ", configValueList);
        return changeField(commandData.getRawData(), ruleName, configField, "设置成功喵",
                () -> iConfigDataService.setRuleConfigField(
                        configManagerScanner.getConfigManager(ruleName),
                        commandData.getScopeId(), configField, configValue));
    }

    @Description("""
            为某一个配置中的 list 字段添加一个值。
            规格：/cfg add <配置名称> <配置字段> <配置值>
            注意：配置字段必须是 list 类型的字段。""")
    @SubCommand(value = {"add"})
    public CompletionStage<Void> addToConfigList(CommandData<ITeaNekoReceivedMessage> commandData,
                                                 String ruleName,
                                                 String configField,
                                                 List<String> configValueList) {
        var configValue = String.join(" ", configValueList);
        return changeField(commandData.getRawData(), ruleName, configField, "已添加值 " + configValue + " 喵。",
                () -> iConfigDataService.addToRuleConfigListFiled(
                        configManagerScanner.getConfigManager(ruleName),
                        commandData.getScopeId(), configField, configValue));
    }

    @Description("""
            为某一个配置中的 list 字段删除一个值。
            规格：/cfg remove <配置名称> <配置字段> <index>
            注意：配置字段必须是 list 类型的字段。""")
    @SubCommand(value = {"remove"})
    public CompletionStage<Void> removeFromConfigList(CommandData<ITeaNekoReceivedMessage> commandData,
                                                      String ruleName,
                                                      String configField,
                                                      int index) {
        return changeField(commandData.getRawData(), ruleName, configField, "已删除索引为 " + index + " 的值喵。",
                () -> iConfigDataService.removeFromRuleConfigListFiled(
                        configManagerScanner.getConfigManager(ruleName),
                        commandData.getScopeId(), configField, index));
    }

    @Description("""
            清除某一个配置中的 list 字段。
            规格：/cfg clear <配置名称> <配置字段>
            注意：配置字段必须是 list 类型的字段。""")
    @SubCommand(value = {"clear"})
    public CompletionStage<Void> clearFromConfigList(CommandData<ITeaNekoReceivedMessage> commandData,
                                                     String ruleName,
                                                     String configField) {
        return changeField(commandData.getRawData(), ruleName, configField, "已清空喵。",
                () -> iConfigDataService.clearRuleConfigListFiled(
                        configManagerScanner.getConfigManager(ruleName),
                        commandData.getScopeId(), configField));
    }

    /**
     * 四种字段变更共用配置异常到用户反馈的映射。发送在操作结束后进行，避免将投递异常当作配置错误。
     *
     * @param data 需要回复的收件上下文
     * @param ruleName 配置名称
     * @param field 配置字段
     * @param success 成功时的操作说明
     * @param change 当前字段的变更操作
     * @return 回复的完成阶段
     */
    private CompletionStage<Void> changeField(ITeaNekoReceivedMessage data, String ruleName, String field,
                                              String success, VoidCallable change) {
        var sender = data.getMessageSender();
        String feedback;
        try {
            change.call();
            feedback = "配置 " + ruleName + " 的配置字段 " + field + " " + success;
        } catch (ConfigManagerNotFoundException e) {
            feedback = "配置" + ruleName + "不存在喵。";
        } catch (ConfigDataNotFoundException e) {
            feedback = "您尚未注册配置 " + ruleName + " 喵。";
        } catch (NoSuchFieldException e) {
            feedback = "配置 " + ruleName + " 中不存在配置字段 " + field + " 喵。";
        } catch (ObjectFieldUtil.FieldNotListException e) {
            feedback = "该字段不是列表喵。";
        } catch (IndexOutOfBoundsException e) {
            feedback = "配置字段 " + field + " 的索引超出范围喵。";
        } catch (IllegalArgumentException e) {
            feedback = "配置字段 " + field + " 的值不合法喵。";
        } catch (IllegalAccessException e) {
            feedback = "配置字段 " + field + " 无法访问喵。";
            logger.errorWithReport(getClass().getName(), feedback, e);
        } catch (ConfigFieldCheckerFailureException e) {
            feedback = "配置字段" + field + "失败喵，原因：" + e.getText();
        } catch (Exception e) {
            feedback = "发生未知错误喵，请联系开发者。";
            logger.errorWithReport(getClass().getName(), "发生未知错误。", e);
        }
        return sender.sendReplyMessage(feedback);
    }
}
