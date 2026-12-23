package org.zexnocs.teaneko.core.file_config.interfaces;

import org.springframework.stereotype.Component;
import org.zexnocs.teaneko.core.file_config.api.FileConfigType;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明解析器负责的文件格式。同一格式只能注册一个解析器。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.2.0
 * @version MC-1.0.0
 */
@Component
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
public @interface FileTypeParser {
    /** @return 由当前解析器处理的文件格式 */
    FileConfigType value();
}
