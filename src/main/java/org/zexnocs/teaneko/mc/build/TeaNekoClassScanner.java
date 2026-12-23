package org.zexnocs.teaneko.mc.build;

import org.zexnocs.teaneko.app.TeaNekoAppApplication;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 从指定的生产编译目录发现指令和物品模型的声明类型，避免扫描测试夹具或依赖包。
 *
 * @author zExNocs
 * @date 2026/12/23
 * @since MC-1.0.0
 * @version MC-1.1.0
 */
final class TeaNekoClassScanner {
    private TeaNekoClassScanner() {
    }

    /**
     * 使用与 Spring 一致的根包，只加载类型，不执行静态初始化。
     *
     * @param classesDirectory 编译类目录
     * @param includeNested 是否检查模块内的嵌套实现
     * @return 成功加载的类
     * @throws IOException 遍历目录失败时抛出
     * @throws ClassNotFoundException 类无法加载时抛出
     */
    static List<Class<?>> scan(Path classesDirectory, boolean includeNested)
            throws IOException, ClassNotFoundException {
        if (!Files.isDirectory(classesDirectory)) {
            return List.of();
        }

        List<String> classNames;
        try (var paths = Files.walk(classesDirectory)) {
            classNames = paths
                    .filter(Files::isRegularFile)
                    .filter(path -> path.toString().endsWith(".class"))
                    .map(path -> toClassName(classesDirectory, path))
                    .filter(name -> name.startsWith(TeaNekoAppApplication.ROOT_SCAN_PACKAGE + "."))
                    .filter(name -> includeNested || !name.contains("$"))
                    .sorted()
                    .toList();
        }

        List<Class<?>> classes = new ArrayList<>(classNames.size());
        ClassLoader classLoader = Thread.currentThread().getContextClassLoader();
        for (String className : classNames) {
            classes.add(Class.forName(className, false, classLoader));
        }
        return classes;
    }

    /**
     * 将类文件路径转换为完整类名。
     *
     * @param classesDirectory 编译类根目录
     * @param classFile 类文件
     * @return 完整类名
     */
    private static String toClassName(Path classesDirectory, Path classFile) {
        String relativeName = classesDirectory.relativize(classFile).toString();
        return relativeName.substring(0, relativeName.length() - ".class".length())
                .replace('/', '.')
                .replace('\\', '.');
    }
}
