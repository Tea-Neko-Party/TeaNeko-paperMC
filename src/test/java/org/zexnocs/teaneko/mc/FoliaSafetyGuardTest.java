package org.zexnocs.teaneko.mc;

import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.zexnocs.teaneko.core.command.api.DefaultCommand;
import org.zexnocs.teaneko.core.command.api.SubCommand;
import org.zexnocs.teaneko.mc.core.command.api.TeaNekoMCCommand;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 通过源码静态守卫阻止传统 Bukkit 调度和同步实体操作重新进入 MC 模块。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
class FoliaSafetyGuardTest {
    private static final Path MC_SOURCE_ROOT = Path.of(
            "src/main/java/org/zexnocs/teaneko/mc"
    );
    private static final List<Pattern> FORBIDDEN_PATTERNS = List.of(
            Pattern.compile("Bukkit\\.getScheduler\\s*\\("),
            Pattern.compile("\\bBukkitScheduler\\b"),
            Pattern.compile("Bukkit\\.isPrimaryThread\\s*\\("),
            Pattern.compile("(?<!Async)\\.teleport\\s*\\("),
            // String.join 是纯文本拼接，不属于完成阶段的阻塞等待。
            Pattern.compile("(?<!String)\\.join\\s*\\("),
            Pattern.compile("toCompletableFuture\\s*\\(\\s*\\)\\s*\\.get\\s*\\("),
            Pattern.compile("\\bPaperCommand[A-Za-z0-9_]*\\b"),
            Pattern.compile("\\bIPaper[A-Za-z0-9_]*\\b")
    );

    /**
     * 扫描 MC 模块 Java 源码并报告全部禁用调用。
     *
     * @throws IOException 源码无法读取时抛出
     */
    @Test
    void shouldNotContainPaperThreadingOrLegacyCommandApis() throws IOException {
        List<String> violations = new ArrayList<>();
        try (var files = Files.walk(MC_SOURCE_ROOT)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".java")).toList()) {
                if (file.getFileName().toString().equals("FoliaSafetyGuardTest.java")) {
                    continue;
                }
                String source = Files.readString(file);
                for (Pattern pattern : FORBIDDEN_PATTERNS) {
                    if (pattern.matcher(source).find()) {
                        violations.add(file + " 命中 " + pattern.pattern());
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "发现 Folia 线程安全守卫违规：\n"
                + String.join("\n", violations));
    }

    /**
     * 验证所有已编译 Minecraft 指令只接收安全参数并返回异步完成阶段。
     *
     * @throws Exception 类文件无法扫描或加载时抛出
     */
    @Test
    void shouldUseSafeAsynchronousMinecraftCommandSignatures() throws Exception {
        Path classesRoot = Path.of("build/classes/java/main");
        Path packageRoot = classesRoot.resolve("org/zexnocs/teaneko/mc");
        List<String> violations = new ArrayList<>();
        try (var files = Files.walk(packageRoot)) {
            for (Path file : files.filter(path -> path.toString().endsWith(".class")).toList()) {
                String relative = classesRoot.relativize(file).toString();
                if (relative.contains("$")) {
                    continue;
                }
                String className = relative.substring(0, relative.length() - 6)
                        .replace('\\', '.')
                        .replace('/', '.');
                Class<?> type = Class.forName(className, false, getClass().getClassLoader());
                if (!type.isAnnotationPresent(TeaNekoMCCommand.class)) {
                    continue;
                }
                for (var method : type.getDeclaredMethods()) {
                    if (!method.isAnnotationPresent(DefaultCommand.class)
                            && !method.isAnnotationPresent(SubCommand.class)) {
                        continue;
                    }
                    if (!CompletionStage.class.isAssignableFrom(method.getReturnType())) {
                        violations.add(method.toGenericString() + " 未返回 CompletionStage");
                    }
                    for (Class<?> parameterType : method.getParameterTypes()) {
                        if (parameterType == Player.class
                                || parameterType == OfflinePlayer.class
                                || parameterType == CommandSender.class) {
                            violations.add(method.toGenericString()
                                    + " 使用 Bukkit 活对象参数 " + parameterType.getName());
                        }
                    }
                }
            }
        }
        assertTrue(violations.isEmpty(), "发现不安全的 Minecraft 指令签名：\n"
                + String.join("\n", violations));
    }
}
