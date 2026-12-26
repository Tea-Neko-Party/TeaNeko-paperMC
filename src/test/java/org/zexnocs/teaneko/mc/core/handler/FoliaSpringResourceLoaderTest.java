package org.zexnocs.teaneko.mc.core.handler;

import org.bukkit.event.Listener;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.BeanDefinitionStoreException;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.ClassPathBeanDefinitionScanner;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.ResourceLoader;
import org.zexnocs.teaneko.mc.core.execution.FoliaExecutionService;
import org.zexnocs.teaneko.mc.core.execution.FoliaPlayerDirectory;
import org.zexnocs.teaneko.mc.core.item.api.IFoliaItemRegistry;
import org.zexnocs.teaneko.mc.core.menu.FoliaMenuService;
import org.zexnocs.teaneko.mc.core.render.FoliaRenderService;

import java.io.FileNotFoundException;
import java.net.URL;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * 在类可加载但服务端资源对插件不可见的条件下，验证 Spring 对真实菜单组件的配置解析。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.0.0
 * @version MC-1.8.0
 */
class FoliaSpringResourceLoaderTest {
    @TempDir
    Path dataDirectory;

    @Test
    void scansMenuListenerWithoutImportingServerConfiguration() throws Exception {
        String listenerResource = "org/bukkit/event/Listener.class";
        String config = "application-prod.properties";
        ClassLoader pluginLoader = new ClassLoader(getClass().getClassLoader()) {
            @Override
            public @Nullable URL getResource(String name) {
                if (listenerResource.equals(name) || config.equals(name)) {
                    return null;
                }
                return super.getResource(name);
            }
        };
        assertSame(Listener.class, pluginLoader.loadClass(Listener.class.getName()));
        assertNull(pluginLoader.getResource(listenerResource));
        var failure = assertThrows(BeanDefinitionStoreException.class,
                () -> scanMenu(new DefaultResourceLoader(pluginLoader)));
        assertInstanceOf(FileNotFoundException.class, failure.getMostSpecificCause());
        assertTrue(failure.getMostSpecificCause().getMessage().contains(listenerResource));

        var resources = new FoliaSpringResourceLoader(pluginLoader);
        assertFalse(resources.getResource("classpath:" + config).exists());
        scanMenu(resources);
    }

    /** 使用扫描产生的 Bean 定义触发接口元数据读取，并在成功与失败两条路径释放上下文。 */
    private void scanMenu(ResourceLoader resources) {
        try (var context = new AnnotationConfigApplicationContext()) {
            context.setResourceLoader(resources);
            context.getEnvironment().getPropertySources().addFirst(new MapPropertySource("menu",
                    Map.of("teaneko.mc.data-directory", dataDirectory.toString())));
            context.getBeanFactory().registerSingleton("execution", mock(FoliaExecutionService.class));
            context.getBeanFactory().registerSingleton("players", mock(FoliaPlayerDirectory.class));
            context.getBeanFactory().registerSingleton("items", mock(IFoliaItemRegistry.class));
            context.getBeanFactory().registerSingleton("renderer", mock(FoliaRenderService.class));
            var scanner = new ClassPathBeanDefinitionScanner(context);
            scanner.setResourcePattern("FoliaMenuService.class");
            scanner.scan(FoliaMenuService.class.getPackageName());
            context.refresh();
            assertNotNull(context.getBean(FoliaMenuService.class));
        }
    }
}
