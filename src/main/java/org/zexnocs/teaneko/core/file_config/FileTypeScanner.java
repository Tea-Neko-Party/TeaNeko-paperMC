package org.zexnocs.teaneko.core.file_config;

import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.zexnocs.teaneko.core.file_config.api.FileConfigType;
import org.zexnocs.teaneko.core.file_config.interfaces.FileTypeParser;
import org.zexnocs.teaneko.core.file_config.interfaces.IFileTypeParser;
import org.zexnocs.teaneko.core.reload.AbstractScanner;
import org.zexnocs.teaneko.core.scanner.interfaces.IBeanScanner;

import java.util.EnumMap;
import java.util.Map;

/**
 * 按文件格式注册解析器，每种格式只能声明一个实现。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.2.0
 * @version MC-1.0.0
 */
@Service
@RequiredArgsConstructor
public class FileTypeScanner extends AbstractScanner<Map<FileConfigType, IFileTypeParser>> {
    private final IBeanScanner beanScanner;

    /** 文件配置加载前完成解析器校验。 */
    @Override
    protected Map<FileConfigType, IFileTypeParser> scan() {
        var parsers = new EnumMap<FileConfigType, IFileTypeParser>(FileConfigType.class);
        var pairs = beanScanner.getBeansWithAnnotationAndInterface(FileTypeParser.class, IFileTypeParser.class);
        for (var pair : pairs.values()) {
            var type = pair.first().value();
            var previous = parsers.putIfAbsent(type, pair.second());
            if (previous != null) {
                throw new IllegalStateException("文件格式 " + type + " 存在重复解析器："
                        + previous.getClass().getName() + "、" + pair.second().getClass().getName());
            }
        }
        return Map.copyOf(parsers);
    }

    /** 优先于文件配置服务加载。 */
    @Override
    public int getPriority() {
        return 1000;
    }

    /**
     * @param fileConfigType 文件格式
     * @return 对应解析器，未注册时为空
     */
    public @Nullable IFileTypeParser get(FileConfigType fileConfigType) {
        return snapshot().get(fileConfigType);
    }
}
