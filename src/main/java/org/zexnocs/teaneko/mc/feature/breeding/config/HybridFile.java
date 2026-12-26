package org.zexnocs.teaneko.mc.feature.breeding.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * 插件包的静态实物基准与首次安装。独立生成器只解析指定文件，不访问这里的内置资源。
 *
 * @author zExNocs
 * @date 2026/12/26
 * @since MC-1.8.0
 * @version MC-1.8.0
 */
public final class HybridFile {
    private static final byte[] BYTES;
    private static final HybridConfig BUNDLED;

    static {
        try (var input = HybridFile.class.getResourceAsStream("/" + HybridConfig.RESOURCE)) {
            if (input == null) {
                throw new IllegalStateException("缺少内置育种配置：" + HybridConfig.RESOURCE);
            }
            BYTES = input.readAllBytes();
            BUNDLED = HybridReader.parse(BYTES);
        } catch (IOException failure) {
            throw new UncheckedIOException("无法读取内置育种配置。", failure);
        }
    }

    private HybridFile() {
    }

    /** @return 当前插件包的实物基准，独立作物族也可复用其默认阶位公式 */
    public static HybridConfig bundled() {
        return BUNDLED;
    }

    /**
     * 首次安装用创建新文件的语义，另一个写者先创建时转为读取。损坏的现有文件不覆盖。
     *
     * @param file 插件数据目录下的固定路径
     * @return 启动时的实际输入
     * @throws IOException 目录或文件无法读写
     */
    public static HybridConfig install(Path file) throws IOException {
        Files.createDirectories(file.getParent());
        try {
            Files.write(file, BYTES, StandardOpenOption.CREATE_NEW);
            return bundled();
        } catch (FileAlreadyExistsException existing) {
            return HybridReader.updated(BUNDLED, Files.readAllBytes(file));
        }
    }
}
