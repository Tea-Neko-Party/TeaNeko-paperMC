package org.zexnocs.teaneko.mc.core.handler;

import org.jspecify.annotations.Nullable;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Properties;

/**
 * 游戏进程与独立核账工具共用同一套 UTF-8 配置、目录别名和数据库类型检查。
 * 显式数据目录的配置应先于 Spring 自动发现的默认资源生效，不能让两个入口各选一套库。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaSpringSettings {
    private FoliaSpringSettings() {
    }

    /**
     * 在连接池建立前解析目标服的实际配置。只从插件数据目录读取开发环境文件。
     *
     * @param directory 服务器插件数据目录
     * @param profile 调用方已选择的 prod 或 dev
     * @return 已绑定数据目录和活动配置的独立环境
     * @throws IllegalStateException 缺少配置、驱动与地址不符或文件无法读取
     */
    public static StandardEnvironment load(Path directory, String profile) {
        if (!"dev".equals(profile) && !"prod".equals(profile)) {
            throw new IllegalStateException("仅支持明确的 prod 或 dev 配置。");
        }
        var data = directory.toAbsolutePath().normalize();
        var properties = new Properties();
        var loader = FoliaSpringSettings.class.getClassLoader();
        try {
            read(properties, loader.getResourceAsStream("application.properties"), "application.properties");
            external(properties, data.resolve("application.properties"), false);
            var name = "application-" + profile + ".properties";
            if ("prod".equals(profile)) {
                read(properties, loader.getResourceAsStream(name), name);
            }
            external(properties, data.resolve(name), "dev".equals(profile));
        } catch (IOException failure) {
            throw new IllegalStateException("无法读取插件目录中的 Spring 配置。", failure);
        }
        var environment = new StandardEnvironment();
        environment.setActiveProfiles(profile);
        var path = data.toString().replace('\\', '/');
        var sources = environment.getPropertySources();
        sources.addFirst(new MapPropertySource("teaneko-directory", Map.of(
                "teaneko.mc.data-directory", path, "teaneko.paper.data-directory", path,
                "spring.config.location", "classpath:/application.properties")));
        sources.addLast(new PropertiesPropertySource("teaneko-settings", properties));
        var driver = environment.getRequiredProperty("spring.datasource.driver-class-name");
        var url = environment.getRequiredProperty("spring.datasource.url");
        if (!("com.mysql.cj.jdbc.Driver".equals(driver) && url.startsWith("jdbc:mysql:")
                || "org.h2.Driver".equals(driver) && url.startsWith("jdbc:h2:"))) {
            throw new IllegalStateException("数据库驱动与地址类型不匹配，请核对当前 Spring 配置。");
        }
        // 首次 H2 核查不能靠创建一个空文件来证明原库为空。两种进程以同一服务器根解析相对路径。
        if (url.startsWith("jdbc:h2:file:")) {
            var parts = url.substring("jdbc:h2:file:".length()).split(";", 2);
            var file = parts[0].startsWith("~/")
                    ? Path.of(System.getProperty("user.home")).resolve(parts[0].substring(2)) : Path.of(parts[0]);
            var resolved = data.getParent().getParent().resolve(file).normalize().toString().replace('\\', '/');
            var canonical = "jdbc:h2:file:" + resolved + (parts.length == 2 ? ";" + parts[1] : "");
            sources.addFirst(new MapPropertySource("teaneko-embedded", Map.of("spring.datasource.url", canonical)));
        }
        return environment;
    }

    /** 仅允许明确缺失的可选文件回退到插件资源，读取错误不能退回到另一数据库。 */
    private static void external(Properties properties, Path path, boolean required) throws IOException {
        if (!Files.notExists(path)) {
            read(properties, Files.newInputStream(path), path.getFileName().toString());
        } else if (required) {
            throw new IllegalStateException("缺少外部开发环境配置：" + path.getFileName());
        }
    }

    /** 接管调用方刚打开的流，解析或解码失败也要关闭。 */
    private static void read(Properties properties, @Nullable InputStream stream, String name) throws IOException {
        if (stream == null) {
            throw new IllegalStateException("插件中缺少 Spring 配置：" + name);
        }
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            properties.load(reader);
        }
    }
}
