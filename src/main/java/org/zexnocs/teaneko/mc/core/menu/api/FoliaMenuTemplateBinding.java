package org.zexnocs.teaneko.mc.core.menu.api;

import org.springframework.stereotype.Component;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 将 Spring 菜单扩展绑定到本地箱子模板，扩展必须实现 {@link IFoliaTemplatedMenu}。
 * 同一模板可以供多个扩展复用，行为由各扩展独立提供。
 *
 * @author zExNocs
 * @date 2026/12/03
 * @since MC-1.0.0
 * @version MC-1.0.0
 */
@Component
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface FoliaMenuTemplateBinding {
    /** @return 本地模板 ID */
    String template();
}
