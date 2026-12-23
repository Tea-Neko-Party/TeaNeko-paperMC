package org.zexnocs.teaneko.app.message.api;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 声明消息片段的反序列化标识，供初始化扫描时注册。
 *
 * @author zExNocs
 * @date 2026/12/20
 * @since 4.0.10
 * @version MC-1.0.0
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface TeaNekoContentPart {
    /** 内置消息片段的注册前缀。平台扩展可以使用独立前缀。 */
    String PREFIX = "TeaNeko-";

    /**
     * @return 带平台前缀的消息类型，例如 {@code TeaNeko-text}
     */
    String value();
}
