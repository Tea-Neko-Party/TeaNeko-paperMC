package org.zexnocs.teaneko.mc.core.handler;

import lombok.Getter;
import org.bukkit.plugin.java.JavaPlugin;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.zexnocs.teaneko.app.TeaNekoAppApplication;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.Properties;

/**
 * 管理 TeaNeko Core 的 Spring Boot 应用上下文及其 Folia 生命周期适配。
 * <p>
 * 该类负责释放 Spring 配置、选择活动 Profile、合并配置属性、切换插件类加载器，
 * 并在插件停用时关闭 Spring 管理的 Web 服务、数据库连接池和任务资源。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since paperMC-1.0.0alpha
 * @version MC-1.8.0
 * @see TeaNekoAppApplication
 */
public final class TeaNekoCoreInjection implements AutoCloseable {
    /// spring profile 系统属性名称
    private static final String SPRING_PROFILE_PROPERTY = "spring.profiles.active";

    /// 默认 Spring Profile 类型
    private static final String DEFAULT_PROFILE = "prod";

    /// 用于记录插件实例，来提供数据目录、日志、版本和类加载器
    private final JavaPlugin plugin;

    /// 已启动的 Spring Boot 应用上下文
    @Getter
    private ConfigurableApplicationContext applicationContext;

    /**
     * 创建绑定到指定 Folia 插件的 Spring Boot 上下文管理器。
     *
     * @param plugin 提供数据目录、日志、版本和类加载器的 Folia 插件
     * @throws NullPointerException 插件实例为空时抛出
     */
    public TeaNekoCoreInjection(JavaPlugin plugin) {
        this.plugin = Objects.requireNonNull(plugin, "Folia 插件不能为空。");
    }

    /**
     * 初始化 Spring 配置并启动应用上下文。
     *
     * @throws IllegalStateException 上下文已经启动或所需配置无法加载时抛出
     */
    public void start() {
        if (applicationContext != null) {
            throw new IllegalStateException("Spring Boot 应用上下文已经启动。");
        }

        saveResourceIfAbsent("application.properties");
        saveResourceIfAbsent("application-prod.properties");
        applicationContext = startApplicationContext();
    }

    /**
     * 从已经启动的 Spring Boot 应用上下文获取指定类型的 Bean。
     *
     * @param beanType Bean 类型
     * @param <T> Bean 的实际类型
     * @return Spring 管理的 Bean
     * @throws IllegalStateException 应用上下文尚未启动时抛出
     */
    public <T> T getBean(Class<T> beanType) {
        if (applicationContext == null) {
            throw new IllegalStateException("Spring Boot 应用上下文尚未启动。");
        }
        return applicationContext.getBean(beanType);
    }

    /**
     * 使用插件类加载器创建 Spring Boot 应用上下文。
     * <p>
     * Folia 的服务器线程上下文类加载器不会暴露插件 JAR。启动期间必须显式指定插件类加载器，
     * 否则 Spring Boot 无法读取 {@code META-INF/spring} 下的自动配置资源。
     *
     * @return 已启动的 Spring Boot 应用上下文
     * @see FoliaSpringResourceLoader
     */
    private ConfigurableApplicationContext startApplicationContext() {
        // 使用插件类作为资源加载器，确保 Spring Boot 能够读取插件 JAR 中的自动配置资源
        ClassLoader pluginClassLoader = plugin.getClass().getClassLoader();

        // 获取当前线程和原始类加载器，以便在启动后恢复
        Thread currentThread = Thread.currentThread();
        ClassLoader originalClassLoader = currentThread.getContextClassLoader();

        // 获取当前活动的 Spring Profile，并加载对应的配置属性
        String activeProfile = getActiveProfile();
        var springEnvironment = FoliaSpringSettings.load(plugin.getDataFolder().toPath(), activeProfile);

        // 将当前线程的上下文类加载器切换为插件类加载器
        currentThread.setContextClassLoader(pluginClassLoader);
        try {
            plugin.getLogger().info("正在以 Spring Profile " + activeProfile + " 启动应用上下文。");
            return new SpringApplicationBuilder(TeaNekoAppApplication.class)
                    .resourceLoader(new FoliaSpringResourceLoader(pluginClassLoader))
                    // 在 Spring 准备启动日志前写入 Profile，避免嵌入式上下文误报 default。
                    .environment(springEnvironment)
                    .web(WebApplicationType.SERVLET)
                    .registerShutdownHook(false)
                    .run(
                            // 同时保留命令行属性，确保 Profile 条件与 Environment 快照一致。
                            "--spring.profiles.active=" + activeProfile,
                            "--spring.main.register-shutdown-hook=false",
                            "--spring.main.banner-mode=off",
                            "--teaneko.mc.data-directory=" + getDataFolderPath(),
                            // 兼容一个版本周期内尚未更新的外部 H2 配置。
                            "--teaneko.paper.data-directory=" + getDataFolderPath(),
                            "--teaneko.plugin.version=" + plugin.getPluginMeta().getVersion()
                    );
        } finally {
            currentThread.setContextClassLoader(originalClassLoader);
        }
    }

    /**
     * 获取本次 Spring Boot 启动应使用的活动 Profile。
     * <p>
     * 独立部署优先采用 JVM 系统属性；本地 Gradle 调试则使用插件数据目录中的 Profile 标记。
     * 未提供有效值时回退到 {@code prod}，确保默认行为面向生产环境。
     *
     * @return {@code dev} 或 {@code prod}
     */
    private String getActiveProfile() {
        // 优先使用 JVM 系统属性指定的 Spring Profile
        String systemProfile = System.getProperty(SPRING_PROFILE_PROPERTY);
        if (isSupportedProfile(systemProfile)) {
            return systemProfile;
        }

        // 其次尝试读取插件数据目录中的 spring-profile.properties 文件
        File profileFile = new File(plugin.getDataFolder(), "spring-profile.properties");
        if (!profileFile.isFile()) {
            return DEFAULT_PROFILE;
        }

        // 读取文件中的 spring.profiles.active 属性，并验证其有效性
        Properties properties = new Properties();
        try (InputStream inputStream = new FileInputStream(profileFile)) {
            properties.load(inputStream);
        } catch (IOException exception) {
            plugin.getLogger().warning("无法读取本地 Spring Profile 标记，将使用 prod："
                    + exception.getMessage());
            return DEFAULT_PROFILE;
        }

        // 验证读取到的 Profile 是否为插件允许的运行环境
        String profile = properties.getProperty(SPRING_PROFILE_PROPERTY);
        if (isSupportedProfile(profile)) {
            return profile;
        }

        // 无效的 Profile 值，记录警告并回退到默认值
        plugin.getLogger().warning("本地 Spring Profile 标记无效，将使用 prod。");
        return DEFAULT_PROFILE;
    }

    /**
     * 判断指定 Profile 是否为插件允许的运行环境。
     *
     * @param profile 待验证的 Profile 名称
     * @return 为 {@code dev} 或 {@code prod} 时返回 {@code true}
     */
    private boolean isSupportedProfile(String profile) {
        return "dev".equals(profile) || DEFAULT_PROFILE.equals(profile);
    }

    /**
     * 仅在目标文件不存在时释放插件内置资源。
     *
     * @param resourcePath 插件资源路径
     */
    private void saveResourceIfAbsent(String resourcePath) {
        File targetFile = new File(plugin.getDataFolder(), resourcePath);
        if (!targetFile.isFile()) {
            plugin.saveResource(resourcePath, false);
        }
    }

    /**
     * 获取可安全写入 Spring 参数的插件数据目录路径。
     *
     * @return 使用正斜杠分隔的数据目录绝对路径
     */
    private String getDataFolderPath() {
        return plugin.getDataFolder().getAbsolutePath().replace('\\', '/');
    }

    /**
     * 关闭 Spring Boot 应用上下文。
     * <p>
     * 该方法可重复调用；上下文关闭后会释放 Web 服务、数据库连接池与 Spring 管理的任务。
     */
    @Override
    public void close() {
        if (applicationContext != null) {
            applicationContext.close();
            applicationContext = null;
        }
    }
}
