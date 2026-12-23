package org.zexnocs.teaneko.core.file_config.exception;

import org.zexnocs.teaneko.core.file_config.api.FileConfig;
import org.zexnocs.teaneko.core.file_config.api.IFileConfigData;

/**
 * 读取时找不到对应的 {@link IFileConfigData}，或写入时缺少 {@link FileConfig} 声明或解析器。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.2.0
 * @version MC-1.0.0
 */
public class FileConfigDataNotFoundException extends RuntimeException {
    public FileConfigDataNotFoundException(String message) {
        super(message);
    }
}
