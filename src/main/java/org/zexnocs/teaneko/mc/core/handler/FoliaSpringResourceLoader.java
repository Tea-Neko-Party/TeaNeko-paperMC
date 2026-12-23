package org.zexnocs.teaneko.mc.core.handler;

import org.bukkit.plugin.java.JavaPlugin;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.Resource;

/**
 * 为 Spring 元数据扫描提供 Folia 服务端类的字节码。插件类加载器可以加载服务端类型，
 * 但按资源名读取时只搜索插件及其库，配置和自动配置清单仍应遵守这个查找范围。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
final class FoliaSpringResourceLoader extends DefaultResourceLoader {
    FoliaSpringResourceLoader(ClassLoader pluginLoader) {
        super(pluginLoader);
    }

    /**
     * 对插件资源不可见的类文件，使用提供 Folia API 的加载器继续解析。
     *
     * @param location Spring 资源位置
     * @return 对应的资源描述，实际读取时报告缺失资源
     */
    @Override
    public Resource getResource(String location) {
        Resource resource = super.getResource(location);
        if (location.startsWith(CLASSPATH_URL_PREFIX) && location.endsWith(".class") && !resource.exists()) {
            return new ClassPathResource(location.substring(CLASSPATH_URL_PREFIX.length()),
                    JavaPlugin.class.getClassLoader());
        }
        return resource;
    }
}
