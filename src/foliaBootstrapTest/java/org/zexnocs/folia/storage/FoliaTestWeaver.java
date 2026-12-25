package org.zexnocs.folia.storage;

import org.zexnocs.folia.FoliaMixinService;

import java.io.File;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.net.URL;
import java.net.URLClassLoader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 为 #31 的原生路径测试运行生产转换器。每批独立加载 Mixin，避免修改 Gradle 工作器中的服务器类型。
 *
 * @author zExNocs
 * @date 2026/12/25
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class FoliaTestWeaver {
    private FoliaTestWeaver() {
    }

    /**
     * @param targets 实际服务器类名与锁定的注入声明
     * @return 已经过引导命中校验的类字节码
     * @throws Throwable 目标缺失、转换失败或注入未命中
     */
    public static Map<String, byte[]> transform(Map<String, String> targets) throws Throwable {
        var thread = Thread.currentThread();
        var original = thread.getContextClassLoader();
        var paths = new ArrayList<URL>();
        if (FoliaTestWeaver.class.getClassLoader() instanceof URLClassLoader worker) {
            Collections.addAll(paths, worker.getURLs());
        } else {
            for (var path : System.getProperty("java.class.path").split(File.pathSeparator)) {
                paths.add(new File(path).toURI().toURL());
            }
        }
        var result = new HashMap<String, byte[]>();
        try (var loader = new URLClassLoader(paths.toArray(URL[]::new), ClassLoader.getPlatformClassLoader())) {
            thread.setContextClassLoader(loader);
            var service = Class.forName(FoliaMixinService.class.getName(), false, loader);
            var weave = MethodHandles.publicLookup().findStatic(service, "weave",
                    MethodType.methodType(byte[].class, String.class, String.class, byte[].class));
            for (var target : targets.entrySet()) {
                var name = target.getKey();
                try (var input = loader.getResourceAsStream(name.replace('.', '/') + ".class")) {
                    var raw = Objects.requireNonNull(input).readAllBytes();
                    result.put(name, (byte[]) weave.invokeExact(name, target.getValue(), raw));
                }
            }
            return Map.copyOf(result);
        } finally {
            thread.setContextClassLoader(original);
        }
    }
}
