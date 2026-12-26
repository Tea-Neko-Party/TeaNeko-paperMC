package org.zexnocs.teaneko.mc.build;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.zexnocs.teaneko.core.command.api.Command;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCSubCommand;
import org.zexnocs.teaneko.mc.core.command.utils.FoliaCommandUtils;
import org.zexnocs.teaneko.mc.core.i18n.FoliaMessages;
import tools.jackson.databind.JsonNode;
import tools.jackson.dataformat.yaml.YAMLMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 从真实编译类生成并重新解析插件描述，逐项核对指令、别名、动作和子指令权限。
 *
 * @author zExNocs
 * @date 2026/12/27
 * @since MC-1.9.0
 * @version MC-1.9.0
 */
class TeaNekoPluginDescriptorGeneratorTest {
    private final FoliaMessages messages = FoliaMessages.bundled("commands");

    @Test
    void generatedDescriptorOnlyUsesBundledTextAndKeepsEveryDeclaredPermission(@TempDir Path root) throws Exception {
        var external = Files.createDirectories(root.resolve("i18n/zh_cn")).resolve("commands.json");
        Files.writeString(external, """
                {"plugin.description":"外部介绍", "command.home.usage":"外部用法"}
                """);
        var classes = Path.of(TeaNekoPluginDescriptorGenerator.class.getProtectionDomain()
                .getCodeSource().getLocation().toURI());
        var output = root.resolve("plugin.yml");
        TeaNekoPluginDescriptorGenerator.main(new String[]{output.toString(), "MC-1.9.0", "26.3", classes.toString()});
        String yaml = Files.readString(output);
        assertFalse(yaml.contains("i18n:"));
        var descriptor = new YAMLMapper().readTree(yaml);
        assertEquals(messages.text("plugin.description"), descriptor.get("description").asString());
        var commands = descriptor.get("commands");
        var permissions = descriptor.get("permissions");
        var names = new HashSet<String>();
        var nodes = new HashSet<String>();
        for (var type : TeaNekoClassScanner.scan(classes, false)) {
            var core = type.getAnnotation(Command.class);
            var platform = type.getAnnotation(TeaNekoMCCommand.class);
            if (core == null || platform == null) {
                continue;
            }
            String name = FoliaCommandUtils.normalizeCommandName(core.value()[0]);
            assertTrue(names.add(name));
            var entry = commands.get(name);
            assertNotNull(entry, name);
            if (!platform.description().isBlank()) {
                assertEquals(text(platform.description()), entry.get("description").asString());
            }
            String usage = platform.usage().isBlank() ? "/" + name : text(platform.usage());
            assertEquals(usage, entry.get("usage").asString());
            var aliases = Arrays.stream(core.value()).skip(1).map(FoliaCommandUtils::normalizeCommandName).toList();
            assertEquals(aliases, entry.path("aliases").values().stream().map(JsonNode::asString).toList());
            if (!platform.permission().isBlank()) {
                assertEquals(platform.permission(), entry.get("permission").asString());
                nodes.add(platform.permission());
                checkPermission(permissions, platform.permission(), platform.permissionDescription(),
                        platform.permissionDefault());
            }
            for (var action : platform.actions()) {
                nodes.add(action.value());
                checkPermission(permissions, action.value(), action.description(), action.permissionDefault());
            }
            for (var method : type.getDeclaredMethods()) {
                var child = method.getAnnotation(TeaNekoMCSubCommand.class);
                if (child != null && !child.permission().isBlank()) {
                    nodes.add(child.permission());
                    checkPermission(permissions, child.permission(), child.permissionDescription(),
                            child.permissionDefault());
                }
            }
        }
        assertTrue(names.contains("teaneko"));
        assertEquals(names.size(), commands.size());
        assertTrue(nodes.contains("teaneko.item.give"));
        assertEquals(nodes.size(), permissions.size());
    }

    @Test
    void quotesAndLineBreaksCannotIntroduceYamlFields(@TempDir Path root) throws Exception {
        var output = root.resolve("plugin.yml");
        String version = "版本 '测试'\nextra: true\r\n换行\u2028结束";
        TeaNekoPluginDescriptorGenerator.main(new String[]{
                output.toString(), version, "26.3 '测试'", root.toString()
        });
        var descriptor = new YAMLMapper().readTree(Files.readString(output));
        assertEquals(version, descriptor.get("version").asString());
        assertEquals("26.3 '测试'", descriptor.get("api-version").asString());
        assertFalse(descriptor.has("extra"));
    }

    private void checkPermission(JsonNode entries, String node, String description,
                                 TeaNekoMCCommand.PermissionDefault permissionDefault) {
        var permission = entries.get(node);
        assertNotNull(permission, node);
        if (!description.isBlank()) {
            assertEquals(text(description), permission.get("description").asString(), node);
        }
        assertEquals(permissionDefault.getYamlValue(), permission.get("default").asString(), node);
    }

    private String text(String reference) {
        String prefix = "i18n:commands:";
        assertTrue(reference.startsWith(prefix), reference);
        return messages.text(reference.substring(prefix.length()));
    }
}
