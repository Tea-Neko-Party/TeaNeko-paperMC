package org.zexnocs.teaneko.mc.build;

import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.mc.TeaNekoMCPlugin;
import org.zexnocs.teaneko.mc.core.command.api.FoliaCommandText;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandIntrospectionUtils;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import tools.jackson.core.json.JsonWriteFeature;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/**
 * 在构建期扫描已编译的 Minecraft 指令类并生成 Folia plugin.yml。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since paperMC-1.0.0alpha
 * @version MC-1.9.0
 * @see TeaNekoMCCommand
 */
public final class TeaNekoPluginDescriptorGenerator {
    private static final JsonMapper QUOTED_SCALAR = JsonMapper.builder()
            .enable(JsonWriteFeature.ESCAPE_NON_ASCII)
            .build();
    private static final String PLUGIN_NAME = "TeaNekoMC";
    private static final String PLUGIN_PREFIX = "TeaNeko MC";
    private static final String PLUGIN_MAIN_CLASS = TeaNekoMCPlugin.class.getName();

    private TeaNekoPluginDescriptorGenerator() {
    }

    /**
     * 扫描参数指定的类目录并写入 plugin.yml。
     *
     * @param args 依次为输出文件、插件版本、Folia API 版本及一个或多个类目录
     * @throws IllegalArgumentException 缺少必要的生成参数
     * @throws IOException 扫描类目录或写入文件失败时抛出
     * @throws ClassNotFoundException 扫描到的类无法加载时抛出
     */
    public static void main(String[] args) throws IOException, ClassNotFoundException {
        if (args.length < 4) {
            throw new IllegalArgumentException("生成 plugin.yml 需要输出路径、插件版本、Folia API 版本和类目录。");
        }

        Path outputFile = Path.of(args[0]);
        String version = args[1];
        String foliaVersion = args[2];
        List<Class<?>> classes = new ArrayList<>();
        for (int index = 3; index < args.length; index++) {
            classes.addAll(TeaNekoClassScanner.scan(Path.of(args[index]), false));
        }

        var messages = FoliaMessages.bundled("commands");
        List<CommandDefinition> commands = classes.stream()
                .map(type -> toCommandDefinition(type, messages))
                .filter(Objects::nonNull)
                .sorted(Comparator.comparing(CommandDefinition::primaryName))
                .toList();
        validateUniqueNames(commands);

        Files.createDirectories(outputFile.getParent());
        String yaml = buildYaml(version, foliaVersion, messages.text("plugin.description"), commands);
        Files.writeString(outputFile, yaml, StandardCharsets.UTF_8);
        System.out.println("已自动生成 plugin.yml，共包含 " + commands.size() + " 个 Minecraft 指令。");
    }

    /**
     * 将同时带有两个指令注解的类转换为描述文件定义。
     *
     * @param commandClass 待检查类
     * @param messages 仅来自构建输入的内置语言表
     * @return 指令定义；不是 Minecraft 指令时返回 {@code null}
     */
    private static CommandDefinition toCommandDefinition(Class<?> commandClass, FoliaMessages messages) {
        Command coreMetadata = commandClass.getAnnotation(Command.class);
        TeaNekoMCCommand minecraftMetadata = commandClass.getAnnotation(TeaNekoMCCommand.class);
        if (coreMetadata == null || minecraftMetadata == null) {
            return null;
        }
        if (coreMetadata.mode() != Command.CommandMode.PREFIX) {
            throw new IllegalStateException("@TeaNekoMCCommand 不支持正则指令：" + commandClass.getName());
        }
        if (coreMetadata.value().length == 0) {
            throw new IllegalStateException("Minecraft 指令缺少主名称：" + commandClass.getName());
        }

        String primaryName = normalizeAndValidateName(coreMetadata.value()[0], commandClass);
        List<String> aliases = new ArrayList<>();
        for (int index = 1; index < coreMetadata.value().length; index++) {
            aliases.add(normalizeAndValidateName(coreMetadata.value()[index], commandClass));
        }
        var children = FoliaCommandIntrospectionUtils.getMinecraftSubCommandMetadata(commandClass);
        var display = FoliaCommandText.resolve(messages, minecraftMetadata, children.values());
        return new CommandDefinition(primaryName, List.copyOf(aliases), minecraftMetadata, display);
    }

    /**
     * 规范化并验证 Bukkit 指令名称。
     *
     * @param originalName Core 原始名称
     * @param commandClass 指令类
     * @return Bukkit 指令名称
     */
    private static String normalizeAndValidateName(String originalName, Class<?> commandClass) {
        String name = FoliaCommandUtils.normalizeCommandName(originalName);
        if (name.isBlank() || name.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalStateException("Minecraft 指令名称无效：" + commandClass.getName());
        }
        return name;
    }

    /**
     * 验证主名称与别名在全部指令中没有冲突。
     *
     * @param commands 指令定义
     */
    private static void validateUniqueNames(List<CommandDefinition> commands) {
        Map<String, String> ownerByName = new LinkedHashMap<>();
        for (CommandDefinition command : commands) {
            validateUniqueName(ownerByName, command.primaryName(), command.primaryName());
            for (String alias : command.aliases()) {
                validateUniqueName(ownerByName, alias, command.primaryName());
            }
        }
    }

    /**
     * 验证一个名称尚未被其他主指令占用。
     *
     * @param ownerByName 名称所有者映射
     * @param name 待验证名称
     * @param owner 当前主指令
     */
    private static void validateUniqueName(Map<String, String> ownerByName, String name, String owner) {
        String existingOwner = ownerByName.putIfAbsent(name, owner);
        if (existingOwner != null && !existingOwner.equals(owner)) {
            throw new IllegalStateException("Minecraft 指令名称冲突：" + name
                    + " 同时属于 " + existingOwner + " 和 " + owner);
        }
    }

    /**
     * 构造完整的 Folia 插件描述文件内容。
     *
     * @param version 插件版本
     * @param foliaVersion 编译时所用的 Folia API 版本
     * @param description 内置插件简介
     * @param commands 指令定义
     * @return YAML 文本
     */
    private static String buildYaml(String version, String foliaVersion, String description,
                                    List<CommandDefinition> commands) {
        StringBuilder yaml = new StringBuilder();
        yaml.append("name: ").append(quote(PLUGIN_NAME)).append('\n');
        yaml.append("prefix: ").append(quote(PLUGIN_PREFIX)).append('\n');
        yaml.append("version: ").append(quote(version)).append('\n');
        yaml.append("main: ").append(quote(PLUGIN_MAIN_CLASS)).append('\n');
        yaml.append("description: ").append(quote(description))
                .append('\n');
        yaml.append("api-version: ").append(quote(foliaVersion)).append('\n');
        yaml.append("folia-supported: true\n");
        yaml.append("softdepend: [ViaVersion]\n");
        yaml.append("author: ").append(quote("zExNocs")).append('\n');

        if (!commands.isEmpty()) {
            yaml.append("commands:\n");
            for (CommandDefinition command : commands) {
                appendCommand(yaml, command);
            }
        }
        appendPermissions(yaml, commands);
        return yaml.toString();
    }

    /**
     * 向 YAML 中追加一个指令声明。
     *
     * @param yaml YAML 构造器
     * @param command 指令定义
     */
    private static void appendCommand(StringBuilder yaml, CommandDefinition command) {
        TeaNekoMCCommand metadata = command.metadata();
        yaml.append("  ").append(command.primaryName()).append(":\n");
        var display = command.display();
        if (!display.description().isBlank()) {
            yaml.append("    description: ").append(quote(display.description())).append('\n');
        }
        yaml.append("    usage: ").append(quote(display.usage(command.primaryName()))).append('\n');
        if (!command.aliases().isEmpty()) {
            yaml.append("    aliases:\n");
            for (String alias : command.aliases()) {
                yaml.append("      - ").append(quote(alias)).append('\n');
            }
        }
        if (!metadata.permission().isBlank()) {
            yaml.append("    permission: ").append(quote(metadata.permission())).append('\n');
        }
    }

    /**
     * 汇总并追加指令使用的 Bukkit 权限节点。
     *
     * @param yaml YAML 构造器
     * @param commands 指令定义
     */
    private static void appendPermissions(StringBuilder yaml, List<CommandDefinition> commands) {
        Map<String, FoliaCommandText.Permission> permissions = new LinkedHashMap<>();
        for (var command : commands) {
            for (var permission : command.display().permissions()) {
                var previous = permissions.putIfAbsent(permission.node(), permission);
                if (previous != null && previous.permissionDefault() != permission.permissionDefault()) {
                    throw new IllegalStateException("权限节点默认策略冲突：" + permission.node());
                }
            }
        }
        if (permissions.isEmpty()) {
            return;
        }

        yaml.append("permissions:\n");
        for (var entry : permissions.entrySet()) {
            var metadata = entry.getValue();
            yaml.append("  ").append(entry.getKey()).append(":\n");
            if (!metadata.description().isBlank()) {
                yaml.append("    description: ")
                        .append(quote(metadata.description()))
                        .append('\n');
            }
            yaml.append("    default: ")
                    .append(quote(metadata.permissionDefault().getYamlValue()))
                    .append('\n');
        }
    }

    /**
     * 普通文案保留单引号格式。对控制字符及换行使用 YAML 兼容的 JSON 转义，防止折行或注入新节点。
     *
     * @param value 原始文本
     * @return YAML 标量
     */
    private static String quote(String value) {
        if (value.chars().anyMatch(c -> Character.isISOControl(c) || c == 0x2028 || c == 0x2029)) {
            return QUOTED_SCALAR.writeValueAsString(value);
        }
        return "'" + value.replace("'", "''") + "'";
    }

    /**
     * 保存一个待写入 plugin.yml 的指令定义。
     *
     * @param primaryName Bukkit 主指令名称
     * @param aliases Bukkit 指令别名
     * @param metadata Minecraft 指令元数据
     * @param display 解析后的指令文案与权限说明
     * @author zExNocs
     * @date 2026/12/27
     * @since paperMC-1.0.0alpha
     * @version MC-1.9.0
     */
    private record CommandDefinition(String primaryName,
                                     List<String> aliases,
                                     TeaNekoMCCommand metadata,
                                     FoliaCommandText display) {
    }
}
